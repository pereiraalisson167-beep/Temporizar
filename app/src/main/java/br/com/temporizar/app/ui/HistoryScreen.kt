package br.com.temporizar.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.temporizar.app.TAG
import br.com.temporizar.app.domain.HistoryDay
import br.com.temporizar.app.domain.HistoryItem
import br.com.temporizar.app.domain.TimeEngine
import br.com.temporizar.app.domain.clockText
import br.com.temporizar.app.domain.dayTitle
import br.com.temporizar.app.domain.daySummaryText
import br.com.temporizar.app.domain.groupByDay
import br.com.temporizar.app.domain.notePreview
import br.com.temporizar.app.domain.sessionsLabel
import br.com.temporizar.app.domain.totalsByTask
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/** Filtro de projeto: todos, só as sessões sem projeto, ou um projeto (pelo id). */
private const val ALL_PROJECTS = -1L
private const val NO_PROJECT = 0L

/**
 * Linha do tempo por dia, com total do dia, filtros por projeto e por atividade com soma de horas,
 * e o resumo de cada dia para copiar.
 */
@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val controller = LocalController.current
    val services = appServices()
    val snackbar = LocalSnackbar.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessions by controller.finished().collectAsStateWithLifecycle(initialValue = null)
    val projects by services.projects.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var projectFilter by rememberSaveable { mutableStateOf(ALL_PROJECTS) }
    val zone = remember { ZoneId.systemDefault() }

    Scaffold(topBar = { AppTopBar("Histórico", onBack = onBack) }) { padding ->
        val list = sessions
        if (list == null) {
            Box(Modifier.fillMaxSize().padding(padding))
            return@Scaffold
        }
        val names = projects.associate { it.id to it.name }
        val items = list.map { it.toHistoryItem() }

        if (items.isEmpty()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Nenhuma sessão ainda. As sessões concluídas aparecem aqui, com o que foi feito em cada uma.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Scaffold
        }

        // Filtro de projeto (um projeto que deixou de existir volta para "todos").
        val activeProject = projectFilter.takeIf { it == ALL_PROJECTS || it == NO_PROJECT || names.containsKey(it) } ?: ALL_PROJECTS
        val byProject = when (activeProject) {
            ALL_PROJECTS -> items
            NO_PROJECT -> items.filter { it.projectId == null || !names.containsKey(it.projectId) }
            else -> items.filter { it.projectId == activeProject }
        }
        val totals = totalsByTask(byProject)
        val activeTask = filter?.takeIf { key -> totals.any { it.taskKey == key } }
        val shown = if (activeTask == null) byProject else byProject.filter { it.taskKey == activeTask }
        val days = groupByDay(shown, zone)
        val today = LocalDate.now(zone)

        val projectLabel = when (activeProject) {
            ALL_PROJECTS -> null
            NO_PROJECT -> "Sem projeto"
            else -> names[activeProject]
        }
        val taskLabel = activeTask?.let { key -> totals.first { it.taskKey == key }.taskName }
        val filterLabel = listOfNotNull(projectLabel, taskLabel).joinToString(" · ").ifEmpty { null }

        fun copySummary(day: HistoryDay) {
            val text = daySummaryText(day.day, day.items, names, zone, filterLabel)
            val copied = runCatching {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("Resumo do dia", text))
                // O próprio resumo não é oferecido no "+ Colar".
                services.clipboard.lastPasted = text.trim()
            }.onFailure { android.util.Log.w(TAG, "Falha ao copiar o resumo do dia", it) }.isSuccess
            scope.launch { snackbar.showSnackbar(if (copied) "Resumo do dia copiado" else "Não foi possível copiar o resumo") }
        }

        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 4.dp,
                bottom = padding.calculateBottomPadding() + 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            if (projects.isNotEmpty()) {
                item {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = activeProject == ALL_PROJECTS,
                            onClick = { projectFilter = ALL_PROJECTS },
                            label = { Text("Todos os projetos") }
                        )
                        projects.forEach { p ->
                            FilterChip(
                                selected = activeProject == p.id,
                                onClick = { projectFilter = if (activeProject == p.id) ALL_PROJECTS else p.id },
                                label = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                        FilterChip(
                            selected = activeProject == NO_PROJECT,
                            onClick = { projectFilter = if (activeProject == NO_PROJECT) ALL_PROJECTS else NO_PROJECT },
                            label = { Text("Sem projeto") }
                        )
                    }
                }
            }
            // Filtro por atividade: só para sessões antigas com nome (desde a 1.2.0 o cabeçalho é a
            // data e a hora de início, e essas não entram no filtro).
            if (totals.isNotEmpty()) item {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(selected = activeTask == null, onClick = { filter = null }, label = { Text("Todas") })
                    totals.forEach { t ->
                        FilterChip(
                            selected = activeTask == t.taskKey,
                            onClick = { filter = if (activeTask == t.taskKey) null else t.taskKey },
                            label = { Text(t.taskName, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(filterLabel ?: "Todas as atividades", style = MaterialTheme.typography.titleMedium)
                            Text(sessionsLabel(shown.size), style = MaterialTheme.typography.bodyMedium)
                        }
                        Text("Total ${TimeEngine.formatDuration(shown.sumOf { it.durationMs })}", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
            if (shown.isEmpty()) {
                item {
                    Text(
                        "Nenhuma sessão com este filtro.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
            }
            days.forEach { day ->
                item(key = "dia-${day.day}") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            dayTitle(day.day, today),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${sessionsLabel(day.items.size)} · ${TimeEngine.formatDuration(day.totalMs)}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        IconButton(onClick = { copySummary(day) }) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copiar resumo do dia")
                        }
                    }
                }
                items(day.items, key = { it.id }) { item ->
                    HistoryRow(item, item.projectId?.let { names[it] }, zone) { onOpen(item.id) }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(item: HistoryItem, projectName: String?, zone: ZoneId, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${clockText(item.startedAtWall, zone)}–${clockText(item.endedAtWall, zone)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(item.taskName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (projectName != null) {
                    Text(
                        projectName,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val preview = notePreview(item.note)
                if (preview.isEmpty()) {
                    Text(
                        "sem anotação",
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(preview, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(12.dp))
            Text(TimeEngine.formatDuration(item.durationMs), style = MaterialTheme.typography.titleLarge)
        }
    }
}
