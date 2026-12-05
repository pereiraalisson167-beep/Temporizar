package br.com.temporizar.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class FormatsTest {

    private val zone = ZoneId.of("America/Sao_Paulo")

    private fun wall(y: Int, mo: Int, d: Int, h: Int, mi: Int) =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun chaveDaAtividade() {
        assertEquals("estudar inglês", taskKeyOf("  Estudar   Inglês "))
        assertEquals(taskKeyOf("ESTUDAR"), taskKeyOf("estudar"))
        assertEquals("Estudar Inglês", cleanName("  Estudar   Inglês "))
    }

    @Test
    fun cabecalhoComDataEHoraDeInicio() {
        val label = startLabel(wall(2026, 12, 5, 22, 30), zone)
        assertEquals("05/12/2026 22:30", label)
        assertEquals(true, isStartLabel(label))
        assertEquals(false, isStartLabel("Estudar"))
        assertEquals("05/12 22:30", shortLabel(label))
        assertEquals("Estudar", shortLabel("Estudar"))
        // Sessões sem nome próprio não viram "atividades" para o filtro e a soma.
        val dated = HistoryItem(1, label, taskKeyOf(label), wall(2026, 12, 5, 22, 30), wall(2026, 12, 5, 22, 55), 25 * 60_000L, "")
        val named = HistoryItem(2, "Estudar", "estudar", wall(2026, 12, 5, 21, 0), wall(2026, 12, 5, 21, 30), 30 * 60_000L, "")
        assertEquals(listOf("estudar"), totalsByTask(listOf(dated, named)).map { it.taskKey })
    }

    @Test
    fun singularEPlural() {
        assertEquals("1 sessão", sessionsLabel(1))
        assertEquals("2 sessões", sessionsLabel(2))
        assertEquals("0 sessões", sessionsLabel(0))
    }

    @Test
    fun campoHhMm() {
        assertEquals(25L, parseHhMm("00:25"))
        assertEquals(90L, parseHhMm("1:30"))
        assertEquals(90L, parseHhMm("130"))
        assertEquals(45L, parseHhMm("45"))
        assertEquals(1L, parseHhMm("1"))
        assertEquals(90L, parseHhMm("0:90"))
        assertEquals(600L, parseHhMm("1000"))
        assertEquals(0L, parseHhMm("00:00"))
        assertEquals(60L, parseHhMm("1:"))
        assertNull(parseHhMm(""))
        assertNull(parseHhMm("abc"))
        assertNull(parseHhMm("1:2:3"))
        assertNull(parseHhMm("-5"))
    }

    @Test
    fun descricaoDosMinutos() {
        assertEquals("25 min", describeMinutes(25))
        assertEquals("1 h", describeMinutes(60))
        assertEquals("1 h 30 min", describeMinutes(90))
    }

    @Test
    fun tituloDoDia() {
        val today = LocalDate.of(2026, 11, 28)
        assertEquals("Hoje", dayTitle(today, today))
        assertEquals("Ontem", dayTitle(today.minusDays(1), today))
        val older = dayTitle(LocalDate.of(2026, 11, 20), today)
        assertEquals(true, older.contains("20 de nov"))
        assertEquals(true, older.first().isUpperCase())
        assertEquals(true, dayTitle(LocalDate.of(2025, 3, 2), today).contains("2025"))
    }

    @Test
    fun sessaoQuePassaDaMeiaNoiteContaNoDiaEmQueComecou() {
        val start = wall(2026, 11, 27, 23, 40)
        val end = wall(2026, 11, 28, 0, 30)
        val item = HistoryItem(1, "Estudar", "estudar", start, end, 50 * 60_000L, "")
        val days = groupByDay(listOf(item), zone)
        assertEquals(1, days.size)
        assertEquals(LocalDate.of(2026, 11, 27), days[0].day)
    }

    @Test
    fun agrupaPorDiaESomaTotais() {
        val a = HistoryItem(1, "Estudar", "estudar", wall(2026, 11, 28, 9, 0), wall(2026, 11, 28, 9, 25), 25 * 60_000L, "")
        val b = HistoryItem(2, "Ler", "ler", wall(2026, 11, 28, 14, 0), wall(2026, 11, 28, 14, 45), 45 * 60_000L, "nota")
        val c = HistoryItem(3, "estudar ", "estudar", wall(2026, 11, 27, 20, 0), wall(2026, 11, 27, 21, 0), 60 * 60_000L, "")
        val days = groupByDay(listOf(a, c, b), zone)
        assertEquals(listOf(LocalDate.of(2026, 11, 28), LocalDate.of(2026, 11, 27)), days.map { it.day })
        assertEquals(70 * 60_000L, days[0].totalMs)
        assertEquals(listOf(2L, 1L), days[0].items.map { it.id }) // mais recente primeiro
        val totals = totalsByTask(listOf(a, b, c))
        val estudar = totals.first { it.taskKey == "estudar" }
        assertEquals(2, estudar.count)
        assertEquals(85 * 60_000L, estudar.totalMs)
        assertEquals("Estudar", estudar.taskName)
        assertEquals("ler", totals.first().taskKey) // atividade mais recente primeiro
    }

    @Test
    fun nomesRecentesESugestoes() {
        val names = listOf("Estudar" to 3L, "Ler" to 2L, "estudar" to 1L, "Projeto X" to 4L)
        val recent = recentNames(names, 5)
        assertEquals(listOf("Projeto X", "Estudar", "Ler"), recent)
        assertEquals(listOf("Estudar"), suggestions(recent, "est"))
        assertEquals(emptyList<String>(), suggestions(recent, "Estudar"))
        assertEquals(emptyList<String>(), suggestions(recent, "  "))
    }

    @Test
    fun comecoDaNota() {
        assertEquals("", notePreview("   "))
        assertEquals("Linha um linha dois", notePreview("Linha um\nlinha dois"))
        assertEquals("abcde…", notePreview("abcdefghij", max = 5))
    }

    @Test
    fun horaDoDia() {
        assertEquals("14:05", clockText(wall(2026, 11, 28, 14, 5), zone))
    }
}
