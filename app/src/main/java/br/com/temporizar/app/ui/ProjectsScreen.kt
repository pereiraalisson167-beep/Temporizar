package br.com.temporizar.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.temporizar.app.data.Project
import br.com.temporizar.app.domain.TimeEngine
import br.com.temporizar.app.domain.sessionsLabel
import kotlinx.coroutines.launch

/** Projetos (categorias): horas de cada um; tocar para renomear ou excluir. */
@Composable
fun ProjectsScreen(onBack: () -> Unit) {
    val controller = LocalController.current
    val store = appServices().projects
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val projects by store.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val sessions by controller.finished().collectAsStateWithLifecycle(initialValue = emptyList())

    var creating by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var renameError by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold(topBar = { AppTopBar("Projetos", onBack = onBack) }) { padding ->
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
                Text(
                    "Projetos somam as horas de várias atividades: um cliente, uma matéria, um trabalho. " +
                        "Escolha o projeto no Início, antes de iniciar.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item {
                Button(onClick = { creating = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Novo projeto")
                }
            }
            if (projects.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "Nenhum projeto ainda.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            items(projects, key = { it.id }) { project ->
                val mine = sessions.filter { it.projectId == project.id }
                ProjectRow(project, mine.size, mine.sumOf { it.durationMs ?: it.accumulatedMs }) {
                    renameError = null
                    editingId = project.id
                }
            }
        }
    }

    if (creating) {
        ProjectNameDialog(
            title = "Novo projeto",
            initial = "",
            confirmLabel = "Criar",
            onDismiss = { creating = false },
            onConfirm = { name ->
                creating = false
                scope.launch { if (store.create(name) != null) snackbar.showSnackbar("Projeto criado") }
            }
        )
    }

    val editing = projects.firstOrNull { it.id == editingId }
    if (editing != null) {
        ProjectNameDialog(
            title = "Projeto",
            initial = editing.name,
            confirmLabel = "Salvar",
            error = renameError,
            onDismiss = { editingId = null },
            onConfirm = { name ->
                scope.launch {
                    if (store.rename(editing.id, name)) {
                        editingId = null
                        snackbar.showSnackbar("Projeto renomeado")
                    } else {
                        renameError = "Já existe um projeto com esse nome"
                    }
                }
            },
            extraAction = {
                TextButton(onClick = { editingId = null; deletingId = editing.id }) {
                    Text("Excluir projeto", color = MaterialTheme.colorScheme.error)
                }
            }
        )
    }

    val deleting = projects.firstOrNull { it.id == deletingId }
    if (deleting != null) {
        val count = sessions.count { it.projectId == deleting.id }
        AlertDialog(
            onDismissRequest = { deletingId = null },
            title = { Text("Excluir o projeto?") },
            text = {
                Text(
                    "\"${deleting.name}\" sai da lista. " + when (count) {
                        0 -> "Nenhuma sessão é apagada."
                        1 -> "A sessão dele continua no histórico, sem projeto."
                        else -> "As ${sessionsLabel(count)} dele continuam no histórico, sem projeto."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deletingId = null
                    scope.launch {
                        store.delete(deleting.id)
                        snackbar.showSnackbar("Projeto excluído")
                    }
                }) { Text("Excluir", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deletingId = null }) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun ProjectRow(project: Project, count: Int, totalMs: Long, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(project.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sessionsLabel(count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(TimeEngine.formatDuration(totalMs), style = MaterialTheme.typography.titleLarge)
        }
    }
}
