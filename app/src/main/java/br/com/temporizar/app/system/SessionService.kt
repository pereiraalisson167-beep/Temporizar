package br.com.temporizar.app.system

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import br.com.temporizar.app.Engine
import br.com.temporizar.app.MainActivity
import br.com.temporizar.app.TAG
import br.com.temporizar.app.TemporizarApp
import br.com.temporizar.app.logFailure
import br.com.temporizar.app.data.Session
import br.com.temporizar.app.domain.Clock
import br.com.temporizar.app.domain.Status
import br.com.temporizar.app.domain.TimeEngine
import br.com.temporizar.app.overlay.FloatingWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Serviço em primeiro plano enquanto há sessão ativa (ou um card de nota na tela). Desde a 1.2.0
 * pode haver várias sessões ao mesmo tempo: a notificação e a pílula mostram todas. Ele só exibe o
 * que está no banco: se for encerrado pelo sistema, o tempo continua certo e é recalculado quando
 * ele volta (START_STICKY).
 *
 * Mostra a notificação fixa e a janela flutuante (pílula/card). A janela some enquanto o próprio
 * app está na tela. O visor é atualizado na virada do minuto (nunca a cada segundo) e redesenhado
 * na hora em que a tela liga, porque no sono profundo a espera atrasa.
 */
class SessionService : Service(), FloatingWindow.Listener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    private var inForeground = false
    private val refresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private lateinit var floating: FloatingWindow

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refresh.tryEmit(Unit)
        }
    }

    private val app get() = application as TemporizarApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        floating = FloatingWindow(this, this, app.clipboard)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching { ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_EXPORTED) }
            .onFailure { Log.w(TAG, "Falha ao registrar o aviso de tela ligada", it) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!inForeground) {
            // Lê as sessões do banco e mostra a pílula antes de pedir o primeiro plano: no Android 15,
            // um app com sobreposição só volta ao primeiro plano em segundo plano com a janela visível.
            val sessions = currentSessions()
            if (sessions.isNotEmpty() && !app.appVisible.value) {
                floating.showSessions(sessions, app.controller.now())
            }
            if (!enterForeground(sessions)) {
                // O Android não deixou voltar ao primeiro plano. As sessões continuam no banco; a
                // notificação comum leva de volta ao app.
                floating.hide()
                app.notifier.showResumeHint(sessions.lastOrNull())
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (observer == null) observer = scope.launch { observe() }
        refresh.tryEmit(Unit)
        return START_STICKY
    }

    /** Sessões ativas: do estado já carregado ou, logo depois de o processo nascer, do banco. */
    private fun currentSessions(): List<Session> {
        val engine = app.controller.engine.value
        if (engine.loaded && engine.active.isNotEmpty()) return engine.active
        return runCatching {
            runBlocking(Dispatchers.IO) { withTimeoutOrNull(1500) { app.controller.activeList() } }
        }.getOrNull() ?: emptyList()
    }

    private fun enterForeground(sessions: List<Session>): Boolean {
        val notification = app.notifier.ongoing(sessions, app.controller.now())
        return try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            ServiceCompat.startForeground(this, Notifier.ID_ONGOING, notification, type)
            inForeground = true
            true
        } catch (e: Exception) {
            Log.w(TAG, "Serviço não pôde ficar em primeiro plano", e)
            false
        }
    }

    private suspend fun observe() {
        // Recria o trecho se o celular reiniciou e reagenda os alarmes do fim.
        logFailure("Falha ao recuperar as sessões no serviço") { app.controller.recover() }
        combine(app.controller.engine, app.appVisible) { engine, visible -> engine to visible }
            .collectLatest { (engine, visible) -> follow(engine, visible) }
    }

    /**
     * Acompanha o estado até ele mudar: atualiza notificação e pílula a cada virada de minuto (do
     * visor que virar primeiro) e registra o fim das regressivas que zerarem.
     */
    private suspend fun follow(engine: Engine, appVisible: Boolean) {
        if (!engine.loaded) return
        // Sessão excluída enquanto aguardava a nota: sai da fila.
        val gone = engine.awaitingIds.filter { id -> engine.awaiting.none { it.id == id } }
        if (gone.isNotEmpty() && engine.awaitingLoaded) {
            gone.forEach { app.controller.noteDone(it) }
            return
        }
        // Nada em andamento e nenhum card de nota para mostrar: o serviço sai. Com o app na tela ou
        // sem a sobreposição, a tela de nota do app assume o "O que foi feito nesse período?".
        // Confere no banco: logo depois de Iniciar, o estado pode ainda não ter chegado.
        if (engine.active.isEmpty() && (engine.awaitingIds.isEmpty() || appVisible || !floating.canDraw())) {
            floating.hide()
            if (app.controller.activeList().isEmpty()) stop()
            return
        }
        while (true) {
            val now = app.controller.now()
            render(engine, appVisible, now)
            val running = engine.active.filter { it.statusEnum == Status.RODANDO }
            if (running.any { TimeEngine.isExpired(it.toRun(), now) }) {
                app.controller.checkExpiry()
                // O fim chega como um estado novo, que reinicia este acompanhamento.
                delay(1000)
                continue
            }
            val wait = running.mapNotNull { TimeEngine.msUntilDisplayChange(it.toRun(), now) }.minOrNull()
            if (wait == null) refresh.first() else withTimeoutOrNull(wait + 50) { refresh.first() }
        }
    }

    private suspend fun render(engine: Engine, appVisible: Boolean, now: Clock) {
        val shown = engine.active.ifEmpty { engine.noteReady.take(1) }
        if (shown.isNotEmpty()) app.notifier.showOngoing(shown, now)
        if (appVisible) {
            floating.hide()
            return
        }
        val finished = engine.noteReady.firstOrNull()
        when {
            // Fim do tempo: abre o card "O que foi feito nesse período?" e o serviço fica até a nota
            // ser concluída (as outras sessões seguem na notificação e voltam à pílula depois).
            finished != null -> if (!floating.showFinished(finished) && engine.active.isEmpty()) {
                if (app.controller.activeList().isEmpty()) stop()
            }
            // Está sendo concluída agora: o card fica como está até o banco confirmar.
            engine.awaiting.any { it.isActive } -> Unit
            engine.active.isNotEmpty() -> floating.showSessions(engine.active, now)
            else -> floating.hide()
        }
    }

    private fun stop() {
        floating.hide()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        inForeground = false
        app.notifier.cancelOngoing()
        stopSelf()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        floating.onConfigurationChanged()
    }

    override fun onDestroy() {
        floating.hide()
        runCatching { unregisterReceiver(screenReceiver) }
        scope.cancel()
        super.onDestroy()
    }

    // ---- Janela flutuante ----

    override fun onTogglePause(sessionId: Long) {
        app.scope.launch { app.controller.togglePause(sessionId) }
    }

    override fun onFinish(sessionId: Long) {
        app.scope.launch { app.controller.finish(sessionId) }
    }

    override fun onNoteChanged(sessionId: Long, text: String) {
        app.controller.saveNoteLater(sessionId, text)
    }

    override fun onConclude(sessionId: Long, text: String) {
        app.controller.saveNoteLater(sessionId, text)
        app.controller.noteDone(sessionId)
    }

    /** "+ Novo" na pílula: abre o Início do app para escolher o modo e o tempo do próximo. */
    override fun onNewSession() {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .setAction(MainActivity.ACTION_NEW)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }.onFailure { Log.w(TAG, "Falha ao abrir o app pelo + Novo", it) }
    }

    companion object {
        /** Liga o serviço. Chamado da tela aberta, do boot ou depois de uma atualização do app. */
        fun start(context: Context, fromBackground: Boolean = false) {
            val app = context.applicationContext as TemporizarApp
            try {
                ContextCompat.startForegroundService(context, Intent(context, SessionService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Serviço não pôde ser iniciado (segundo plano: $fromBackground)", e)
                app.notifier.showResumeHint(app.controller.engine.value.active.lastOrNull())
            }
        }
    }
}
