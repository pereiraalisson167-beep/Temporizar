package br.com.temporizar.app.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Planilha (CSV) e resumo do dia em texto: funções puras, testadas em ReportsTest. */

private val CSV_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", PT_BR)
private val SUMMARY_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d 'de' MMM 'de' yyyy", PT_BR)

/** Colunas da planilha. */
val CSV_HEADER = listOf("Data", "Início", "Fim", "Atividade", "Projeto", "Duração", "Horas", "Anotação", "Interrompida")

/**
 * Planilha das sessões no padrão brasileiro: separador ";" e vírgula decimal (abre direto no
 * Excel e no Google Planilhas em português). Uma linha por sessão, da mais antiga para a mais recente.
 * Quem grava o arquivo acrescenta a marca UTF-8 no começo, para os acentos aparecerem certos.
 */
fun sessionsCsv(items: List<HistoryItem>, projectNames: Map<Long, String>, zone: ZoneId): String {
    val out = StringBuilder()
    out.append(CSV_HEADER.joinToString(";")).append("\r\n")
    items.sortedWith(compareBy({ it.startedAtWall }, { it.id })).forEach { item ->
        val row = listOf(
            Instant.ofEpochMilli(item.startedAtWall).atZone(zone).format(CSV_DATE),
            clockText(item.startedAtWall, zone),
            clockText(item.endedAtWall, zone),
            item.taskName,
            projectNameOf(item, projectNames),
            TimeEngine.formatDuration(item.durationMs),
            decimalHours(item.durationMs),
            item.note,
            if (item.interrupted) "sim" else "não"
        )
        out.append(row.joinToString(";") { csvField(it) }).append("\r\n")
    }
    return out.toString()
}

/** Campo do CSV: entre aspas quando tem ";", aspas ou quebra de linha (aspas internas dobradas). */
fun csvField(value: String): String =
    if (value.any { it == ';' || it == '"' || it == '\n' || it == '\r' }) {
        "\"" + value.replace("\"", "\"\"") + "\""
    } else {
        value
    }

/** Horas com duas casas e vírgula, arredondando: 25 min → "0,42"; 1 h 30 → "1,50". */
fun decimalHours(ms: Long): String {
    val hundredths = (ms.coerceAtLeast(0) * 100 + 1_800_000) / 3_600_000
    return "${hundredths / 100},${(hundredths % 100).toString().padStart(2, '0')}"
}

fun projectNameOf(item: HistoryItem, projectNames: Map<Long, String>): String =
    item.projectId?.let { projectNames[it] } ?: ""

data class Total(val name: String, val count: Int, val totalMs: Long)

/** Soma por projeto ("Sem projeto" por último), do maior total para o menor. */
fun totalsByProject(items: List<HistoryItem>, projectNames: Map<Long, String>): List<Total> {
    val named = items.filter { it.projectId != null && projectNames.containsKey(it.projectId) }
        .groupBy { it.projectId!! }
        .map { (id, list) -> Total(projectNames.getValue(id), list.size, list.sumOf { it.durationMs }) }
        .sortedByDescending { it.totalMs }
    val without = items.filter { it.projectId == null || !projectNames.containsKey(it.projectId) }
    return if (without.isEmpty()) named else named + Total("Sem projeto", without.size, without.sumOf { it.durationMs })
}

/**
 * Resumo de um dia em texto, para colar em mensagem ou relatório. Segue o filtro aplicado no
 * histórico (descrito em [filter], se houver).
 */
fun daySummaryText(
    day: LocalDate,
    items: List<HistoryItem>,
    projectNames: Map<Long, String>,
    zone: ZoneId,
    filter: String? = null
): String {
    val sorted = items.sortedWith(compareBy({ it.startedAtWall }, { it.id }))
    val total = sorted.sumOf { it.durationMs }
    val out = StringBuilder()
    out.append("Resumo de ").append(day.format(SUMMARY_DAY).replaceFirstChar { it.titlecase(PT_BR) }).append('\n')
    if (!filter.isNullOrBlank()) out.append("Filtro: ").append(filter).append('\n')
    out.append("Total: ").append(TimeEngine.formatDuration(total)).append(" em ").append(sessionsLabel(sorted.size)).append('\n')

    out.append('\n')
    sorted.forEach { item ->
        out.append(clockText(item.startedAtWall, zone)).append('–').append(clockText(item.endedAtWall, zone))
            .append(" · ").append(item.taskName)
        val project = projectNameOf(item, projectNames)
        if (project.isNotEmpty()) out.append(" · ").append(project)
        out.append(" · ").append(TimeEngine.formatDuration(item.durationMs)).append('\n')
        item.note.trim().lines().filter { it.isNotBlank() }.forEach { line ->
            out.append("   ").append(line.trim()).append('\n')
        }
    }

    val byTask = totalsByTask(sorted)
    if (byTask.isNotEmpty()) out.append('\n').append("Por atividade:").append('\n')
    byTask
        .sortedByDescending { it.totalMs }
        .forEach { t ->
            out.append("• ").append(t.taskName).append(": ").append(TimeEngine.formatDuration(t.totalMs))
                .append(" (").append(sessionsLabel(t.count)).append(")\n")
        }

    if (sorted.any { it.projectId != null && projectNames.containsKey(it.projectId) }) {
        out.append('\n').append("Por projeto:").append('\n')
        totalsByProject(sorted, projectNames).forEach { t ->
            out.append("• ").append(t.name).append(": ").append(TimeEngine.formatDuration(t.totalMs))
                .append(" (").append(sessionsLabel(t.count)).append(")\n")
        }
    }
    return out.toString().trimEnd() + "\n"
}
