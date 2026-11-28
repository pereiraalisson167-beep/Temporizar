package br.com.temporizar.app.system

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import br.com.temporizar.app.EngineState
import br.com.temporizar.app.TAG
import br.com.temporizar.app.TemporizarApp
import br.com.temporizar.app.data.Session
import br.com.temporizar.app.domain.TimeEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Serviço em primeiro plano enquanto há sessão ativa. Ele só exibe o que está no banco: se for
 * encerrado pelo sistema, o tempo continua certo e é recalculado quando ele volta (START_STICKY).
 *
 * O visor da notificação é atualizado na virada do minuto (nunca a cada segundo) e redesenhado
 * na hora em que a tela liga, porque no sono profundo a espera atrasa.
 */
class SessionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    private var inForeground = false
    private val refresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refresh.tryEmit(Unit)
        }
    }

    private val app get() = application as TemporizarApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching { ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_EXPORTED) }
            .onFailure { Log.w(TAG, "Falha ao registrar o aviso de tela ligada", it) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!inForeground) {
            val current = (app.controller.state.value as? EngineState.Rodando)?.session
                ?: (app.controller.state.value as? EngineState.Pausado)?.session
            if (!enterForeground(current)) {
                // O Android não deixou voltar ao primeiro plano (ex.: recriado em segundo plano).
                // A sessão continua no banco; a notificação comum leva de volta ao app.
                scope.launch {
                    app.notifier.showResumeHint(app.controller.recover())
                    stopSelf()
                }
                return START_NOT_STICKY
            }
        }
        if (observer == null) observer = scope.launch { observe() }
        refresh.tryEmit(Unit)
        return START_STICKY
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
        runCatching { app.controller.recover() }.onFailure { Log.w(TAG, "Falha ao recuperar a sessão no serviço", it) }
        app.controller.state.collectLatest { state ->
            when (state) {
                EngineState.Carregando -> Unit
                is EngineState.Rodando -> tick(state.session)
                is EngineState.Pausado -> render(state.session)
                // Confere no banco: logo depois de Iniciar, o estado pode ainda não ter chegado.
                is EngineState.AguardandoNota, EngineState.Ocioso -> if (app.controller.activeNow() == null) stop()
            }
        }
    }

    /** Atualiza a notificação a cada virada de minuto até a sessão mudar. */
    private suspend fun tick(session: Session) {
        while (true) {
            val now = app.controller.now()
            val run = session.toRun()
            if (TimeEngine.isExpired(run, now)) {
                render(session)
                app.controller.checkExpiry()
                return
            }
            render(session)
            val wait = TimeEngine.msUntilDisplayChange(run, now) ?: return
            withTimeoutOrNull(wait + 50) { refresh.first() }
        }
    }

    private fun render(session: Session) {
        app.notifier.showOngoing(session, app.controller.now())
    }

    private fun stop() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        inForeground = false
        app.notifier.cancelOngoing()
        stopSelf()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenReceiver) }
        scope.cancel()
        super.onDestroy()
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
