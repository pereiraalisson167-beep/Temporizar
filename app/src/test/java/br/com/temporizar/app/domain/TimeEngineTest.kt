package br.com.temporizar.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeEngineTest {

    private val min = TimeEngine.MINUTE_MS
    private val sec = 1_000L

    /** Relógio de teste: elapsedRealtime, relógio de parede e boot controlados à mão. */
    private class FakeClock(var elapsed: Long = 10_000L, var wall: Long = 1_700_000_000_000L, var boot: Int = 5) {
        fun now() = Clock(elapsed, wall, boot)
        fun advance(ms: Long) { elapsed += ms; wall += ms }
    }

    private fun start(clock: FakeClock, mode: Mode, plannedMs: Long?) = Run(
        mode = mode,
        plannedMs = plannedMs,
        status = Status.RODANDO,
        accumulatedMs = 0,
        runStartElapsed = clock.elapsed,
        runStartWall = clock.wall,
        bootCount = clock.boot
    )

    @Test
    fun regressivaArredondaParaCima() {
        val c = FakeClock()
        val run = start(c, Mode.REGRESSIVA, 25 * min)
        assertEquals("00:25", TimeEngine.display(run, c.now()))
        c.advance(59 * sec) // faltam 24:01
        assertEquals("00:25", TimeEngine.display(run, c.now()))
        c.advance(1 * sec) // faltam 24:00
        assertEquals("00:24", TimeEngine.display(run, c.now()))
        c.advance(23 * min + 59 * sec) // falta 0:01
        assertEquals("00:01", TimeEngine.display(run, c.now()))
        assertFalse(TimeEngine.isExpired(run, c.now()))
        c.advance(1 * sec) // zero
        assertEquals("00:00", TimeEngine.display(run, c.now()))
        assertTrue(TimeEngine.isExpired(run, c.now()))
        c.advance(5 * min) // depois do fim continua 00:00
        assertEquals("00:00", TimeEngine.display(run, c.now()))
    }

    @Test
    fun regressivaDeUmMinuto() {
        val c = FakeClock()
        val run = start(c, Mode.REGRESSIVA, 1 * min)
        assertEquals("00:01", TimeEngine.display(run, c.now()))
        c.advance(59_999)
        assertEquals("00:01", TimeEngine.display(run, c.now()))
        c.advance(1)
        assertEquals("00:00", TimeEngine.display(run, c.now()))
    }

    @Test
    fun cronometroArredondaParaBaixo() {
        val c = FakeClock()
        val run = start(c, Mode.CRONOMETRO, null)
        assertEquals("00:00", TimeEngine.display(run, c.now()))
        c.advance(59 * sec)
        assertEquals("00:00", TimeEngine.display(run, c.now()))
        c.advance(1 * sec)
        assertEquals("00:01", TimeEngine.display(run, c.now()))
        c.advance(89 * min)
        assertEquals("01:30", TimeEngine.display(run, c.now()))
        assertNull(TimeEngine.remainingMs(run, c.now()))
        assertFalse(TimeEngine.isExpired(run, c.now()))
    }

    @Test
    fun pausaNaoContaTempo() {
        val c = FakeClock()
        var run = start(c, Mode.CRONOMETRO, null)
        c.advance(40 * sec)
        run = TimeEngine.pause(run, c.now())
        assertEquals(Status.PAUSADA, run.status)
        assertEquals(40 * sec, run.accumulatedMs)
        assertNull(run.runStartElapsed)
        assertNull(run.runStartWall)
        c.advance(60 * sec) // pausado: não conta
        assertEquals(40 * sec, TimeEngine.elapsedMs(run, c.now()))
        run = TimeEngine.resume(run, c.now())
        assertEquals(Status.RODANDO, run.status)
        assertEquals(c.elapsed, run.runStartElapsed)
        c.advance(25 * sec)
        assertEquals(65 * sec, TimeEngine.elapsedMs(run, c.now()))
        assertEquals("00:01", TimeEngine.display(run, c.now()))
    }

    @Test
    fun pausarDuasVezesNaoMudaNada() {
        val c = FakeClock()
        var run = start(c, Mode.CRONOMETRO, null)
        c.advance(10 * sec)
        run = TimeEngine.pause(run, c.now())
        c.advance(10 * sec)
        assertEquals(run, TimeEngine.pause(run, c.now()))
        val resumed = TimeEngine.resume(run, c.now())
        assertEquals(resumed, TimeEngine.resume(resumed, c.now()))
    }

    @Test
    fun regressivaPausadaGuardaOQueFalta() {
        val c = FakeClock()
        var run = start(c, Mode.REGRESSIVA, 25 * min)
        c.advance(10 * min)
        run = TimeEngine.pause(run, c.now())
        c.advance(60 * min)
        assertEquals("00:15", TimeEngine.display(run, c.now()))
        assertNull(TimeEngine.endAtElapsed(run, c.now()))
        assertNull(TimeEngine.msUntilDisplayChange(run, c.now()))
        run = TimeEngine.resume(run, c.now())
        assertEquals(c.elapsed + 15 * min, TimeEngine.endAtElapsed(run, c.now()))
    }

    @Test
    fun alarmeNoInstanteExato() {
        val c = FakeClock(elapsed = 1_000_000)
        val run = start(c, Mode.REGRESSIVA, 25 * min)
        assertEquals(1_000_000 + 25 * min, TimeEngine.endAtElapsed(run, c.now()))
        c.advance(7 * min + 123)
        assertEquals(1_000_000 + 25 * min, TimeEngine.endAtElapsed(run, c.now()))
    }

    @Test
    fun visorMudaSoNaViradaDoMinuto() {
        val c = FakeClock()
        val reg = start(c, Mode.REGRESSIVA, 25 * min)
        assertEquals(min, TimeEngine.msUntilDisplayChange(reg, c.now()))
        c.advance(20 * sec)
        assertEquals(40 * sec, TimeEngine.msUntilDisplayChange(reg, c.now()))
        val crono = start(c, Mode.CRONOMETRO, null)
        assertEquals(min, TimeEngine.msUntilDisplayChange(crono, c.now()))
        c.advance(45 * sec)
        assertEquals(15 * sec, TimeEngine.msUntilDisplayChange(crono, c.now()))
        // Conferência: depois de esperar o tempo indicado, o visor mudou.
        val before = TimeEngine.display(crono, c.now())
        c.advance(TimeEngine.msUntilDisplayChange(crono, c.now())!!)
        assertTrue(before != TimeEngine.display(crono, c.now()))
    }

    @Test
    fun visorParadoNoZero() {
        val c = FakeClock()
        val reg = start(c, Mode.REGRESSIVA, 1 * min)
        c.advance(2 * min)
        assertNull(TimeEngine.msUntilDisplayChange(reg, c.now()))
    }

    @Test
    fun finalizarRegressivaNoFimGravaOPlanejado() {
        val c = FakeClock()
        val run = start(c, Mode.REGRESSIVA, 25 * min)
        val startWall = c.wall
        c.advance(25 * min + 3 * sec) // fim registrado com 3 s de atraso
        val f = TimeEngine.finish(run, c.now())
        assertEquals(25 * min, f.durationMs)
        assertEquals(startWall + 25 * min, f.endedAtWall)
    }

    @Test
    fun finalizarRegressivaAntesDoFim() {
        val c = FakeClock()
        val run = start(c, Mode.REGRESSIVA, 25 * min)
        c.advance(12 * min + 30 * sec)
        val f = TimeEngine.finish(run, c.now())
        assertEquals(12 * min + 30 * sec, f.durationMs)
        assertEquals(c.wall, f.endedAtWall)
    }

    @Test
    fun finalizarCronometroPausado() {
        val c = FakeClock()
        var run = start(c, Mode.CRONOMETRO, null)
        c.advance(3 * min)
        run = TimeEngine.pause(run, c.now())
        c.advance(10 * min)
        val f = TimeEngine.finish(run, c.now())
        assertEquals(3 * min, f.durationMs)
    }

    @Test
    fun reinicioRecalculaPeloRelogioDeParede() {
        val c = FakeClock(elapsed = 5_000_000, boot = 7)
        val run = start(c, Mode.CRONOMETRO, null)
        c.advance(10 * min)
        // Celular reinicia: elapsedRealtime volta para perto de zero, o boot muda.
        c.wall += 2 * min
        c.elapsed = 30 * sec
        c.boot = 8
        assertTrue(TimeEngine.needsReboot(run, c.now()))
        assertEquals(12 * min, TimeEngine.elapsedMs(run, c.now()))
        val recovered = TimeEngine.recoverAfterReboot(run, c.now())
        assertTrue(recovered.interrupted)
        assertEquals(8, recovered.bootCount)
        assertEquals(12 * min, recovered.accumulatedMs)
        assertEquals(c.elapsed, recovered.runStartElapsed)
        assertFalse(TimeEngine.needsReboot(recovered, c.now()))
        c.advance(1 * min)
        assertEquals(13 * min, TimeEngine.elapsedMs(recovered, c.now()))
    }

    @Test
    fun reinicioSemMudarBootCountMasComElapsedMenor() {
        val c = FakeClock(elapsed = 5_000_000)
        val run = start(c, Mode.CRONOMETRO, null)
        c.wall += 3 * min
        c.elapsed = 1_000
        assertTrue(TimeEngine.needsReboot(run, c.now()))
        assertEquals(3 * min, TimeEngine.elapsedMs(run, c.now()))
    }

    @Test
    fun reinicioComRegressivaVencida() {
        val c = FakeClock(boot = 1)
        val run = start(c, Mode.REGRESSIVA, 25 * min)
        c.wall += 40 * min
        c.elapsed = 20 * sec
        c.boot = 2
        val recovered = TimeEngine.recoverAfterReboot(run, c.now())
        assertTrue(TimeEngine.isExpired(recovered, c.now()))
        assertEquals(25 * min, TimeEngine.finish(recovered, c.now()).durationMs)
    }

    @Test
    fun reinicioComRegressivaEmCurso() {
        val c = FakeClock(boot = 1)
        val run = start(c, Mode.REGRESSIVA, 25 * min)
        c.wall += 10 * min
        c.elapsed = 20 * sec
        c.boot = 2
        val recovered = TimeEngine.recoverAfterReboot(run, c.now())
        assertFalse(TimeEngine.isExpired(recovered, c.now()))
        assertEquals("00:15", TimeEngine.display(recovered, c.now()))
        assertEquals(c.elapsed + 15 * min, TimeEngine.endAtElapsed(recovered, c.now()))
    }

    @Test
    fun pausadaNaoPrecisaDeRecuperacao() {
        val c = FakeClock(boot = 1)
        var run = start(c, Mode.CRONOMETRO, null)
        c.advance(5 * min)
        run = TimeEngine.pause(run, c.now())
        c.boot = 2
        c.elapsed = 0
        assertFalse(TimeEngine.needsReboot(run, c.now()))
        assertEquals(run, TimeEngine.recoverAfterReboot(run, c.now()))
        assertEquals(5 * min, TimeEngine.elapsedMs(run, c.now()))
    }

    @Test
    fun relogioDeParedeAjustadoNaoMudaOTempo() {
        val c = FakeClock()
        val run = start(c, Mode.CRONOMETRO, null)
        c.advance(5 * min)
        c.wall -= 3 * 60 * min // usuário atrasou o relógio em 3 horas
        assertEquals(5 * min, TimeEngine.elapsedMs(run, c.now()))
    }

    @Test
    fun formatoHhMm() {
        assertEquals("00:00", TimeEngine.formatHhMm(0))
        assertEquals("00:05", TimeEngine.formatHhMm(5))
        assertEquals("01:00", TimeEngine.formatHhMm(60))
        assertEquals("10:59", TimeEngine.formatHhMm(659))
        assertEquals("125:00", TimeEngine.formatHhMm(125 * 60))
        assertEquals("00:00", TimeEngine.formatHhMm(-3))
        assertEquals("00:01", TimeEngine.formatDuration(119_999))
    }
}
