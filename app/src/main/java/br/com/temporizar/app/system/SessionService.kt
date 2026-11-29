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
import br.com.temporizar.app.EngineState
import br.com.temporizar.app.TAG
import br.com.temporizar.app.TemporizarApp
import br.com.temporizar.app.logFailure
import br.com.temporizar.app.data.Session
import br.com.temporizar.app.domain.TimeEngine
import br.com.temporizar.app.overlay.FloatingWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Serviço em primeiro plano enquanto há sessão ativa (ou um card de nota na tela). Ele só exibe o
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
            // Lê a sessão do banco e mostra a pílula antes de pedir o primeiro plano: no Android 15,
            // um app com sobreposição só volta ao primeiro plano em segundo plano com a janela visível.
            val session = currentSession()
            if (session != null && session.isActive && !app.appVisible.value) {
                floating.showSession(session, app.controller.now())
            }
            if (!enterForeground(session)) {
                // O Android não deixou voltar ao primeiro plano. A sessão continua no banco; a
                // notificação comum leva de volta ao app.
                floating.hide()
                app.notifier.showResumeHint(session)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (observer == null) observer = scope.launch { observe() }
        refresh.tryEmit(Unit)
        return START_STICKY
    }

    /** Sessão ativa: do estado já carregado ou, logo depois de o processo nascer, do banco. */
    private fun currentSession(): Session? {
        when (val s = app.controller.state.value) {
            is EngineState.Rodando -> return s.session
            is EngineState.Pausado -> return s.session
            else -> Unit
        }
        return runCatching {
            runBlocking(Dispatchers.IO) { withTimeoutOrNull(1500) { app.controller.activeNow() } }
        }.getOrNull()
    }

    private fun enterForeground(session: Session?): Boolean {
        val notification = app.notifier.ongoing(session, app.controller.now())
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
        // Recria o trecho se o celular reiniciou e reagenda o alarme do fim.
        logFailure("Falha ao recuperar a sessão no serviço") { app.controller.recover() }
        combine(app.controller.state, app.appVisible) { state, visible -> state to visible }
            .collectLatest { (state, visible) ->
                when (state) {
                    EngineState.Carregando -> Unit
                    is EngineState.Rodando -> tick(state.session, visible)
                    is EngineState.Pausado -> render(state.session, visible)
                    is EngineState.AguardandoNota -> awaitingNote(state.sessionId, visible)
                    // Confere no banco: logo depois de Iniciar, o estado pode ainda não ter chegado.
                    EngineState.Ocioso -> if (app.controller.activeNow() == null) stop()
                }
            }
    }

    /** Atualiza notificação e pílula a cada virada de minuto até a sessão mudar. */
    private suspend fun tick(session: Session, appVisible: Boolean) {
        while (true) {
            val now = app.controller.now()
            val run = session.toRun()
            render(session, appVisible)
            if (TimeEngine.isExpired(run, now)) {
                app.controller.checkExpiry()
                return
            }
            val wait = TimeEngine.msUntilDisplayChange(run, now) ?: return
            withTimeoutOrNull(wait + 50) { refresh.first() }
        }
    }

    private fun render(session: Session, appVisible: Boolean) {
        val now = app.controller.now()
        app.notifier.showOngoing(session, now)
        if (appVisible) {
            floating.hide()
        } else if (floating.isShowing) {
            floating.update(session, now)
        } else {
            floating.showSession(session, now)
        }
    }

    /**
     * Fim do tempo: com a sobreposição, abre o card "O que foi feito nesse período?" e o serviço
     * fica até a nota ser concluída. Sem ela, ou com o app na tela, a tela de nota do app assume.
     */
    private suspend fun awaitingNote(id: Long, appVisible: Boolean) {
        if (appVisible || !floating.canDraw()) {
            floating.hide()
            if (app.controller.activeNow() == null) stop()
            return
        }
        // Acompanha a sessão concluída: um trecho anotado por fora ("Anotar no Temporizar",
        // Compartilhar) aparece no card na hora.
        app.controller.observe(id).collect { session ->
            when {
                session == null -> {
                    floating.hide()
                    if (app.controller.activeNow() == null) stop()
                }
                floating.showFinished(session) -> app.notifier.showOngoing(session, app.controller.now())
                app.controller.activeNow() == null -> stop()
            }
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

    companion object {
        /** Liga o serviço. Chamado da tela aberta, do boot ou depois de uma atualização do app. */
        fun start(context: Context, fromBackground: Boolean = false) {
            val app = context.applicationContext as TemporizarApp
            try {
                ContextCompat.startForegroundService(context, Intent(context, SessionService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Serviço não pôde ser iniciado (segundo plano: $fromBackground)", e)
                val session = (app.controller.state.value as? EngineState.Rodando)?.session
                    ?: (app.controller.state.value as? EngineState.Pausado)?.session
                app.notifier.showResumeHint(session)
            }
        }
    }
}
