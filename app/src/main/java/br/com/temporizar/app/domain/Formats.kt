package br.com.temporizar.app.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Textos e cálculos usados nas telas; funções puras, testadas em FormatsTest. */

val PT_BR: Locale = Locale.forLanguageTag("pt-BR")

/** Chave para agrupar e somar: minúsculas e sem espaços sobrando ("  Estudar  Inglês " → "estudar inglês"). */
fun taskKeyOf(name: String): String = cleanName(name).lowercase(PT_BR)

/** Nome como é gravado: sem espaços nas pontas nem repetidos. */
fun cleanName(name: String): String = name.trim().replace(Regex("\\s+"), " ")

private val START_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", PT_BR)
private val START_LABEL_REGEX = Regex("""(\d\d/\d\d)/\d{4} (\d\d:\d\d)""")

/**
 * Cabeçalho de uma sessão nova: a data e a hora em que ela começou ("05/12/2026 22:30").
 * Desde a 1.2.0 o app não pede mais o nome da atividade; o cabeçalho fica gravado no lugar dele.
 */
fun startLabel(wall: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(wall).atZone(zone).format(START_LABEL)

/** O nome é um cabeçalho de data e hora de início (e não um nome digitado). */
fun isStartLabel(name: String): Boolean = START_LABEL_REGEX.matches(name.trim())

/** Versão curta para a pílula: "05/12/2026 22:30" → "05/12 22:30"; outros nomes ficam iguais. */
fun shortLabel(name: String): String =
    START_LABEL_REGEX.matchEntire(name.trim())?.let { "${it.groupValues[1]} ${it.groupValues[2]}" } ?: name

/** "1 sessão", "2 sessões". */
fun plural(count: Int, singular: String, plural: String): String =
    "$count ${if (count == 1) singular else plural}"

fun sessionsLabel(count: Int): String = plural(count, "sessão", "sessões")

/**
 * Lê o tempo digitado no campo HH:MM e devolve os minutos (nulo se não der para entender).
 * Aceita "00:25", "1:30", "130" (1 h 30 min), "45" (45 min) e "0:90" (1 h 30 min).
 */
fun parseHhMm(input: String): Long? {
    val text = input.trim()
    if (text.isEmpty()) return null
    if (text.contains(':')) {
        val parts = text.split(':')
        if (parts.size != 2) return null
        val h = parts[0].trim().ifEmpty { "0" }
        val m = parts[1].trim().ifEmpty { "0" }
        if (!h.all { it.isDigit() } || !m.all { it.isDigit() }) return null
        if (h.length > 3 || m.length > 2) return null
        return h.toLong() * 60 + m.toLong()
    }
    if (!text.all { it.isDigit() } || text.length > 5) return null
    return if (text.length <= 2) {
        text.toLong()
    } else {
        text.dropLast(2).toLong() * 60 + text.takeLast(2).toLong()
    }
}

/** Minutos para o texto do campo ("00:25"). */
fun minutesToField(minutes: Long): String = TimeEngine.formatHhMm(minutes)

/** "25 min", "1 h", "1 h 30 min". */
fun describeMinutes(minutes: Long): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0L -> "$m min"
        m == 0L -> "$h h"
        else -> "$h h $m min"
    }
}

/** Mínimo e máximo aceitos na regressiva. */
const val MIN_PLANNED_MINUTES = 1L
const val MAX_PLANNED_MINUTES = 24L * 60

private val HOUR_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", PT_BR)
private val DAY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d 'de' MMM", PT_BR)
private val DAY_YEAR_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d 'de' MMM 'de' yyyy", PT_BR)

/** Hora do dia ("14:05"). */
fun clockText(wall: Long, zone: ZoneId): String = Instant.ofEpochMilli(wall).atZone(zone).format(HOUR_FMT)

/** Dia em que a sessão conta: o dia em que começou, no fuso do celular. */
fun dayOf(wall: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(wall).atZone(zone).toLocalDate()

/** Título do dia no histórico: "Hoje", "Ontem", "sáb., 28 de nov." (com o ano, se for outro). */
fun dayTitle(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Hoje"
    today.minusDays(1) -> "Ontem"
    else -> {
        val fmt = if (day.year == today.year) DAY_FMT else DAY_YEAR_FMT
        day.format(fmt).replaceFirstChar { it.titlecase(PT_BR) }
    }
}

/** Começo da nota para a lista do histórico (uma linha, até [max] caracteres). */
fun notePreview(note: String, max: Int = 80): String {
    val line = note.trim().replace(Regex("\\s+"), " ")
    if (line.isEmpty()) return ""
    return if (line.length <= max) line else line.take(max).trimEnd() + "…"
}

/** Uma sessão concluída, do jeito que o histórico precisa. */
data class HistoryItem(
    val id: Long,
    val taskName: String,
    val taskKey: String,
    val startedAtWall: Long,
    val endedAtWall: Long,
    val durationMs: Long,
    val note: String,
    val projectId: Long? = null,
    val interrupted: Boolean = false
)

data class HistoryDay(val day: LocalDate, val totalMs: Long, val items: List<HistoryItem>)

/** Agrupa por dia de início, do mais recente ao mais antigo; dentro do dia, do mais recente. */
fun groupByDay(items: List<HistoryItem>, zone: ZoneId): List<HistoryDay> =
    items.sortedByDescending { it.startedAtWall }
        .groupBy { dayOf(it.startedAtWall, zone) }
        .map { (day, list) -> HistoryDay(day, list.sumOf { it.durationMs }, list) }
        .sortedByDescending { it.day }

data class TaskTotal(val taskKey: String, val taskName: String, val count: Int, val totalMs: Long, val lastStartedAt: Long)

/**
 * Soma por atividade (pelo taskKey); o nome mostrado é o da sessão mais recente. Sessões sem nome
 * próprio (cabeçalho com a data e a hora de início, desde a 1.2.0) não entram: cada uma seria uma
 * "atividade" de uma sessão só.
 */
fun totalsByTask(items: List<HistoryItem>): List<TaskTotal> =
    items.filterNot { isStartLabel(it.taskName) }
        .groupBy { it.taskKey }
        .map { (key, list) ->
            val latest = list.maxBy { it.startedAtWall }
            TaskTotal(key, latest.taskName, list.size, list.sumOf { it.durationMs }, latest.startedAtWall)
        }
        .sortedByDescending { it.lastStartedAt }

/** Nomes das atividades mais recentes, sem repetir (pelo taskKey). */
fun recentNames(items: List<Pair<String, Long>>, limit: Int): List<String> =
    items.sortedByDescending { it.second }
        .distinctBy { taskKeyOf(it.first) }
        .map { it.first }
        .take(limit)

/** Sugestões do campo de nome: nomes recentes que contêm o que foi digitado (sem o próprio texto). */
fun suggestions(recent: List<String>, typed: String, limit: Int = 5): List<String> {
    val key = taskKeyOf(typed)
    if (key.isEmpty()) return emptyList()
    return recent.filter { val k = taskKeyOf(it); k.contains(key) && k != key }.take(limit)
}

/** Tamanho máximo de um trecho anexado à nota (colado, selecionado ou compartilhado). */
const val MAX_SNIPPET = 20_000

/**
 * Anexa um trecho à nota como "• trecho" em linha nova (a primeira linha, se a nota estiver vazia).
 * Trecho vazio não muda nada.
 */
fun appendSnippet(note: String, snippet: String): String {
    val clean = snippet.trim().take(MAX_SNIPPET)
    if (clean.isEmpty()) return note
    return if (note.isBlank()) "• $clean" else note.trimEnd() + "\n• " + clean
}

/** Começo do trecho, numa linha só, para o botão de colar (corta no fim de uma palavra). */
fun pastePreview(snippet: String, max: Int = 24): String {
    val line = snippet.trim().replace(Regex("\\s+"), " ")
    if (line.length <= max) return line
    var cut = line.take(max)
    val space = cut.lastIndexOf(' ')
    if (space >= max / 2) cut = cut.substring(0, space)
    return cut.trimEnd() + "…"
}

/** Texto do botão: "+ Colar: 'começo do trecho…'". */
fun pasteLabel(snippet: String): String = "+ Colar: '${pastePreview(snippet)}'"
