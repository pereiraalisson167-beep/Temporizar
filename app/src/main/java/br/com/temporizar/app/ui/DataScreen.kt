package br.com.temporizar.app.ui

import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.temporizar.app.TAG
import br.com.temporizar.app.data.BackupFile
import br.com.temporizar.app.data.Backups
import br.com.temporizar.app.domain.plural
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** "hoje às 14:32", "ontem às 9:05" ou "em 03/11 às 18:40". */
private fun whenText(millis: Long): String {
    val moment = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val time = "%d:%02d".format(moment.hour, moment.minute)
    return when (LocalDate.now().toEpochDay() - moment.toLocalDate().toEpochDay()) {
        0L -> "hoje às $time"
        1L -> "ontem às $time"
        else -> "em %02d/%02d às %s".format(moment.dayOfMonth, moment.monthValue, time)
    }
}

private const val LATE_DAYS = 30L

/**
 * Backup e planilha: backup em arquivo (por exemplo, no Google Drive), restauração, backup
 * automático numa pasta do celular e planilha (CSV) com todas as sessões.
 */
@Composable
fun DataScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val backups = appServices().backups
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val state by backups.state.collectAsStateWithLifecycle()

    var busy by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<Uri?>(null) }
    var pendingSummary by remember { mutableStateOf("") }

    fun say(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    fun open(uri: Uri): InputStream =
        context.contentResolver.openInputStream(uri) ?: throw IOException("Sem acesso ao arquivo")

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            busy = "Gravando o backup…"
            scope.launch {
                val summary = runCatching {
                    val stream = context.contentResolver.openOutputStream(uri) ?: throw IOException("Sem acesso ao arquivo")
                    stream.use { backups.exportBackup(it) }
                }.onFailure { Log.w(TAG, "Falha ao salvar o backup", it) }.getOrNull()
                busy = null
                say(if (summary != null) "Backup salvo: ${summary.describe()}" else "Não foi possível salvar o backup")
            }
        }
    }

    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            busy = "Gravando a planilha…"
            scope.launch {
                val count = runCatching {
                    val stream = context.contentResolver.openOutputStream(uri) ?: throw IOException("Sem acesso ao arquivo")
                    stream.use { backups.exportCsv(it) }
                }.onFailure { Log.w(TAG, "Falha ao salvar a planilha", it) }.getOrNull()
                busy = null
                say(if (count != null) "Planilha salva: ${plural(count, "sessão", "sessões")}" else "Não foi possível salvar a planilha")
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = "Conferindo o arquivo…"
            scope.launch {
                val summary = runCatching { backups.inspect { open(uri) } }.getOrNull()
                busy = null
                if (summary != null) {
                    pendingSummary = summary.describe()
                    pendingImport = uri
                } else {
                    say(BackupFile.NOT_A_BACKUP)
                }
            }
        }
    }

    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            busy = "Gravando a primeira cópia…"
            scope.launch {
                val error = runCatching {
                    backups.setFolder(tree)
                    backups.runNow()
                }.getOrElse {
                    Log.w(TAG, "Pasta do backup automático recusada", it)
                    "Não foi possível usar esta pasta. Escolha outra."
                }
                busy = null
                say(error ?: "Backup automático ligado")
            }
        }
    }

    Scaffold(topBar = { AppTopBar("Backup e planilha", onBack = onBack) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val last = state.lastManualAt
            val late = last == null || System.currentTimeMillis() - last > LATE_DAYS * 86_400_000L
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (late) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        if (last == null) "Nenhum backup em arquivo ainda" else "Último backup: ${whenText(last)}",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "As sessões ficam só neste celular. O backup guarda uma cópia de tudo em um arquivo: se o " +
                            "celular quebrar, for trocado ou o app for apagado, é com ele que tudo volta.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Button(
                onClick = { exportLauncher.launch("temporizar-backup-${LocalDate.now()}.json") },
                enabled = busy == null,
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Fazer backup agora", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                "Na tela que abrir, escolha o Google Drive como local para salvar. Assim a cópia fica fora do " +
                    "celular. O ideal é fazer um backup por semana.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // ---- Backup automático
            Text(
                "Backup automático",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 8.dp)
            )
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    val folder = state.folder
                    if (folder == null) {
                        Text("Desligado", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Escolha uma pasta do celular e o app passa a guardar nela, sozinho, uma cópia de tudo " +
                                "sempre que algo mudar.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = { folderLauncher.launch(null) }, enabled = busy == null) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Escolher pasta")
                        }
                    } else {
                        Text("Ligado", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text("Pasta: ${state.folderName}", style = MaterialTheme.typography.bodyMedium)
                        val autoAt = state.autoAt
                        Text(
                            if (autoAt != null) "Última cópia automática: ${whenText(autoAt)}" else "Nenhuma cópia automática ainda",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (state.autoError.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(state.autoError, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        }
                        Spacer(Modifier.height(6.dp))
                        FlowRow {
                            TextButton(
                                enabled = busy == null,
                                onClick = {
                                    busy = "Gravando a cópia…"
                                    scope.launch {
                                        val error = backups.runNow()
                                        busy = null
                                        say(error ?: "Cópia automática gravada")
                                    }
                                }
                            ) { Text("Copiar agora") }
                            TextButton(enabled = busy == null, onClick = { folderLauncher.launch(null) }) { Text("Trocar pasta") }
                            TextButton(
                                enabled = busy == null,
                                onClick = {
                                    backups.clearFolder()
                                    say("Backup automático desligado")
                                }
                            ) { Text("Desligar", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
            Text(
                "A cópia automática fica no próprio celular (${Backups.SLOTS} arquivos, em rodízio). Ela protege se o " +
                    "app for apagado ou der defeito. Se o celular quebrar ou for roubado, o que salva é o backup " +
                    "enviado para o Google Drive, pelo botão \"Fazer backup agora\".",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
                enabled = busy == null,
                modifier = Modifier.fillMaxWidth().height(52.dp).padding(top = 4.dp)
            ) {
                Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Restaurar um backup", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                "Restaurar substitui as sessões do histórico e os projetos pelos do arquivo escolhido.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // ---- Planilha
            Text("Planilha", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            OutlinedButton(
                onClick = { csvLauncher.launch("temporizar-sessoes-${LocalDate.now()}.csv") },
                enabled = busy == null,
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                Icon(Icons.Outlined.TableChart, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Exportar planilha (CSV)", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                "Uma linha por sessão: data, início, fim, atividade, projeto, duração, horas, anotação. Abre no " +
                    "Excel e no Google Planilhas.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val working = busy
            if (working != null) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(working)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    val uri = pendingImport
    if (uri != null) {
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Restaurar o backup?") },
            text = {
                Text(
                    "O arquivo tem $pendingSummary. As sessões do histórico e os projetos deste celular serão " +
                        "substituídos pelos do arquivo."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    busy = "Restaurando…"
                    scope.launch {
                        val result = runCatching { backups.restore { open(uri) } }
                        busy = null
                        result.onSuccess { say("Backup restaurado: ${it.describe()}") }
                            .onFailure {
                                Log.w(TAG, "Restauração recusada", it)
                                say(
                                    when (it) {
                                        is IllegalStateException -> it.message ?: Backups.ACTIVE_SESSION
                                        is IllegalArgumentException -> BackupFile.NOT_A_BACKUP
                                        else -> "Não foi possível restaurar o backup"
                                    }
                                )
                            }
                    }
                }) { Text("Restaurar") }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Cancelar") } }
        )
    }
}
