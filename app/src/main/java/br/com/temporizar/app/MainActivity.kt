package br.com.temporizar.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.lifecycle.lifecycleScope
import br.com.temporizar.app.system.Permissions
import br.com.temporizar.app.system.SessionService
import br.com.temporizar.app.ui.AppRoot
import br.com.temporizar.app.ui.LocalController
import br.com.temporizar.app.ui.LocalSnackbar
import br.com.temporizar.app.ui.theme.TemporizarTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val app get() = application as TemporizarApp

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        setContent {
            TemporizarTheme {
                CompositionLocalProvider(
                    LocalController provides app.controller,
                    LocalSnackbar provides remember { SnackbarHostState() }
                ) {
                    AppRoot(onStarted = { onSessionStarted() })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        app.appVisible.value = true
        // Backup automático: confere ao abrir o app e ao sair da tela (ver data/Backups.kt).
        app.backups.runIfDue()
        // A tela aberta é o momento certo de ligar o serviço em primeiro plano.
        lifecycleScope.launch {
            logFailure("Falha ao conferir a sessão ao abrir a tela") {
                if (app.controller.recover().isNotEmpty()) SessionService.start(this@MainActivity)
            }
        }
    }

    override fun onStop() {
        app.appVisible.value = false
        app.backups.runIfDue()
        super.onStop()
    }

    /** Com a sobreposição permitida, o app sai da frente e fica só a pílula flutuante. */
    private fun onSessionStarted() {
        SessionService.start(this)
        if (Permissions.overlayAllowed(this)) moveTaskToBack(true)
    }

    /** Botões da notificação: Finalizar e "Tempo encerrado — toque para anotar"; "+ Novo" da pílula. */
    private fun handle(intent: Intent?) {
        if (intent?.action == ACTION_NEW) {
            app.newSessionRequests.value += 1
            return
        }
        val id = intent?.getLongExtra(EXTRA_SESSION_ID, -1L) ?: -1L
        if (id <= 0) return
        when (intent?.action) {
            ACTION_FINISH -> app.scope.launch {
                logFailure("Falha ao finalizar pela notificação") {
                    app.controller.finish(id)
                    app.controller.awaitNote(id)
                }
            }
            ACTION_NOTE -> app.controller.awaitNote(id)
        }
    }

    companion object {
        const val ACTION_FINISH = "br.com.temporizar.app.FINALIZAR"
        const val ACTION_NOTE = "br.com.temporizar.app.ANOTAR"
        const val ACTION_NEW = "br.com.temporizar.app.NOVO"
        const val EXTRA_SESSION_ID = "sessionId"
    }
}
