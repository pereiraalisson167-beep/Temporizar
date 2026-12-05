package br.com.temporizar.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Acesso ao banco. As mudanças de estado são UPDATEs condicionados ao estado atual: se a sessão
 * já não está no estado esperado, nada muda e o retorno é 0. Isso torna Finalizar idempotente
 * (o toque em Finalizar e o alarme do 00:00 nunca geram dois registros).
 */
@Dao
interface SessionDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(session: Session): Long

    @Query("SELECT * FROM sessions WHERE status IN ('RODANDO','PAUSADA') ORDER BY id DESC LIMIT 1")
    suspend fun active(): Session?

    @Query("SELECT * FROM sessions WHERE status IN ('RODANDO','PAUSADA') ORDER BY id DESC LIMIT 1")
    fun observeActive(): Flow<Session?>

    /** Sessões em andamento (podem ser várias ao mesmo tempo), da mais antiga para a mais nova. */
    @Query("SELECT * FROM sessions WHERE status IN ('RODANDO','PAUSADA') ORDER BY id")
    suspend fun activeList(): List<Session>

    @Query("SELECT * FROM sessions WHERE status IN ('RODANDO','PAUSADA') ORDER BY id")
    fun observeActiveList(): Flow<List<Session>>

    @Query("SELECT * FROM sessions WHERE id IN (:ids)")
    fun observeByIds(ids: List<Long>): Flow<List<Session>>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun byId(id: Long): Session?

    @Query("SELECT * FROM sessions WHERE id = :id")
    fun observeById(id: Long): Flow<Session?>

    @Query("SELECT * FROM sessions WHERE status = 'CONCLUIDA' ORDER BY startedAtWall DESC")
    fun observeFinished(): Flow<List<Session>>

    @Query("SELECT taskName AS name, MAX(startedAtWall) AS lastAt FROM sessions GROUP BY taskKey ORDER BY lastAt DESC LIMIT 30")
    fun observeRecentNames(): Flow<List<RecentName>>

    @Query(
        "UPDATE sessions SET status = 'PAUSADA', accumulatedMs = :accumulatedMs, runStartElapsed = NULL, " +
            "runStartWall = NULL, bootCount = :bootCount, updatedAt = :now WHERE id = :id AND status = 'RODANDO'"
    )
    suspend fun pause(id: Long, accumulatedMs: Long, bootCount: Int, now: Long): Int

    @Query(
        "UPDATE sessions SET status = 'RODANDO', runStartElapsed = :startElapsed, runStartWall = :startWall, " +
            "bootCount = :bootCount, updatedAt = :now WHERE id = :id AND status = 'PAUSADA'"
    )
    suspend fun resume(id: Long, startElapsed: Long, startWall: Long, bootCount: Int, now: Long): Int

    /** Depois de um reinício do celular: novo trecho com os relógios do boot atual. */
    @Query(
        "UPDATE sessions SET accumulatedMs = :accumulatedMs, runStartElapsed = :startElapsed, runStartWall = :startWall, " +
            "bootCount = :bootCount, interrupted = 1, updatedAt = :now WHERE id = :id AND status = 'RODANDO'"
    )
    suspend fun rebase(id: Long, accumulatedMs: Long, startElapsed: Long, startWall: Long, bootCount: Int, now: Long): Int

    @Query(
        "UPDATE sessions SET status = 'CONCLUIDA', endedAtWall = :endedAtWall, durationMs = :durationMs, " +
            "accumulatedMs = :durationMs, runStartElapsed = NULL, runStartWall = NULL, updatedAt = :now " +
            "WHERE id = :id AND status IN ('RODANDO','PAUSADA')"
    )
    suspend fun finish(id: Long, endedAtWall: Long, durationMs: Long, now: Long): Int

    @Query("UPDATE sessions SET note = :note, updatedAt = :now WHERE id = :id")
    suspend fun updateNote(id: Long, note: String, now: Long): Int

    /** Corrige a duração de uma sessão concluída (o fim passa a ser início + duração). */
    @Query(
        "UPDATE sessions SET durationMs = :durationMs, accumulatedMs = :durationMs, " +
            "endedAtWall = startedAtWall + :durationMs, updatedAt = :now WHERE id = :id AND status = 'CONCLUIDA'"
    )
    suspend fun updateDuration(id: Long, durationMs: Long, now: Long): Int

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun delete(id: Long): Int

    // ---- Backup e planilha ----

    /** Sessões concluídas, da mais antiga para a mais recente. */
    @Query("SELECT * FROM sessions WHERE status = 'CONCLUIDA' ORDER BY startedAtWall, id")
    suspend fun finishedList(): List<Session>

    @Query("SELECT COUNT(*) FROM sessions WHERE status IN ('RODANDO','PAUSADA')")
    suspend fun activeCount(): Int

    @Query("DELETE FROM sessions WHERE status = 'CONCLUIDA'")
    suspend fun deleteFinished()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(sessions: List<Session>)
}

data class RecentName(val name: String, val lastAt: Long)
