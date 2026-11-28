package br.com.temporizar.app.ui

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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.temporizar.app.domain.HistoryItem
import br.com.temporizar.app.domain.TimeEngine
import br.com.temporizar.app.domain.clockText
import br.com.temporizar.app.domain.dayTitle
import br.com.temporizar.app.domain.groupByDay
import br.com.temporizar.app.domain.notePreview
import br.com.temporizar.app.domain.sessionsLabel
import br.com.temporizar.app.domain.totalsByTask
import java.time.LocalDate
import java.time.ZoneId

/** Linha do tempo por dia, com total do dia, filtro por atividade e soma de horas. */
@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val controller = LocalController.current
    val sessions by controller.finished().collectAsStateWithLifecycle(initialValue = null)
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val zone = remember { ZoneId.systemDefault() }

    Scaffold(topBar = { AppTopBar("Histórico", onBack = onBack) }) { padding ->
        val list = sessions
        if (list == null) {
            Box(Modifier.fillMaxSize().padding(padding))
            return@Scaffold
        }
        val items = list.map { it.toHistoryItem() }
        val totals = totalsByTask(items)
        val active = filter?.takeIf { key -> totals.any { it.taskKey == key } }
        val shown = if (active == null) items else items.filter { it.taskKey == active }
        val days = groupByDay(shown, zone)
        val today = LocalDate.now(zone)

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
            item {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(selected = active == null, onClick = { filter = null }, label = { Text("Todas") })
                    totals.forEach { t ->
                        FilterChip(
                            selected = active == t.taskKey,
                            onClick = { filter = if (active == t.taskKey) null else t.taskKey },
                            label = { Text(t.taskName, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
            }
            item {
                val count: Int
                val total: Long
                val title: String
                if (active == null) {
                    count = items.size
                    total = items.sumOf { it.durationMs }
                    title = "Todas as atividades"
                } else {
                    val t = totals.first { it.taskKey == active }
                    count = t.count
                    total = t.totalMs
                    title = t.taskName
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleMedium)
                            Text(sessionsLabel(count), style = MaterialTheme.typography.bodyMedium)
                        }
                        Text("Total ${TimeEngine.formatDuration(total)}", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
            days.forEach { day ->
                item(key = "dia-${day.day}") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 2.dp),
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
                    }
                }
                items(day.items, key = { it.id }) { item ->
                    HistoryRow(item, zone) { onOpen(item.id) }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(item: HistoryItem, zone: ZoneId, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${clockText(item.startedAtWall, zone)}–${clockText(item.endedAtWall, zone)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(item.taskName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
