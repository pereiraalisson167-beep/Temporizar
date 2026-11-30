package br.com.temporizar.app

import br.com.temporizar.app.data.RecentName
import br.com.temporizar.app.data.Session
import br.com.temporizar.app.data.SessionDao
import br.com.temporizar.app.domain.Clock
import br.com.temporizar.app.domain.ClockSource
import br.com.temporizar.app.domain.Mode
import br.com.temporizar.app.domain.Run
import br.com.temporizar.app.domain.Status
import br.com.temporizar.app.domain.TimeEngine
import br.com.temporizar.app.domain.appendSnippet
import br.com.temporizar.app.domain.cleanName
import br.com.temporizar.app.domain.taskKeyOf
import br.com.temporizar.app.system.EndAlarm
import br.com.temporizar.app.system.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** Estado da sessão: Ocioso → Rodando ⇄ Pausado → AguardandoNota → Ocioso. */
sealed interface EngineState {
    data object Carregando : EngineState
    data object Ocioso : EngineState
    data class Rodando(val session: Session) : EngineState
    data class Pausado(val session: Session) : EngineState
    data class AguardandoNota(val sessionId: Long) : EngineState
}

sealed interface StartResult {
    data class Started(val id: Long) : StartResult
    data class Refused(val message: String) : StartResult
}

/**
 * Única porta de entrada para mudar uma sessão. O estado é derivado do banco (a sessão ativa) e
 * de quem aguarda nota. Cada mudança passa por um Mutex e por um UPDATE condicionado ao estado
 * atual, então toques simultâneos (Finalizar no mesmo instante do 00:00) nunca duplicam registro.
 */
class SessionController(
    private val dao: SessionDao,
    private val clock: ClockSource,
    private val alarm: EndAlarm,
    private val notifier: Notifier,
    private val scope: CoroutineScope
) {
    private val mutex = Mutex()
    private val awaitingNote = MutableStateFlow<Long?>(null)

    val state: StateFlow<EngineState> = combine(dao.observeActive(), awaitingNote) { active, pending ->
        when {
            active != null && active.statusEnum == Status.RODANDO -> EngineState.Rodando(active)
            active != null -> EngineState.Pausado(active)
            pending != null -> EngineState.AguardandoNota(pending)
            else -> EngineState.Ocioso
        }
    }.stateIn(scope, SharingStarted.Eagerly, EngineState.Carregando)

    fun now(): Clock = clock.now()

    suspend fun activeNow(): Session? = dao.active()

    suspend fun byId(id: Long): Session? = dao.byId(id)

    fun observe(id: Long): Flow<Session?> = dao.observeById(id)

    fun finished(): Flow<List<Session>> = dao.observeFinished()

    fun recentNames(): Flow<List<RecentName>> = dao.observeRecentNames()

    suspend fun start(name: String, mode: Mode, plannedMs: Long?, projectId: Long? = null): StartResult = mutex.withLock {
        val clean = cleanName(name)
        if (clean.isEmpty()) return@withLock StartResult.Refused("Digite o nome da atividade")
        if (mode == Mode.REGRESSIVA && (plannedMs == null || plannedMs < TimeEngine.MINUTE_MS)) {
            return@withLock StartResult.Refused("O tempo mínimo é 1 minuto")
        }
        dao.active()?.let { return@withLock StartResult.Refused("Já há uma sessão em andamento: ${it.taskName}") }
        val now = clock.now()
        val session = Session(
            uuid = UUID.randomUUID().toString(),
            taskName = clean,
            taskKey = taskKeyOf(clean),
            mode = mode.name,
            plannedMs = if (mode == Mode.REGRESSIVA) plannedMs else null,
            status = Status.RODANDO.name,
            startedAtWall = now.wall,
            runStartElapsed = now.elapsed,
            runStartWall = now.wall,
            accumulatedMs = 0,
            bootCount = now.bootCount,
            endedAtWall = null,
            durationMs = null,
            updatedAt = now.wall,
            projectId = projectId
        )
        val id = dao.insert(session)
        awaitingNote.value = null
        notifier.cancelEnd()
        scheduleEnd(session.toRun(), now)
        StartResult.Started(id)
    }

    suspend fun pause(id: Long) = mutex.withLock {
        val s = dao.byId(id) ?: return@withLock
        if (s.statusEnum != Status.RODANDO) return@withLock
        val now = clock.now()
        val paused = TimeEngine.pause(s.toRun(), now)
        if (dao.pause(id, paused.accumulatedMs, now.bootCount, now.wall) > 0) alarm.cancel()
    }

    suspend fun resume(id: Long) = mutex.withLock {
        val s = dao.byId(id) ?: return@withLock
        if (s.statusEnum != Status.PAUSADA) return@withLock
        val now = clock.now()
        if (dao.resume(id, now.elapsed, now.wall, now.bootCount, now.wall) > 0) {
            scheduleEnd(TimeEngine.resume(s.toRun(), now), now)
        }
    }

    suspend fun togglePause(id: Long) {
        val s = dao.byId(id) ?: return
        if (s.statusEnum == Status.RODANDO) pause(id) else if (s.statusEnum == Status.PAUSADA) resume(id)
    }

    /** Finalizar pelo usuário. Devolve true se esta chamada registrou o fim. */
    suspend fun finish(id: Long): Boolean = mutex.withLock {
        val s = dao.byId(id) ?: return@withLock false
        if (!s.isActive) return@withLock false
        val now = clock.now()
        finishLocked(s, recoverLocked(s, now), now) != null
    }

    /** Alarme do fim: registra o fim se a regressiva zerou; se disparou cedo, reagenda. */
    suspend fun onAlarm() {
        checkExpiry()
    }

    /** Chamado pelo alarme, pelo serviço e pelas telas quando o visor chega a 00:00. */
    suspend fun checkExpiry(): Boolean = mutex.withLock {
        val s = dao.active() ?: return@withLock false
        if (s.statusEnum != Status.RODANDO) return@withLock false
        val now = clock.now()
        val run = recoverLocked(s, now)
        if (TimeEngine.isExpired(run, now)) {
            val done = finishLocked(s, run, now)
            if (done != null) notifier.showEnd(done, rebooted = run.interrupted)
            done != null
        } else {
            scheduleEnd(run, now)
            false
        }
    }

    /**
     * Ao abrir o app, no boot e depois de uma atualização: corrige o trecho se o celular
     * reiniciou, conclui a regressiva vencida e reagenda o alarme. Devolve a sessão ativa.
     */
    suspend fun recover(): Session? = mutex.withLock {
        val s = dao.active() ?: return@withLock null
        val now = clock.now()
        val wasRebooted = TimeEngine.needsReboot(s.toRun(), now)
        val run = recoverLocked(s, now)
        if (run.status == Status.RODANDO && TimeEngine.isExpired(run, now)) {
            val done = finishLocked(s, run, now)
            if (done != null) notifier.showEnd(done, rebooted = run.interrupted)
            return@withLock null
        }
        if (run.status == Status.RODANDO) scheduleEnd(run, now)
        if (wasRebooted) notifier.showRebootNotice(s)
        dao.byId(s.id)
    }

    /** A tela de nota foi concluída ou fechada: volta ao Ocioso. A nota já está no banco. */
    fun noteDone(id: Long) {
        if (awaitingNote.value == id) awaitingNote.value = null
        notifier.cancelEnd()
    }

    /** Anota o fim da sessão aberta pela notificação, mesmo depois de o processo ter sido recriado. */
    fun awaitNote(id: Long) {
        awaitingNote.value = id
    }

    suspend fun saveNote(id: Long, note: String) {
        dao.updateNote(id, note, clock.now().wall)
    }

    /**
     * "Anotar no Temporizar" e Compartilhar: anexa o trecho ("• trecho" em linha nova) à nota da
     * sessão em andamento ou, se ela acabou de terminar, à que aguarda a nota. Grava na hora.
     * Devolve a sessão anotada, ou null se não houver nenhuma.
     */
    suspend fun appendToCurrent(snippet: String): Session? = mutex.withLock {
        val target = dao.active() ?: awaitingNote.value?.let { dao.byId(it) } ?: return@withLock null
        val note = appendSnippet(target.note, snippet)
        if (note != target.note) dao.updateNote(target.id, note, clock.now().wall)
        target
    }

    /** Grava a nota mesmo que a tela já tenha sido fechada. */
    fun saveNoteLater(id: Long, note: String) {
        scope.launch {
            logFailure("Falha ao gravar a nota") { saveNote(id, note) }
        }
    }

    suspend fun saveDuration(id: Long, durationMs: Long) {
        dao.updateDuration(id, durationMs.coerceAtLeast(0), clock.now().wall)
    }

    suspend fun delete(session: Session) {
        dao.delete(session.id)
    }

    suspend fun restore(session: Session) {
        dao.insert(session)
    }

    // ---- Só com o mutex na mão ----

    /** Se o celular reiniciou no meio do trecho, grava o trecho recalculado pelo relógio de parede. */
    private suspend fun recoverLocked(s: Session, now: Clock): Run {
        val run = s.toRun()
        if (!TimeEngine.needsReboot(run, now)) return run
        val fixed = TimeEngine.recoverAfterReboot(run, now)
        dao.rebase(s.id, fixed.accumulatedMs, fixed.runStartElapsed ?: now.elapsed, fixed.runStartWall ?: now.wall, now.bootCount, now.wall)
        return fixed
    }

    private suspend fun finishLocked(s: Session, run: Run, now: Clock): Session? {
        val f = TimeEngine.finish(run, now)
        // Marca "aguardando nota" antes do UPDATE: assim o estado passa direto de Rodando para
        // AguardandoNota, sem um instante de Ocioso no meio (que faria o serviço se encerrar).
        val previous = awaitingNote.value
        awaitingNote.value = s.id
        val changed = dao.finish(s.id, f.endedAtWall, f.durationMs, now.wall)
        if (changed == 0) {
            awaitingNote.value = previous
            return null
        }
        alarm.cancel()
        return dao.byId(s.id)
    }

    private fun scheduleEnd(run: Run, now: Clock) {
        val at = TimeEngine.endAtElapsed(run, now)
        if (at != null) alarm.schedule(at) else alarm.cancel()
    }
}
