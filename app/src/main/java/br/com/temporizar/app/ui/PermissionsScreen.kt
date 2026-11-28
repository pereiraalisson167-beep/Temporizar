package br.com.temporizar.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import br.com.temporizar.app.TAG
import br.com.temporizar.app.system.Permissions
import br.com.temporizar.app.ui.theme.Brand

const val PREFS = "temporizar"
const val PREF_PERMISSIONS_SEEN = "permissoes_vistas"
private const val PREF_NOTIFICATIONS_ASKED = "notificacoes_pedidas"

/** Lista das permissões com a situação de cada uma; atualiza ao voltar das configurações. */
@Composable
fun PermissionsScreen(firstRun: Boolean, onDone: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    val notifications = remember(refresh) { Permissions.notificationsAllowed(context) }
    val battery = remember(refresh) { Permissions.batteryUnrestricted(context) }
    val exact = remember(refresh) { Permissions.exactAlarmsAllowed(context) }
    val overlay = remember(refresh) { Permissions.overlayAllowed(context) }

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }

    fun done() {
        prefs.edit().putBoolean(PREF_PERMISSIONS_SEEN, true).apply()
        onDone()
    }
    BackHandler { done() }

    Scaffold(topBar = { AppTopBar("Permissões", onBack = if (firstRun) null else ({ done() })) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Para o tempo seguir certo com a tela apagada e o app fechado, o Temporizar precisa destas permissões.",
                style = MaterialTheme.typography.bodyLarge
            )
            if (Permissions.needsNotificationPermission()) {
                PermissionCard(
                    title = "Notificações",
                    description = "Mostra o tempo na notificação, com Pausar e Finalizar, e avisa o fim da contagem.",
                    granted = notifications,
                    onAllow = {
                        if (!prefs.getBoolean(PREF_NOTIFICATIONS_ASKED, false)) {
                            prefs.edit().putBoolean(PREF_NOTIFICATIONS_ASKED, true).apply()
                            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            open(context, Permissions.appNotificationSettings(context))
                        }
                    }
                )
            }
            PermissionCard(
                title = "Sobreposição",
                description = "Mostra a pílula flutuante com o tempo sobre qualquer app e o card para anotar.",
                granted = overlay,
                onAllow = { open(context, Permissions.overlayRequest(context)) },
                hint = "Se aparecer \"configuração restrita\" (app instalado por arquivo): Configurações > Apps > " +
                    "Temporizar > ⋮ > Permitir configurações restritas. Depois volte aqui e toque de novo."
            )
            PermissionCard(
                title = "Bateria sem restrições",
                description = "Evita que o sistema (MyUX) encerre a contagem em segundo plano.",
                granted = battery,
                onAllow = { open(context, Permissions.batteryRequest(context)) }
            )
            if (!exact) {
                PermissionCard(
                    title = "Alarmes exatos",
                    description = "Faz o fim da contagem tocar na hora certa, mesmo com a tela apagada.",
                    granted = false,
                    onAllow = { open(context, Permissions.exactAlarmRequest(context)) }
                )
            }
            Spacer(Modifier.height(8.dp))
            if (firstRun) {
                Button(
                    onClick = { done() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) { Text("Continuar") }
            }
            Text(
                "Você pode voltar a esta tela pelo botão Permissões, no topo do Início.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PermissionCard(title: String, description: String, granted: Boolean, onAllow: () -> Unit, hint: String? = null) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (granted) Icons.Filled.CheckCircle else Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = if (granted) Brand.Running else MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    if (granted) "Permitido" else "Pendente",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (granted) Brand.Running else MaterialTheme.colorScheme.error
                )
            }
            Text(description, style = MaterialTheme.typography.bodyMedium)
            if (!granted) {
                if (hint != null) {
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(onClick = onAllow) { Text("Permitir: $title") }
            }
        }
    }
}

private fun open(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
        .recoverCatching { context.startActivity(Permissions.appDetails(context)) }
        .onFailure { Log.w(TAG, "Falha ao abrir as configurações", it) }
}
