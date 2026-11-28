package br.com.temporizar.app.domain

import java.util.Locale

/**
 * Motor de tempo: funções puras, sem Android, testadas em TimeEngineTest.
 *
 * O tempo nunca é contado somando segundos. Ele é sempre recalculado a partir do que está
 * gravado no banco:
 *
 *     decorrido = accumulatedMs + (elapsedRealtime agora − runStartElapsed)
 *
 * `elapsedRealtime` não muda quando o usuário ajusta o relógio, mas zera quando o celular
 * reinicia. Por isso cada trecho guarda também o relógio de parede (`runStartWall`) e o número de
 * inicializações do aparelho (`bootCount`): se o celular reiniciou, o trecho é recalculado pelo
 * relógio de parede (ver [recoverAfterReboot]).
 */

enum class Mode { REGRESSIVA, CRONOMETRO }

enum class Status { RODANDO, PAUSADA, CONCLUIDA }

/** Leitura dos relógios num instante: tempo desde o boot, relógio de parede e nº do boot. */
data class Clock(val elapsed: Long, val wall: Long, val bootCount: Int)

/** Fonte do instante atual; injetável para os testes. */
fun interface ClockSource {
    fun now(): Clock
}

/** Os campos de uma sessão que o motor usa para calcular o tempo. */
data class Run(
    val mode: Mode,
    val plannedMs: Long?,
    val status: Status,
    val accumulatedMs: Long,
    val runStartElapsed: Long?,
    val runStartWall: Long?,
    val bootCount: Int,
    val interrupted: Boolean = false
)

object TimeEngine {

    const val MINUTE_MS = 60_000L

    /** Tempo já decorrido na sessão, em milissegundos exatos. */
    fun elapsedMs(run: Run, now: Clock): Long {
        if (run.status != Status.RODANDO) return run.accumulatedMs.coerceAtLeast(0)
        val start = run.runStartElapsed ?: return run.accumulatedMs.coerceAtLeast(0)
        val segment = if (needsReboot(run, now)) {
            // O celular reiniciou: o trecho é medido pelo relógio de parede.
            now.wall - (run.runStartWall ?: now.wall)
        } else {
            now.elapsed - start
        }
        return (run.accumulatedMs + segment.coerceAtLeast(0)).coerceAtLeast(0)
    }

    /** Quanto falta na regressiva (nunca negativo). Nulo no cronômetro. */
    fun remainingMs(run: Run, now: Clock): Long? {
        val planned = run.plannedMs ?: return null
        if (run.mode != Mode.REGRESSIVA) return null
        return (planned - elapsedMs(run, now)).coerceAtLeast(0)
    }

    /** A regressiva chegou a zero. */
    fun isExpired(run: Run, now: Clock): Boolean {
        val remaining = remainingMs(run, now) ?: return false
        return remaining <= 0
    }

    /**
     * Minutos mostrados no visor.
     * Regressiva: arredonda o que falta para cima (de 25:00 a 24:01 mostra 25; de 0:59 a 0:01
     * mostra 1; no zero mostra 0). Cronômetro: arredonda o decorrido para baixo.
     */
    fun displayMinutes(run: Run, now: Clock): Long {
        val remaining = remainingMs(run, now)
        return if (remaining != null) ceilMinutes(remaining) else floorMinutes(elapsedMs(run, now))
    }

    /** Texto do visor, sempre HH:MM. */
    fun display(run: Run, now: Clock): String = formatHhMm(displayMinutes(run, now))

    fun ceilMinutes(ms: Long): Long = if (ms <= 0) 0 else (ms + MINUTE_MS - 1) / MINUTE_MS

    fun floorMinutes(ms: Long): Long = if (ms <= 0) 0 else ms / MINUTE_MS

    /** Minutos em HH:MM ("00:25", "01:30", "125:00"). */
    fun formatHhMm(minutes: Long): String {
        val m = minutes.coerceAtLeast(0)
        return String.format(Locale.ROOT, "%02d:%02d", m / 60, m % 60)
    }

    /** Duração gravada (ms) em HH:MM, arredondando para baixo, como o cronômetro. */
    fun formatDuration(ms: Long): String = formatHhMm(floorMinutes(ms))

    /**
     * Quanto esperar até o visor mudar de número (virada do minuto). Nulo quando o visor não
     * muda mais (pausado, concluído ou regressiva no zero).
     */
    fun msUntilDisplayChange(run: Run, now: Clock): Long? {
        if (run.status != Status.RODANDO) return null
        val remaining = remainingMs(run, now)
        return if (remaining != null) {
            if (remaining <= 0) null else {
                val r = remaining % MINUTE_MS
                if (r == 0L) MINUTE_MS else r
            }
        } else {
            MINUTE_MS - (elapsedMs(run, now) % MINUTE_MS)
        }
    }

    /** Instante (em elapsedRealtime) em que a regressiva chega a zero, para o alarme. */
    fun endAtElapsed(run: Run, now: Clock): Long? {
        if (run.status != Status.RODANDO) return null
        val remaining = remainingMs(run, now) ?: return null
        return now.elapsed + remaining
    }

    /** Pausar: soma o trecho atual ao acumulado e zera o início do trecho. */
    fun pause(run: Run, now: Clock): Run {
        if (run.status != Status.RODANDO) return run
        return run.copy(
            status = Status.PAUSADA,
            accumulatedMs = elapsedMs(run, now),
            runStartElapsed = null,
            runStartWall = null,
            bootCount = now.bootCount
        )
    }

    /** Retomar: grava o início de um novo trecho. */
    fun resume(run: Run, now: Clock): Run {
        if (run.status != Status.PAUSADA) return run
        return run.copy(
            status = Status.RODANDO,
            runStartElapsed = now.elapsed,
            runStartWall = now.wall,
            bootCount = now.bootCount
        )
    }

    /** O trecho atual começou antes de um reinício do celular. */
    fun needsReboot(run: Run, now: Clock): Boolean {
        if (run.status != Status.RODANDO) return false
        val start = run.runStartElapsed ?: return false
        return run.bootCount != now.bootCount || now.elapsed < start
    }

    /**
     * Depois de um reinício: soma ao acumulado o trecho medido pelo relógio de parede, começa um
     * trecho novo com os relógios do boot atual e marca a sessão como interrompida. Sem reinício,
     * devolve a sessão como está.
     */
    fun recoverAfterReboot(run: Run, now: Clock): Run {
        if (!needsReboot(run, now)) return run
        return run.copy(
            accumulatedMs = elapsedMs(run, now),
            runStartElapsed = now.elapsed,
            runStartWall = now.wall,
            bootCount = now.bootCount,
            interrupted = true
        )
    }

    /**
     * Resultado de finalizar agora: a duração gravada e o horário de fim.
     * Na regressiva a duração nunca passa do planejado (se o fim foi registrado com atraso, o
     * horário de fim é o instante em que o tempo zerou).
     */
    fun finish(run: Run, now: Clock): Finish {
        val elapsed = elapsedMs(run, now)
        val planned = run.plannedMs
        val duration = if (run.mode == Mode.REGRESSIVA && planned != null) minOf(elapsed, planned) else elapsed
        val endedAt = now.wall - (elapsed - duration)
        return Finish(durationMs = duration, endedAtWall = endedAt)
    }

    data class Finish(val durationMs: Long, val endedAtWall: Long)
}
