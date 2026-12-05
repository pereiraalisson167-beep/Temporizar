package br.com.temporizar.app.system

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import br.com.temporizar.app.MainActivity
import br.com.temporizar.app.R
import br.com.temporizar.app.TAG
import br.com.temporizar.app.data.Session
import br.com.temporizar.app.domain.Clock
import br.com.temporizar.app.domain.Mode
import br.com.temporizar.app.domain.Status
import br.com.temporizar.app.domain.TimeEngine
import br.com.temporizar.app.domain.shortLabel

/**
 * Notificações do app, em três canais:
 * - "Sessão em andamento": silenciosa, fixa enquanto a sessão está ativa;
 * - "Fim do tempo": vibração e som quando a regressiva zera (ajustável nas configurações do Android);
 * - "Avisos": celular reiniciou durante a sessão.
 */
class Notifier(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val session = NotificationChannel(CHANNEL_SESSION, "Sessão em andamento", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Mostra o tempo da sessão. Não faz som."
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        val end = NotificationChannel(CHANNEL_END, "Fim do tempo", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Vibra e toca quando a contagem regressiva termina."
            enableVibration(true)
            vibrationPattern = VIBRATION
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }
        val notices = NotificationChannel(CHANNEL_NOTICES, "Avisos", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Avisos sobre as sessões, como um reinício do celular durante a contagem."
        }
        nm.createNotificationChannels(listOf(session, end, notices))
    }

    fun canPost(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Texto do tempo: "00:25 restantes", "00:12 decorridos", "Pausado · 00:15 restantes". */
    fun timeText(session: Session, now: Clock): String {
        val run = session.toRun()
        val shown = TimeEngine.display(run, now)
        val base = if (session.modeEnum == Mode.REGRESSIVA) "$shown restantes" else "$shown decorridos"
        return if (session.statusEnum == Status.PAUSADA) "Pausado · $base" else base
    }

    /** Notificação fixa da sessão em andamento (também usada pelo serviço em primeiro plano). */
    fun ongoing(session: Session?, now: Clock): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_SESSION)
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setContentTitle(session?.taskName ?: "Temporizar")
            .setContentText(
                when {
                    session == null -> "Sessão em andamento"
                    !session.isActive -> "Tempo encerrado · ${TimeEngine.formatDuration(session.durationMs ?: session.accumulatedMs)} · anote o que foi feito"
                    else -> timeText(session, now)
                }
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp())
        if (session != null && session.isActive) {
            if (session.statusEnum == Status.RODANDO) {
                builder.addAction(0, "Pausar", actionBroadcast(ActionReceiver.ACTION_PAUSE, session.id, 11))
            } else {
                builder.addAction(0, "Retomar", actionBroadcast(ActionReceiver.ACTION_RESUME, session.id, 12))
            }
            builder.addAction(0, "Finalizar", activityIntent(MainActivity.ACTION_FINISH, session.id, 13))
        }
        return builder.build()
    }

    /**
     * Notificação fixa para várias sessões ao mesmo tempo: uma linha por sessão (cabeçalho e tempo).
     * Com uma sessão só, é a notificação de sempre, com Pausar/Retomar e Finalizar.
     */
    fun ongoing(sessions: List<Session>, now: Clock): Notification {
        if (sessions.size <= 1) return ongoing(sessions.firstOrNull(), now)
        val lines = sessions.map { s -> "${shortLabel(s.taskName)} · ${timeText(s, now)}" }
        val title = "${sessions.size} sessões em andamento"
        val style = NotificationCompat.InboxStyle().setBigContentTitle(title)
        lines.forEach { style.addLine(it) }
        return NotificationCompat.Builder(context, CHANNEL_SESSION)
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setContentTitle(title)
            .setContentText(lines.joinToString(" | "))
            .setStyle(style)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp())
            .build()
    }

    @SuppressLint("MissingPermission")
    fun showOngoing(session: Session, now: Clock) = showOngoing(listOf(session), now)

    @SuppressLint("MissingPermission")
    fun showOngoing(sessions: List<Session>, now: Clock) {
        if (!canPost()) return
        runCatching { manager.notify(ID_ONGOING, ongoing(sessions, now)) }
            .onFailure { Log.w(TAG, "Falha ao atualizar a notificação da sessão", it) }
    }

    /** Usada quando o Android não deixa o serviço voltar ao primeiro plano: o tempo segue certo no banco. */
    @SuppressLint("MissingPermission")
    fun showResumeHint(session: Session?) {
        if (!canPost()) return
        val n = NotificationCompat.Builder(context, CHANNEL_SESSION)
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setContentTitle(session?.taskName ?: "Temporizar")
            .setContentText("Sessão em andamento — toque para continuar")
            .setOngoing(false)
            .setSilent(true)
            .setShowWhen(false)
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        runCatching { manager.notify(ID_ONGOING, n) }
            .onFailure { Log.w(TAG, "Falha ao mostrar o aviso de sessão em andamento", it) }
    }

    fun cancelOngoing() {
        runCatching { manager.cancel(ID_ONGOING) }
    }

    /** Fim da regressiva: vibra e toca (canal "Fim do tempo"); tocar abre a tela de nota. */
    @SuppressLint("MissingPermission")
    fun showEnd(session: Session, rebooted: Boolean = false) {
        if (!canPost()) return
        val duration = TimeEngine.formatDuration(session.durationMs ?: session.plannedMs ?: 0)
        val detail = buildString {
            append(session.taskName).append(" · ").append(duration)
            if (rebooted) append(" · o celular reiniciou durante a sessão")
        }
        val n = NotificationCompat.Builder(context, CHANNEL_END)
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setContentTitle("Tempo encerrado — toque para anotar")
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVibrate(VIBRATION)
            .setDefaults(NotificationCompat.DEFAULT_SOUND)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(activityIntent(MainActivity.ACTION_NOTE, session.id, endId(session.id)))
            .build()
        runCatching { manager.notify(endId(session.id), n) }
            .onFailure { Log.w(TAG, "Falha ao mostrar o fim do tempo", it) }
    }

    /** Tira o aviso "Tempo encerrado" dessa sessão (cada sessão tem o seu). */
    fun cancelEnd(sessionId: Long) {
        runCatching {
            manager.cancel(endId(sessionId))
            manager.cancel(ID_END) // aviso único das versões até a 1.1.0
        }
    }

    private fun endId(sessionId: Long): Int = ID_END_BASE + (sessionId % 1_000_000L).toInt()

    /** O celular reiniciou com uma sessão em andamento. */
    @SuppressLint("MissingPermission")
    fun showRebootNotice(session: Session) {
        if (!canPost()) return
        val text = "O celular reiniciou durante \"${session.taskName}\". O tempo foi recalculado pelo relógio; " +
            "ao finalizar, confira a duração."
        val n = NotificationCompat.Builder(context, CHANNEL_NOTICES)
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setContentTitle("Sessão retomada depois do reinício")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        runCatching { manager.notify(ID_REBOOT, n) }
            .onFailure { Log.w(TAG, "Falha ao mostrar o aviso de reinício", it) }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        10,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun activityIntent(action: String, sessionId: Long, requestCode: Int): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode,
        Intent(context, MainActivity::class.java)
            .setAction(action)
            .putExtra(MainActivity.EXTRA_SESSION_ID, sessionId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun actionBroadcast(action: String, sessionId: Long, requestCode: Int): PendingIntent = PendingIntent.getBroadcast(
        context,
        requestCode,
        Intent(context, ActionReceiver::class.java)
            .setAction(action)
            .putExtra(MainActivity.EXTRA_SESSION_ID, sessionId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    companion object {
        const val CHANNEL_SESSION = "sessao_em_andamento"
        const val CHANNEL_END = "fim_do_tempo"
        const val CHANNEL_NOTICES = "avisos"
        const val ID_ONGOING = 1
        const val ID_END = 2
        const val ID_REBOOT = 3
        private const val ID_END_BASE = 1000
        val VIBRATION = longArrayOf(0, 500, 250, 500, 250, 800)
    }
}
