package br.com.temporizar.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class ReportsTest {

    private val zone = ZoneId.of("America/Sao_Paulo")
    private val min = 60_000L

    private fun wall(d: Int, h: Int, m: Int) =
        LocalDateTime.of(2026, 11, d, h, m).atZone(zone).toInstant().toEpochMilli()

    private fun item(id: Long, name: String, d: Int, h: Int, m: Int, minutes: Long, note: String = "", project: Long? = null, interrupted: Boolean = false) =
        HistoryItem(
            id = id,
            taskName = name,
            taskKey = taskKeyOf(name),
            startedAtWall = wall(d, h, m),
            endedAtWall = wall(d, h, m) + minutes * min,
            durationMs = minutes * min,
            note = note,
            projectId = project,
            interrupted = interrupted
        )

    private val projects = mapOf(1L to "Cliente A", 2L to "Estudos")

    @Test
    fun horasDecimais() {
        assertEquals("0,42", decimalHours(25 * min))
        assertEquals("1,50", decimalHours(90 * min))
        assertEquals("0,00", decimalHours(0))
        assertEquals("10,00", decimalHours(600 * min))
        assertEquals("0,02", decimalHours(1 * min))
    }

    @Test
    fun campoComSeparadorAspasOuQuebra() {
        assertEquals("simples", csvField("simples"))
        assertEquals("\"a;b\"", csvField("a;b"))
        assertEquals("\"disse \"\"oi\"\"\"", csvField("disse \"oi\""))
        assertEquals("\"linha 1\nlinha 2\"", csvField("linha 1\nlinha 2"))
    }

    @Test
    fun planilhaDasSessoes() {
        val csv = sessionsCsv(
            listOf(
                item(2, "Leitura", 28, 14, 5, 25, note = "Cap. 3; resumo\n• trecho", interrupted = true),
                item(1, "Estudar", 28, 9, 0, 90, project = 1)
            ),
            projects,
            zone
        )
        val lines = csv.split("\r\n")
        assertEquals("Data;Início;Fim;Atividade;Projeto;Duração;Horas;Anotação;Interrompida", lines[0])
        // Da mais antiga para a mais recente.
        assertEquals("28/11/2026;09:00;10:30;Estudar;Cliente A;01:30;1,50;;não", lines[1])
        assertEquals("28/11/2026;14:05;14:30;Leitura;;00:25;0,42;\"Cap. 3; resumo\n• trecho\";sim", lines[2])
        assertTrue(csv.endsWith("sim\r\n"))
    }

    @Test
    fun somaPorProjeto() {
        val totals = totalsByProject(
            listOf(
                item(1, "Estudar", 28, 9, 0, 30, project = 2),
                item(2, "Relatório", 28, 10, 0, 60, project = 1),
                item(3, "Leitura", 28, 11, 0, 20),
                item(4, "Estudar", 28, 12, 0, 15, project = 2)
            ),
            projects
        )
        assertEquals(listOf("Cliente A", "Estudos", "Sem projeto"), totals.map { it.name })
        assertEquals(45 * min, totals[1].totalMs)
        assertEquals(2, totals[1].count)
    }

    @Test
    fun resumoDoDia() {
        val text = daySummaryText(
            LocalDate.of(2026, 11, 28),
            listOf(
                item(2, "Leitura", 28, 14, 5, 25, note = "Cap. 3\n\n• trecho"),
                item(1, "Estudar", 28, 9, 0, 90, project = 1),
                item(3, "Estudar", 28, 16, 0, 10, project = 1)
            ),
            projects,
            zone
        )
        val expected = """
            Resumo de Sáb., 28 de nov. de 2026
            Total: 02:05 em 3 sessões

            09:00–10:30 · Estudar · Cliente A · 01:30
            14:05–14:30 · Leitura · 00:25
               Cap. 3
               • trecho
            16:00–16:10 · Estudar · Cliente A · 00:10

            Por atividade:
            • Estudar: 01:40 (2 sessões)
            • Leitura: 00:25 (1 sessão)

            Por projeto:
            • Cliente A: 01:40 (2 sessões)
            • Sem projeto: 00:25 (1 sessão)
        """.trimIndent() + "\n"
        assertEquals(expected, text)
    }

    @Test
    fun resumoComFiltroESemProjetos() {
        val text = daySummaryText(
            LocalDate.of(2026, 11, 28),
            listOf(item(1, "Leitura", 28, 8, 0, 30)),
            emptyMap(),
            zone,
            filter = "Leitura"
        )
        assertTrue(text.contains("Filtro: Leitura\n"))
        assertTrue(text.contains("Total: 00:30 em 1 sessão\n"))
        assertFalse(text.contains("Por projeto"))
    }
}
