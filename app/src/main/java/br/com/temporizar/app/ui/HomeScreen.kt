package br.com.temporizar.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.temporizar.app.EngineState
import br.com.temporizar.app.StartResult
import br.com.temporizar.app.data.Session
import br.com.temporizar.app.domain.MAX_PLANNED_MINUTES
import br.com.temporizar.app.domain.MIN_PLANNED_MINUTES
import br.com.temporizar.app.domain.Mode
import br.com.temporizar.app.domain.Status
import br.com.temporizar.app.domain.TimeEngine
import br.com.temporizar.app.domain.cleanName
import br.com.temporizar.app.domain.describeMinutes
import br.com.temporizar.app.domain.minutesToField
import br.com.temporizar.app.domain.parseHhMm
import br.com.temporizar.app.domain.recentNames
import br.com.temporizar.app.domain.suggestions
import br.com.temporizar.app.ui.theme.Brand
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay

private val QUICK_MINUTES = listOf(15L, 25L, 45L, 60L)

/** Início: formulário para começar, ou a sessão em andamento no lugar dele. */
@Composable
fun HomeScreen(
    onHistory: () -> Unit,
    onPermissions: () -> Unit,
    onProjects: () -> Unit,
    onData: () -> Unit,
    onStarted: (Long) -> Unit
) {
    val controller = LocalController.current
    val state by controller.state.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            AppTopBar("Temporizar", actions = {
                IconButton(onClick = onHistory) { Icon(Icons.Outlined.History, contentDescription = "Histórico") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Mais opções") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Projetos") },
                            leadingIcon = { Icon(Icons.Outlined.Folder, contentDescription = null) },
                            onClick = { menu = false; onProjects() }
                        )
                        DropdownMenuItem(
                            text = { Text("Backup e planilha") },
                            leadingIcon = { Icon(Icons.Outlined.Backup, contentDescription = null) },
                            onClick = { menu = false; onData() }
                        )
                        DropdownMenuItem(
                            text = { Text("Permissões") },
                            leadingIcon = { Icon(Icons.Outlined.Tune, contentDescription = null) },
                            onClick = { menu = false; onPermissions() }
                        )
                    }
                }
            })
        }
    ) { padding ->
        when (val s = state) {
            EngineState.Carregando -> Box(Modifier.fillMaxSize().padding(padding))
            is EngineState.Rodando -> ActiveSession(s.session, padding)
            is EngineState.Pausado -> ActiveSession(s.session, padding)
            else -> StartForm(padding, onStarted)
        }
    }
}

@Composable
private fun StartForm(padding: PaddingValues, onStarted: (Long) -> Unit) {
    val controller = LocalController.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val recentRows by controller.recentNames().collectAsStateWithLifecycle(initialValue = emptyList())
    val recent = remember(recentRows) { recentNames(recentRows.map { it.name to it.lastAt }, 30) }
    val projectStore = appServices().projects
    val projects by projectStore.observeByRecentUse().collectAsStateWithLifecycle(initialValue = emptyList())

    var name by rememberSaveable { mutableStateOf("") }
    var projectId by rememberSaveable { mutableStateOf<Long?>(null) }
    // Depois que a pessoa escolhe o projeto à mão, o app não troca mais sozinho.
    var projectChosen by rememberSaveable { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf(Mode.REGRESSIVA) }
    var timeText by rememberSaveable { mutableStateOf(minutesToField(25)) }
    var nameError by rememberSaveable { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }

    val minutes = parseHhMm(timeText)
    val timeOk = minutes != null && minutes in MIN_PLANNED_MINUTES..MAX_PLANNED_MINUTES

    fun start() {
        if (starting) return
        if (cleanName(name).isEmpty()) {
            nameError = true
            return
        }
        if (mode == Mode.REGRESSIVA && !timeOk) return
        starting = true
        focus.clearFocus()
        scope.launch {
            val planned = if (mode == Mode.REGRESSIVA) (minutes ?: 0) * TimeEngine.MINUTE_MS else null
            val project = projectId?.takeIf { id -> projects.any { it.id == id } }
            when (val r = controller.start(name, mode, planned, project)) {
                is StartResult.Started -> onStarted(r.id)
                is StartResult.Refused -> snackbar.showSnackbar(r.message)
            }
            starting = false
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(80); nameError = false },
            label = { Text("Nome da atividade") },
            singleLine = true,
            isError = nameError,
            supportingText = if (nameError) {
                { Text("Digite o nome da atividade") }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth()
        )
        val matches = suggestions(recent, name, 3)
        if (matches.isNotEmpty()) {
            Column {
                matches.forEach { suggestion ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { name = suggestion; nameError = false; focus.clearFocus() }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.History, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(suggestion, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        if (recent.isNotEmpty()) {
            Text("Recentes", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                recent.take(5).forEach { recentName ->
                    SuggestionChip(
                        onClick = { name = recentName; nameError = false; focus.clearFocus() },
                        label = { Text(recentName, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }
        }

        // Atividade já usada: sugere o projeto da última vez.
        LaunchedEffect(name) {
            if (projectChosen) return@LaunchedEffect
            delay(300)
            projectId = projectStore.lastProjectOf(name)
        }
        ProjectPicker(
            projects = projects,
            selected = projectId,
            onSelect = { projectId = it; projectChosen = true },
            onCreate = { newName ->
                scope.launch {
                    val created = projectStore.create(newName)
                    if (created != null) {
                        projectId = created.id
                        projectChosen = true
                    }
                }
            }
        )

        Text("Modo", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = mode == Mode.REGRESSIVA,
                onClick = { mode = Mode.REGRESSIVA },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
            ) { Text("Regressiva") }
            SegmentedButton(
                selected = mode == Mode.CRONOMETRO,
                onClick = { mode = Mode.CRONOMETRO },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
            ) { Text("Cronômetro") }
        }

        if (mode == Mode.REGRESSIVA) {
            Text("Tempo", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QUICK_MINUTES.forEach { m ->
                    FilterChip(
                        selected = minutes == m,
                        onClick = { timeText = minutesToField(m) },
                        label = { Text("$m min") }
                    )
                }
            }
            OutlinedTextField(
                value = timeText,
                onValueChange = { v -> timeText = v.filter { it.isDigit() || it == ':' }.take(6) },
                label = { Text("Tempo (HH:MM)") },
                singleLine = true,
                isError = !timeOk,
                supportingText = {
                    Text(
                        when {
                            minutes == null -> "Use HH:MM, por exemplo 00:25"
                            minutes < MIN_PLANNED_MINUTES -> "O mínimo é 1 minuto"
                            minutes > MAX_PLANNED_MINUTES -> "O máximo é 24 horas"
                            else -> describeMinutes(minutes)
                        }
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Text(
                "O cronômetro conta livre até você finalizar.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(4.dp))
        Button(
            onClick = { start() },
            enabled = !starting && (mode == Mode.CRONOMETRO || timeOk),
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Iniciar", style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ActiveSession(session: Session, padding: PaddingValues) {
    val controller = LocalController.current
    val scope = rememberCoroutineScope()
    val now = rememberDisplayClock(controller, session)
    val run = session.toRun()
    val paused = session.statusEnum == Status.PAUSADA
    val countdown = session.modeEnum == Mode.REGRESSIVA
    val allProjects by appServices().projects.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val projectName = session.projectId?.let { id -> allProjects.firstOrNull { it.id == id }?.name }

    Column(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(if (paused) Brand.Paused else Brand.Running)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (paused) "Pausado" else if (countdown) "Contagem regressiva" else "Cronômetro",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                Text(
                    session.taskName,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center
                )
                if (projectName != null) {
                    Text(projectName, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
                }
                Text(
                    TimeEngine.display(run, now),
                    fontSize = 72.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    if (countdown) {
                        "restantes de ${TimeEngine.formatHhMm(TimeEngine.floorMinutes(session.plannedMs ?: 0))}"
                    } else {
                        "decorridos"
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(onClick = { scope.launch { controller.togglePause(session.id) } }) {
                        Icon(if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (paused) "Retomar" else "Pausar")
                    }
                    Button(onClick = { scope.launch { controller.finish(session.id) } }) {
                        Icon(Icons.Filled.Stop, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Finalizar")
                    }
                }
            }
        }
        if (session.interrupted) {
            Text(
                "O celular reiniciou durante esta sessão; o tempo foi recalculado pelo relógio. Ao finalizar, confira a duração.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }
        NoteField(
            sessionId = session.id,
            initial = session.note,
            label = "Anotação (opcional)",
            minLines = 3,
            allowPaste = true
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "O tempo continua na notificação mesmo com o app fechado.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
