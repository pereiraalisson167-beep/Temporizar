package br.com.temporizar.app.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import br.com.temporizar.app.MainActivity
import br.com.temporizar.app.TAG
import br.com.temporizar.app.TemporizarApp
import kotlinx.coroutines.launch

/** Botões Pausar e Retomar da notificação. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TemporizarApp
        val id = intent.getLongExtra(MainActivity.EXTRA_SESSION_ID, -1)
        val pending = goAsync()
        app.scope.launch {
            try {
                when (intent.action) {
                    ACTION_PAUSE -> app.controller.pause(id)
                    ACTION_RESUME -> app.controller.resume(id)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Falha ao pausar ou retomar pela notificação", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_PAUSE = "br.com.temporizar.app.PAUSAR"
        const val ACTION_RESUME = "br.com.temporizar.app.RETOMAR"
    }
}

/**
 * Celular ligado de novo ou app atualizado: recalcula as sessões ativas pelo relógio de parede,
 * conclui as regressivas vencidas, reagenda os alarmes e volta a mostrar as sessões.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as TemporizarApp
        val pending = goAsync()
        app.scope.launch {
            try {
                val active = app.controller.recover()
                if (active.isNotEmpty()) SessionService.start(app, fromBackground = true)
            } catch (e: Exception) {
                Log.w(TAG, "Falha ao recuperar a sessão depois do reinício", e)
            } finally {
                pending.finish()
            }
        }
    }
}
