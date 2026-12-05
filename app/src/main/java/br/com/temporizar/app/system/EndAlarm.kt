package br.com.temporizar.app.system

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import br.com.temporizar.app.TAG
import br.com.temporizar.app.TemporizarApp
import kotlinx.coroutines.launch

/**
 * Alarme do fim da regressiva, um por sessão (várias podem correr ao mesmo tempo). Usa elapsedRealtime (não muda se o relógio for ajustado) e dispara
 * mesmo com a tela apagada. Com alarme exato negado, cai para o alarme aproximado sem quebrar.
 */
class EndAlarm(private val context: Context) {

    private val manager: AlarmManager? = context.getSystemService(AlarmManager::class.java)

    fun canBeExact(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager?.canScheduleExactAlarms() == true

    fun schedule(sessionId: Long, atElapsed: Long) {
        val am = manager ?: return
        val pi = pendingIntent(sessionId)
        val exact = runCatching {
            if (canBeExact()) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, atElapsed, pi)
                true
            } else {
                false
            }
        }.getOrElse {
            Log.w(TAG, "Alarme exato recusado; usando o aproximado", it)
            false
        }
        if (!exact) {
            runCatching { am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, atElapsed, pi) }
                .onFailure { Log.w(TAG, "Falha ao agendar o alarme do fim", it) }
        }
    }

    fun cancel(sessionId: Long) {
        runCatching { manager?.cancel(pendingIntent(sessionId)) }
            .onFailure { Log.w(TAG, "Falha ao cancelar o alarme do fim", it) }
    }

    /** O código de pedido separa os alarmes das sessões (o extra não entra na comparação do Android). */
    private fun pendingIntent(sessionId: Long): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE + (sessionId % 1_000_000L).toInt(),
        Intent(context, AlarmReceiver::class.java)
            .setAction(ACTION_END)
            .putExtra(EXTRA_SESSION_ID, sessionId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    companion object {
        const val ACTION_END = "br.com.temporizar.app.FIM_DO_TEMPO"
        const val EXTRA_SESSION_ID = "sessionId"
        private const val REQUEST_CODE = 100
    }
}

/** Recebe o alarme do fim: registra o fim das regressivas que zeraram e reagenda as outras. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TemporizarApp
        val pending = goAsync()
        app.scope.launch {
            try {
                app.controller.onAlarm()
            } catch (e: Exception) {
                Log.w(TAG, "Falha ao tratar o alarme do fim", e)
            } finally {
                pending.finish()
            }
        }
    }
}
