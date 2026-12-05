package br.com.temporizar.app

import br.com.temporizar.app.data.Session
import br.com.temporizar.app.data.SessionDao
import br.com.temporizar.app.domain.Clock
import br.com.temporizar.app.domain.ClockSource
import br.com.temporizar.app.domain.Mode
import br.com.temporizar.app.domain.Run
import br.com.temporizar.app.domain.Status
import br.com.temporizar.app.domain.TimeEngine
import br.com.temporizar.app.domain.appendSnippet
import br.com.temporizar.app.domain.startLabel
import br.com.temporizar.app.domain.taskKeyOf
import br.com.temporizar.app.system.EndAlarm
import br.com.temporizar.app.system.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId
import java.util.UUID

/**
 * Estado das sessões. Desde a 1.2.0 várias sessões podem correr ao mesmo tempo.
 * - [active]: em andamento (rodando ou pausadas), da mais antiga para a mais nova;
 * - [awaitingIds]: terminaram e aguardam a nota ("O que foi feito nesse período?"), na ordem em
 *   que terminaram; [awaiting] traz essas sessões como estão no banco.
 */
data class Engine(
    val loaded: Boolean = false,
    val active: List<Session> = emptyList(),
    val awaitingIds: List<Long> = emptyList(),
    val awaiting: List<Session> = emptyList(),
    /** [awaiting] já reflete [awaitingIds] (a consulta ao banco terminou). */
    val awaitingLoaded: Boolean = true
) {
    /** Sessões já concluídas cujo card ou tela de nota deve abrir (a primeira da fila). */
    val noteReady: List<Session> get() = awaiting.filter { !it.isActive }
    val isIdle: Boolean get() = active.isEmpty() && awaitingIds.isEmpty()
}

sealed interface StartResult {
    data class Started(val id: Long) : StartResult
    data class Refused(val message: String) : StartResult
}

/**
 * Única porta de entrada para mudar uma sessão. O estado é derivado do banco (as sessões ativas) e
 * de quem aguarda nota. Cada mudança passa por um Mutex e por um UPDATE condicionado ao estado
 * atual, então toques simultâneos (Finalizar no mesmo instante do 00:00) nunca duplicam registro.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionController(
    private val dao: SessionDao,
    private val clock: ClockSource,
    private val alarm: EndAlarm,
    private val notifier: Notifier,
    private val scope: CoroutineScope
) {
    private val mutex = Mutex()
    private val awaitingNote = MutableStateFlow<List<Long>>(emptyList())

    /** As sessões que aguardam nota, como estão no banco, junto com a lista de ids consultada. */
    private val awaitingSessions: Flow<Pair<List<Long>, List<Session>>> = awaitingNote.flatMapLatest { ids ->
        if (ids.isEmpty()) {
            flowOf(ids to emptyList())
        } else {
            dao.observeByIds(ids).map { rows -> ids to ids.mapNotNull { id -> rows.firstOrNull { it.id == id } } }
        }
    }

    /**
     * A lista de quem aguarda nota entra direto (não só pela consulta ao banco): ela muda antes do
     * UPDATE que conclui a sessão, então nunca aparece um instante "sem nada" entre ativa e concluída.
     */
    val engine: StateFlow<Engine> = combine(dao.observeActiveList(), awaitingNote, awaitingSessions) { active, ids, (queried, rows) ->
        Engine(
            loaded = true,
            active = active,
            awaitingIds = ids,
            awaiting = rows.filter { it.id in ids },
            awaitingLoaded = queried == ids
        )
    }.stateIn(scope, SharingStarted.Eagerly, Engine())

    fun now(): Clock = clock.now()

    /** Sessão em andamento mais recente (ou null). */
    suspend fun activeNow(): Session? = dao.active()

    suspend fun activeList(): List<Session> = dao.activeList()

    suspend fun byId(id: Long): Session? = dao.byId(id)

    fun observe(id: Long): Flow<Session?> = dao.observeById(id)

    fun finished(): Flow<List<Session>> = dao.observeFinished()

    /**
     * Começa uma sessão nova, mesmo com outras em andamento. O app não pede nome: o cabeçalho é a
     * data e a hora de início ("05/12/2026 22:30"), gravado no lugar do nome da atividade.
     */
    suspend fun start(mode: Mode, plannedMs: Long?, projectId: Long? = null): StartResult = mutex.withLock {
        if (mode == Mode.REGRESSIVA && (plannedMs == null || plannedMs < TimeEngine.MINUTE_MS)) {
            return@withLock StartResult.Refused("O tempo mínimo é 1 minuto")
        }
        val now = clock.now()
        val label = startLabel(now.wall, ZoneId.systemDefault())
        val session = Session(
            uuid = UUID.randomUUID().toString(),
            taskName = label,
            taskKey = taskKeyOf(label),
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
        scheduleEnd(id, session.toRun(), now)
        StartResult.Started(id)
    }

    suspend fun pause(id: Long) = mutex.withLock {
        val s = dao.byId(id) ?: return@withLock
        if (s.statusEnum != Status.RODANDO) return@withLock
        val now = clock.now()
        val paused = TimeEngine.pause(s.toRun(), now)
        if (dao.pause(id, paused.accumulatedMs, now.bootCount, now.wall) > 0) alarm.cancel(id)
    }

    suspend fun resume(id: Long) = mutex.withLock {
        val s = dao.byId(id) ?: return@withLock
        if (s.statusEnum != Status.PAUSADA) return@withLock
        val now = clock.now()
        if (dao.resume(id, now.elapsed, now.wall, now.bootCount, now.wall) > 0) {
            scheduleEnd(id, TimeEngine.resume(s.toRun(), now), now)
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

    /** Alarme do fim: registra o fim das regressivas que zeraram; se disparou cedo, reagenda. */
    suspend fun onAlarm() {
        checkExpiry()
    }

    /**
     * Chamado pelo alarme, pelo serviço e pelas telas quando um visor chega a 00:00: registra o fim
     * de toda regressiva que zerou e reagenda o alarme das outras. Devolve se alguma terminou.
     */
    suspend fun checkExpiry(): Boolean = mutex.withLock {
        val now = clock.now()
        var ended = false
        for (s in dao.activeList()) {
            if (s.statusEnum != Status.RODANDO) continue
            val run = recoverLocked(s, now)
            if (TimeEngine.isExpired(run, now)) {
                val done = finishLocked(s, run, now)
                if (done != null) {
                    notifier.showEnd(done, rebooted = run.interrupted)
                    ended = true
                }
            } else {
                scheduleEnd(s.id, run, now)
            }
        }
        ended
    }

    /**
     * Ao abrir o app, no boot e depois de uma atualização: corrige o trecho das sessões se o celular
     * reiniciou, conclui as regressivas vencidas e reagenda os alarmes. Devolve as que seguem ativas.
     */
    suspend fun recover(): List<Session> = mutex.withLock {
        val now = clock.now()
        val still = mutableListOf<Session>()
        for (s in dao.activeList()) {
            val wasRebooted = TimeEngine.needsReboot(s.toRun(), now)
            val run = recoverLocked(s, now)
            if (run.status == Status.RODANDO && TimeEngine.isExpired(run, now)) {
                val done = finishLocked(s, run, now)
                if (done != null) notifier.showEnd(done, rebooted = run.interrupted)
                continue
            }
            if (run.status == Status.RODANDO) scheduleEnd(s.id, run, now)
            if (wasRebooted) notifier.showRebootNotice(s)
            dao.byId(s.id)?.takeIf { it.isActive }?.let { still += it }
        }
        still
    }

    /** A tela ou o card de nota foi concluído ou fechado. A nota já está no banco. */
    fun noteDone(id: Long) {
        awaitingNote.update { ids -> ids - id }
        notifier.cancelEnd(id)
    }

    /** Anota o fim da sessão aberta pela notificação, mesmo depois de o processo ter sido recriado. */
    fun awaitNote(id: Long) {
        awaitingNote.update { ids -> if (id in ids) ids else ids + id }
    }

    suspend fun saveNote(id: Long, note: String) {
        dao.updateNote(id, note, clock.now().wall)
    }

    /**
     * "Anotar no Temporizar" e Compartilhar: anexa o trecho ("• trecho" em linha nova) à nota da
     * sessão em andamento mais recente ou, se nenhuma estiver em andamento, à que aguarda a nota.
     * Grava na hora.
     * Devolve a sessão anotada, ou null se não houver nenhuma.
     */
    suspend fun appendToCurrent(snippet: String): Session? = mutex.withLock {
        val target = dao.active() ?: awaitingNote.value.lastOrNull()?.let { dao.byId(it) } ?: return@withLock null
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
        // Marca "aguardando nota" antes do UPDATE: assim a sessão passa direto de ativa para
        // aguardando nota, sem um instante sem nada no meio (que faria o serviço se encerrar).
        val wasAwaiting = s.id in awaitingNote.value
        awaitNote(s.id)
        val changed = dao.finish(s.id, f.endedAtWall, f.durationMs, now.wall)
        if (changed == 0) {
            if (!wasAwaiting) awaitingNote.update { ids -> ids - s.id }
            return null
        }
        alarm.cancel(s.id)
        return dao.byId(s.id)
    }

    private fun scheduleEnd(id: Long, run: Run, now: Clock) {
        val at = TimeEngine.endAtElapsed(run, now)
        if (at != null) alarm.schedule(id, at) else alarm.cancel(id)
    }
}
