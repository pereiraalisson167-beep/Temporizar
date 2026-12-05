package br.com.temporizar.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.DisplayMetrics
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import br.com.temporizar.app.R
import br.com.temporizar.app.TAG
import br.com.temporizar.app.data.Session
import br.com.temporizar.app.domain.Clock
import br.com.temporizar.app.domain.Status
import br.com.temporizar.app.domain.TimeEngine
import br.com.temporizar.app.domain.appendSnippet
import br.com.temporizar.app.domain.pasteLabel
import br.com.temporizar.app.domain.shortLabel
import br.com.temporizar.app.system.ClipboardReader
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Janela flutuante: a pílula e o card da sessão (anotação, Finalizar, Minimizar; no fim, "O que foi
 * feito nesse período?").
 *
 * Desde a 1.2.0 várias sessões podem correr ao mesmo tempo: a pílula mostra uma linha por sessão
 * (ponto de estado, data e hora de início, HH:MM e Pausar/Retomar) e, embaixo, "+ Novo" para
 * começar mais um. Tocar numa linha abre o card daquela sessão.
 *
 * Feita com Views clássicas, não Compose: fora de uma Activity o Compose exigiria LifecycleOwner e
 * SavedStateRegistryOwner manuais. Uma única janela TYPE_APPLICATION_OVERLAY, sempre do tamanho do
 * conteúdo, nunca da tela inteira. A pílula não recebe foco (os apps de baixo continuam com toque e
 * teclado); o card recebe foco só enquanto está aberto.
 *
 * Tudo aqui roda na thread principal.
 */
class FloatingWindow(
    private val context: Context,
    private val listener: Listener,
    private val clipboard: ClipboardReader
) {

    interface Listener {
        fun onTogglePause(sessionId: Long)
        fun onFinish(sessionId: Long)
        fun onNoteChanged(sessionId: Long, text: String)
        fun onConclude(sessionId: Long, text: String)
        fun onCardFocused(sessionId: Long) {}
        fun onNewSession()
    }

    /** Uma linha da pílula. */
    private class Row(val id: Long, val view: View, val dot: View, val name: TextView, val time: TextView, val toggle: ImageButton)

    private enum class Look { NONE, PILL, CARD }

    /** Contexto de janela para sobreposição (Android 11+), o jeito certo de abrir janelas a partir de um serviço. */
    private val windowContext: Context = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        context.createDisplayContext(display)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    } else {
        context
    }
    private val wm: WindowManager = windowContext.getSystemService(WindowManager::class.java)
    private val imm = context.getSystemService(InputMethodManager::class.java)
    private val themed = ContextThemeWrapper(windowContext, R.style.Theme_Temporizar_Overlay)
    private val inflater = LayoutInflater.from(themed)
    private val prefs = context.getSharedPreferences("janela_flutuante", Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var root: OverlayRoot? = null
    private var params: WindowManager.LayoutParams? = null
    private var look = Look.NONE

    private val pill: View = inflater.inflate(R.layout.overlay_pill, null)
    private val pillList: ViewGroup = pill.findViewById(R.id.pill_list)
    private val pillNew: TextView = pill.findViewById(R.id.pill_new)
    private var rows: List<Row> = emptyList()

    private val card: View = inflater.inflate(R.layout.overlay_card, null)
    private val cardDot: View = card.findViewById(R.id.card_dot)
    private val cardName: TextView = card.findViewById(R.id.card_name)
    private val cardTime: TextView = card.findViewById(R.id.card_time)
    private val cardTitle: TextView = card.findViewById(R.id.card_title)
    private val cardNote: EditText = card.findViewById(R.id.card_note)
    private val cardPaste: Button = card.findViewById(R.id.card_paste)
    private val cardToggle: Button = card.findViewById(R.id.card_toggle)
    private val cardFinish: Button = card.findViewById(R.id.card_finish)
    private val cardMinimize: Button = card.findViewById(R.id.card_minimize)

    /** Sessões em andamento (uma linha cada na pílula). */
    private var sessions: List<Session> = emptyList()
    /** Sessão do card e se ela já terminou (card de nota). */
    private var session: Session? = null
    private var finished = false
    /** Sessão cujo texto está no campo do card (não recriar o campo no meio da digitação). */
    private var noteOwner: Long? = null
    /** Última versão da nota que o card gravou ou leu do banco (para notar mudanças vindas de fora). */
    private var cardSaved = ""
    /** Trecho oferecido no botão "+ Colar". */
    private var pasteOffer: String? = null
    private var settingText = false
    private var pendingIme = false

    private val saveNote = Runnable { flushNote() }

    val isShowing: Boolean get() = root != null
    val isCardOpen: Boolean get() = look == Look.CARD

    init {
        pillNew.setOnClickListener { listener.onNewSession() }
        setupDrag(pillNew)
        cardToggle.setOnClickListener { session?.let { listener.onTogglePause(it.id) } }
        cardFinish.setOnClickListener {
            flushNote()
            session?.let { listener.onFinish(it.id) }
        }
        cardMinimize.setOnClickListener { if (finished) conclude() else minimize() }
        cardPaste.setOnClickListener { paste() }
        cardNote.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (settingText) return
                // Grava meio segundo depois da última tecla.
                handler.removeCallbacks(saveNote)
                handler.postDelayed(saveNote, 500)
            }
        })
    }

    fun canDraw(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    /**
     * Sessões em andamento: mostra a pílula com uma linha por sessão. Se o card de uma sessão que
     * continua em andamento estiver aberto, ele fica (só o tempo muda). Devolve se está na tela.
     */
    fun showSessions(list: List<Session>, now: Clock): Boolean {
        if (list.isEmpty()) {
            hide()
            return false
        }
        sessions = list
        val current = session?.let { s -> list.firstOrNull { it.id == s.id } }
        val keepCard = look == Look.CARD && !finished && current != null
        session = if (keepCard) current else null
        finished = false
        current?.let { syncNote(it) }
        if (!ensureWindow()) return false
        syncRows()
        if (!keepCard && look != Look.PILL) toPill()
        render(now)
        return isShowing
    }

    /**
     * Fim do tempo: abre o card "O que foi feito nesse período?". Se o card já estava aberto para
     * essa sessão, o que foi digitado fica; se estava aberto para outra, a anotação dela é gravada
     * antes de trocar.
     */
    fun showFinished(s: Session): Boolean {
        val switching = look == Look.CARD && noteOwner != null && noteOwner != s.id
        if (switching) flushNote()
        session = s
        finished = true
        syncNote(s)
        if (!ensureWindow()) return false
        if (look != Look.CARD) {
            openCard()
        } else {
            if (switching) loadNote(s)
            applyCardMode()
        }
        render(null)
        return isShowing
    }

    /** Tira a janela da tela, gravando antes a anotação. */
    fun hide() {
        flushNote()
        hideKeyboard()
        val r = root ?: return
        runCatching { wm.removeViewImmediate(r) }.onFailure { Log.w(TAG, "Janela flutuante já tinha saído", it) }
        r.removeAllViews()
        root = null
        params = null
        look = Look.NONE
        noteOwner = null
    }

    /** Tela girou ou mudou de tamanho: recoloca a janela dentro da área visível. */
    fun onConfigurationChanged() {
        if (!isShowing) return
        when (look) {
            Look.PILL -> placePill()
            Look.CARD -> placeCard()
            Look.NONE -> Unit
        }
        apply()
    }

    // ---- Janela ----

    private fun ensureWindow(): Boolean {
        if (root != null) return true
        if (!canDraw()) return false
        val r = OverlayRoot(themed).apply {
            onBack = { if (finished) conclude() else minimize() }
            onFocus = { has -> onWindowFocus(has) }
        }
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "TemporizarPilula"
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        root = r
        params = p
        look = Look.NONE
        r.addView(pill)
        look = Look.PILL
        placePill()
        return try {
            wm.addView(r, p)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Sem permissão para a janela flutuante; seguindo só com a notificação", e)
            r.removeAllViews()
            root = null
            params = null
            look = Look.NONE
            false
        }
    }

    private fun apply() {
        val r = root ?: return
        val p = params ?: return
        if (!canDraw()) {
            // Permissão revogada no meio: segue só com a notificação.
            hide()
            return
        }
        try {
            wm.updateViewLayout(r, p)
        } catch (e: Exception) {
            Log.w(TAG, "Janela flutuante não pôde ser atualizada; seguindo só com a notificação", e)
            hide()
        }
    }

    // ---- Pílula ----

    private fun toPill() {
        val r = root ?: return
        val p = params ?: return
        if (look == Look.CARD) {
            flushNote()
            hideKeyboard()
        }
        if (look != Look.PILL) {
            r.removeAllViews()
            r.addView(pill)
        }
        look = Look.PILL
        p.flags = p.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        p.title = "TemporizarPilula"
        placePill()
        apply()
    }

    /** Recoloca a pílula na posição lembrada (lado da tela e altura), dentro da área visível. */
    private fun placePill() {
        val p = params ?: return
        val area = visibleArea()
        val (w, h) = measure(pill, ViewGroup.LayoutParams.WRAP_CONTENT)
        val right = prefs.getBoolean(PREF_RIGHT, true)
        val frac = prefs.getFloat(PREF_Y, 0.28f).coerceIn(0f, 1f)
        p.x = if (right) area.right - w else area.left
        p.y = area.top + ((area.height() - h).coerceAtLeast(0) * frac).roundToInt()
        clamp(p, w, h, area)
    }

    /** Linhas da pílula: refaz quando as sessões em andamento mudam (o tempo muda em [render]). */
    private fun syncRows() {
        if (rows.map { it.id } == sessions.map { it.id }) return
        rows.forEach { pillList.removeView(it.view) }
        rows = sessions.mapIndexed { index, s ->
            val view = inflater.inflate(R.layout.overlay_pill_row, pillList, false)
            val row = Row(
                id = s.id,
                view = view,
                dot = view.findViewById(R.id.pill_dot),
                name = view.findViewById(R.id.pill_name),
                time = view.findViewById(R.id.pill_time),
                toggle = view.findViewById(R.id.pill_toggle)
            )
            row.toggle.setOnClickListener { listener.onTogglePause(s.id) }
            view.setOnClickListener { openCardFor(s.id) }
            setupDrag(view)
            pillList.addView(view, index)
            row
        }
    }

    /**
     * Arrastar qualquer linha (ou "+ Novo") move a pílula inteira; um toque simples vira clique.
     * Toque e arraste se diferenciam pela distância mínima do sistema.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun setupDrag(target: View) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        target.setOnTouchListener { v, e ->
            val p = params ?: return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = p.x
                    startY = p.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && hypot(dx, dy) > touchSlop) dragging = true
                    if (dragging) {
                        p.x = startX + dx.roundToInt()
                        p.y = startY + dy.roundToInt()
                        clamp(p, pill.width, pill.height, visibleArea())
                        apply()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) snapToEdge(pill.width, pill.height) else v.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) snapToEdge(pill.width, pill.height)
                    true
                }
                else -> false
            }
        }
    }

    /** Ao soltar, encosta na borda mais próxima e guarda a posição. */
    private fun snapToEdge(w: Int, h: Int) {
        val p = params ?: return
        val area = visibleArea()
        val right = p.x + w / 2 > area.centerX()
        p.x = if (right) area.right - w else area.left
        clamp(p, w, h, area)
        val free = (area.height() - h).coerceAtLeast(1)
        prefs.edit()
            .putBoolean(PREF_RIGHT, right)
            .putFloat(PREF_Y, ((p.y - area.top).toFloat() / free).coerceIn(0f, 1f))
            .apply()
        apply()
    }

    // ---- Card ----

    /** Toque numa linha da pílula: abre o card dessa sessão. */
    private fun openCardFor(id: Long) {
        val s = sessions.firstOrNull { it.id == id } ?: return
        session = s
        finished = false
        openCard()
        render(null)
    }

    private fun openCard() {
        val r = root ?: return
        val p = params ?: return
        val s = session ?: return
        if (noteOwner != s.id) {
            flushNote()
            loadNote(s)
        } else {
            syncNote(s)
        }
        // O que foi copiado só pode ser lido com o card em foco (onWindowFocusChanged).
        pasteOffer = null
        cardPaste.visibility = View.GONE
        r.removeAllViews()
        r.addView(card)
        look = Look.CARD
        applyCardMode()
        // Card focável para o teclado; toque fora continua indo para o app de baixo.
        p.flags = (p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()) or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        p.title = "TemporizarCard"
        placeCard()
        apply()
        cardNote.requestFocus()
        // O teclado só abre depois que a janela ganhar foco (onWindowFocusChanged).
        pendingIme = true
        if (r.hasWindowFocus()) onWindowFocus(true)
    }

    private fun applyCardMode() {
        cardTitle.visibility = if (finished) View.VISIBLE else View.GONE
        cardToggle.visibility = if (finished) View.GONE else View.VISIBLE
        cardFinish.visibility = if (finished) View.GONE else View.VISIBLE
        cardMinimize.text = if (finished) "Concluir e salvar nota" else "Minimizar"
    }

    /** Topo central, abaixo da barra de status e do furo da câmera. */
    private fun placeCard() {
        val p = params ?: return
        val area = visibleArea()
        val width = minOf(dp(360), area.width() - dp(16))
        card.layoutParams = FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        val (w, h) = measure(card, width)
        p.x = area.left + (area.width() - w) / 2
        p.y = area.top + dp(8)
        clamp(p, w, h, area)
    }

    private fun minimize() {
        if (look != Look.CARD) return
        toPill()
        render(null)
    }

    private fun conclude() {
        val s = session ?: return
        val text = cardNote.text?.toString() ?: ""
        handler.removeCallbacks(saveNote)
        hideKeyboard()
        listener.onConclude(s.id, text)
    }

    private fun onWindowFocus(has: Boolean) {
        if (!has || look != Look.CARD) return
        if (pendingIme) {
            pendingIme = false
            cardNote.requestFocus()
            imm?.showSoftInput(cardNote, InputMethodManager.SHOW_IMPLICIT)
        }
        refreshPaste()
        session?.let { listener.onCardFocused(it.id) }
    }

    /** Mostra "+ Colar: 'começo do trecho…'" se houver texto copiado (só com o card em foco). */
    private fun refreshPaste() {
        val offer = if (look == Look.CARD) clipboard.offer() else null
        pasteOffer = offer
        if (offer == null) {
            cardPaste.visibility = View.GONE
        } else {
            cardPaste.text = pasteLabel(offer)
            cardPaste.visibility = View.VISIBLE
        }
    }

    /** Cola o trecho como "• trecho" em linha nova e grava na hora. */
    private fun paste() {
        val snippet = pasteOffer ?: return
        val owner = noteOwner ?: return
        clipboard.lastPasted = snippet
        pasteOffer = null
        cardPaste.visibility = View.GONE
        val value = appendSnippet(cardNote.text?.toString() ?: "", snippet)
        setNoteText(value)
        handler.removeCallbacks(saveNote)
        cardSaved = value
        listener.onNoteChanged(owner, value)
    }

    /**
     * A nota mudou fora do card ("Anotar no Temporizar", Compartilhar ou o app): o banco manda,
     * para o card nunca gravar um texto antigo por cima.
     */
    private fun syncNote(s: Session) {
        if (noteOwner != s.id || s.note == cardSaved) return
        handler.removeCallbacks(saveNote)
        setNoteText(s.note)
        cardSaved = s.note
    }

    /** Põe no campo do card a nota dessa sessão, como está no banco. */
    private fun loadNote(s: Session) {
        handler.removeCallbacks(saveNote)
        setNoteText(s.note)
        cardSaved = s.note
        noteOwner = s.id
    }

    private fun setNoteText(value: String) {
        settingText = true
        cardNote.setText(value)
        cardNote.setSelection(cardNote.text.length)
        settingText = false
    }

    private fun flushNote() {
        handler.removeCallbacks(saveNote)
        val owner = noteOwner ?: return
        val text = cardNote.text?.toString() ?: ""
        if (text == cardSaved) return
        cardSaved = text
        listener.onNoteChanged(owner, text)
    }

    private fun hideKeyboard() {
        val token = root?.windowToken ?: return
        imm?.hideSoftInputFromWindow(token, 0)
    }

    // ---- Desenho ----

    private fun render(now: Clock?) {
        for (row in rows) {
            val s = sessions.firstOrNull { it.id == row.id } ?: continue
            val paused = s.statusEnum == Status.PAUSADA
            setDot(row.dot, context.getColor(if (paused) R.color.dot_paused else R.color.dot_running))
            row.name.text = shortLabel(s.taskName)
            row.time.text = when {
                now != null -> TimeEngine.display(s.toRun(), now)
                else -> row.time.text.toString().ifEmpty { TimeEngine.formatDuration(s.accumulatedMs) }
            }
            row.toggle.setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)
            row.toggle.contentDescription = if (paused) "Retomar" else "Pausar"
        }
        session?.let { s ->
            val paused = s.statusEnum == Status.PAUSADA
            val color = context.getColor(if (finished) R.color.dot_done else if (paused) R.color.dot_paused else R.color.dot_running)
            val time = when {
                finished -> TimeEngine.formatDuration(s.durationMs ?: s.accumulatedMs)
                now != null -> TimeEngine.display(s.toRun(), now)
                else -> rows.firstOrNull { it.id == s.id }?.time?.text?.toString()?.ifEmpty { null }
                    ?: cardTime.text.toString().ifEmpty { TimeEngine.formatDuration(s.accumulatedMs) }
            }
            setDot(cardDot, color)
            cardName.text = s.taskName
            cardTime.text = time
            cardToggle.text = if (paused) "Retomar" else "Pausar"
        }
        if (look == Look.PILL) {
            // As linhas podem ter mudado de tamanho: mantém a pílula encostada na borda.
            placePill()
            apply()
        }
    }

    private fun setDot(view: View, color: Int) {
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
    }

    // ---- Medidas ----

    /** Área visível atual, sem barras do sistema nem o recorte da câmera. */
    private fun visibleArea(): Rect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = wm.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            val b = metrics.bounds
            return Rect(b.left + insets.left, b.top + insets.top, b.right - insets.right, b.bottom - insets.bottom)
        }
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return Rect(0, systemDimen("status_bar_height"), dm.widthPixels, dm.heightPixels - systemDimen("navigation_bar_height"))
    }

    @SuppressLint("DiscouragedApi", "InternalInsetsDimen")
    private fun systemDimen(name: String): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }

    private fun measure(view: View, width: Int): Pair<Int, Int> {
        val wSpec = if (width > 0) {
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        } else {
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        }
        view.measure(wSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        return view.measuredWidth to view.measuredHeight
    }

    private fun clamp(p: WindowManager.LayoutParams, w: Int, h: Int, area: Rect) {
        p.x = p.x.coerceIn(area.left, (area.right - w).coerceAtLeast(area.left))
        p.y = p.y.coerceIn(area.top, (area.bottom - h).coerceAtLeast(area.top))
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()

    /** Raiz da janela: entrega o Voltar e a mudança de foco. */
    private class OverlayRoot(context: Context) : FrameLayout(context) {
        var onBack: (() -> Unit)? = null
        var onFocus: ((Boolean) -> Unit)? = null

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) onBack?.invoke()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            onFocus?.invoke(hasWindowFocus)
        }
    }

    companion object {
        private const val PREF_RIGHT = "pilula_na_direita"
        private const val PREF_Y = "pilula_altura"
    }
}
