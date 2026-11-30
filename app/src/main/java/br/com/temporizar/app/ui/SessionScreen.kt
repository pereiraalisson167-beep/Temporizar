package br.com.temporizar.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.temporizar.app.data.Session
import br.com.temporizar.app.domain.TimeEngine
import br.com.temporizar.app.domain.clockText
import br.com.temporizar.app.domain.dayOf
import br.com.temporizar.app.domain.dayTitle
import br.com.temporizar.app.domain.parseHhMm
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import br.com.temporizar.app.TemporizarApp
import br.com.temporizar.app.domain.appendSnippet
import br.com.temporizar.app.domain.pasteLabel

/**
 * Uma sessão concluída. Com [afterFinish], é a tela "O que foi feito nesse período?" que abre no
 * fim do tempo; sem ele, é a sessão aberta pelo histórico (corrigir duração, editar, excluir).
 * A nota é gravada enquanto se digita; sair da tela não perde nada.
 */
@Composable
fun SessionScreen(id: Long, afterFinish: Boolean, onClose: () -> Unit, onDeleted: (Session) -> Unit) {
    val controller = LocalController.current
    val scope = rememberCoroutineScope()
    val loaded by controller.observe(id).collectAsStateWithLifecycle(initialValue = null)
    val session = loaded

    fun close() {
        if (afterFinish) controller.noteDone(id)
        onClose()
    }
    BackHandler { close() }

    Scaffold(
        topBar = {
            AppTopBar(
                if (afterFinish) "Fim da sessão" else "Sessão",
                onBack = { close() },
                actions = {
                    if (!afterFinish && session != null) {
                        IconButton(onClick = {
                            scope.launch {
                                controller.delete(session)
                                onDeleted(session)
                            }
                        }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Excluir sessão")
                        }
                    }
                }
            )
        }
    ) { padding ->
        if (session == null) {
            Box(Modifier.fillMaxSize().padding(padding))
            return@Scaffold
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (afterFinish) {
                Text("O que foi feito nesse período?", style = MaterialTheme.typography.headlineSmall)
            }
            val store = appServices().projects
            val projects by store.observeByRecentUse().collectAsStateWithLifecycle(initialValue = emptyList())
            SessionSummary(session, projects.firstOrNull { it.id == session.projectId }?.name)
            if (!afterFinish) {
                ProjectPicker(
                    projects = projects,
                    selected = session.projectId,
                    onSelect = { id -> scope.launch { store.setSessionProject(session.id, id) } },
                    onCreate = { newName ->
                        scope.launch {
                            store.create(newName)?.let { store.setSessionProject(session.id, it.id) }
                        }
                    }
                )
            }
            if (!afterFinish || session.interrupted) {
                DurationField(session)
            }
            NoteField(
                sessionId = session.id,
                initial = session.note,
                label = if (afterFinish) "Anotação" else "O que foi feito",
                minLines = 6,
                allowPaste = afterFinish
            )
            Text(
                "A anotação é salva enquanto você digita.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (afterFinish) {
                Button(
                    onClick = { close() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Concluir")
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SessionSummary(session: Session, projectName: String?) {
    val zone = ZoneId.systemDefault()
    val start = session.startedAtWall
    val end = session.endedAtWall ?: start
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(session.taskName, style = MaterialTheme.typography.titleLarge)
            if (projectName != null) {
                Text(projectName, style = MaterialTheme.typography.titleSmall)
            }
            Text(
                "${dayTitle(dayOf(start, zone), LocalDate.now(zone))} · ${clockText(start, zone)}–${clockText(end, zone)}",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                TimeEngine.formatDuration(session.durationMs ?: session.accumulatedMs),
                style = MaterialTheme.typography.displaySmall
            )
            if (session.interrupted) {
                Text(
                    "O celular reiniciou durante esta sessão. Confira a duração abaixo.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

/** Corrigir a duração (ex.: esqueceu o cronômetro ligado). Grava meio segundo depois de digitar. */
@Composable
private fun DurationField(session: Session) {
    val controller = LocalController.current
    val current = session.durationMs ?: session.accumulatedMs
    var text by rememberSaveable(session.id) { mutableStateOf(TimeEngine.formatDuration(current)) }
    val minutes = parseHhMm(text)
    val currentMinutes by rememberUpdatedState(TimeEngine.floorMinutes(current))
    LaunchedEffect(session.id, text) {
        val m = parseHhMm(text) ?: return@LaunchedEffect
        if (m == currentMinutes) return@LaunchedEffect
        delay(500)
        controller.saveDuration(session.id, m * TimeEngine.MINUTE_MS)
    }
    OutlinedTextField(
        value = text,
        onValueChange = { v -> text = v.filter { it.isDigit() || it == ':' }.take(6) },
        label = { Text("Duração (HH:MM)") },
        singleLine = true,
        isError = minutes == null,
        supportingText = {
            Text(if (minutes == null) "Use HH:MM, por exemplo 01:30" else "Corrija se o cronômetro ficou ligado sem querer")
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * Campo da anotação. Grava no banco meio segundo depois da última tecla e, ao sair da tela, grava
 * o que faltou (no escopo do app, que continua vivo depois que a tela fecha).
 */
@Composable
fun NoteField(sessionId: Long, initial: String, label: String, minLines: Int, allowPaste: Boolean = false) {
    val controller = LocalController.current
    var text by rememberSaveable(sessionId) { mutableStateOf(initial) }
    // Último valor que esta tela gravou (ou leu) do banco.
    var saved by rememberSaveable(sessionId) { mutableStateOf(initial) }
    // A nota mudou fora daqui (card flutuante, ou a tela foi recriada depois de o Android encerrar
    // o app): o banco manda, para nunca gravar um texto antigo por cima.
    LaunchedEffect(sessionId, initial) {
        if (initial != saved) {
            text = initial
            saved = initial
        }
    }
    LaunchedEffect(sessionId, text) {
        if (text == saved) return@LaunchedEffect
        delay(500)
        val value = text
        saved = value
        controller.saveNote(sessionId, value)
    }
    val latest by rememberUpdatedState(text)
    DisposableEffect(sessionId) {
        onDispose {
            if (latest != saved) controller.saveNoteLater(sessionId, latest)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(label) },
            minLines = minLines,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth()
        )
        if (allowPaste) {
            PasteSuggestion { snippet ->
                // Cada trecho colado entra como "• trecho" em linha nova e vai para o banco na hora.
                val value = appendSnippet(text, snippet)
                text = value
                saved = value
                controller.saveNoteLater(sessionId, value)
            }
        }
    }
}

/**
 * "+ Colar: 'começo do trecho…'" quando há texto copiado. A área de transferência só é lida com a
 * janela em foco (exigência do Android) e quando a tela volta a aparecer.
 */
@Composable
private fun PasteSuggestion(onPaste: (String) -> Unit) {
    val context = LocalContext.current
    val reader = remember { (context.applicationContext as TemporizarApp).clipboard }
    val focused = LocalWindowInfo.current.isWindowFocused
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumes++ }
    var offer by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(focused, resumes) {
        if (focused) offer = reader.offer()
    }
    val snippet = offer ?: return
    TextButton(onClick = {
        reader.lastPasted = snippet
        offer = null
        onPaste(snippet)
    }) {
        Text(pasteLabel(snippet), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
