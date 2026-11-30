package br.com.temporizar.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import br.com.temporizar.app.domain.HistoryItem
import br.com.temporizar.app.domain.Mode
import br.com.temporizar.app.domain.Run
import br.com.temporizar.app.domain.Status
import kotlinx.serialization.Serializable

/**
 * Uma sessão de tempo. É a fonte da verdade: serviço, notificação e telas só mostram o que está
 * aqui. Se o processo morrer, o tempo é recalculado destes campos (ver domain/TimeEngine.kt).
 *
 * `mode` e `status` são gravados como texto (nomes de [Mode] e [Status]).
 *
 * Também é o formato das sessões no arquivo de backup: campo novo precisa de valor padrão, para
 * backups antigos continuarem restaurando.
 */
@Serializable
@Entity(
    tableName = "sessions",
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["status"]),
        Index(value = ["taskKey"]),
        Index(value = ["startedAtWall"]),
        Index(value = ["projectId"])
    ]
)
data class Session(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uuid: String,
    val taskName: String,
    val taskKey: String,
    val mode: String,
    /** Tempo planejado da regressiva; nulo no cronômetro. */
    val plannedMs: Long?,
    val status: String,
    val startedAtWall: Long,
    /** Início do trecho atual (elapsedRealtime e relógio de parede); nulos se pausada ou concluída. */
    val runStartElapsed: Long?,
    val runStartWall: Long?,
    /** Tempo dos trechos já encerrados (pausas não contam). */
    val accumulatedMs: Long,
    /** Settings.Global.BOOT_COUNT de quando o trecho atual começou. */
    val bootCount: Int,
    val endedAtWall: Long?,
    val durationMs: Long?,
    @ColumnInfo(defaultValue = "") val note: String = "",
    /** O celular reiniciou durante a sessão: a duração pode ser corrigida. */
    @ColumnInfo(defaultValue = "0") val interrupted: Boolean = false,
    val updatedAt: Long,
    /** Projeto (categoria) da sessão; nulo quando não tem. Desde a versão 2 do banco. */
    val projectId: Long? = null
) {
    val modeEnum: Mode get() = runCatching { Mode.valueOf(mode) }.getOrDefault(Mode.CRONOMETRO)
    val statusEnum: Status get() = runCatching { Status.valueOf(status) }.getOrDefault(Status.CONCLUIDA)
    val isActive: Boolean get() = statusEnum == Status.RODANDO || statusEnum == Status.PAUSADA

    fun toRun(): Run = Run(
        mode = modeEnum,
        plannedMs = plannedMs,
        status = statusEnum,
        accumulatedMs = accumulatedMs,
        runStartElapsed = runStartElapsed,
        runStartWall = runStartWall,
        bootCount = bootCount,
        interrupted = interrupted
    )

    fun toHistoryItem(): HistoryItem = HistoryItem(
        id = id,
        taskName = taskName,
        taskKey = taskKey,
        startedAtWall = startedAtWall,
        endedAtWall = endedAtWall ?: startedAtWall,
        durationMs = durationMs ?: accumulatedMs,
        note = note,
        projectId = projectId,
        interrupted = interrupted
    )
}
