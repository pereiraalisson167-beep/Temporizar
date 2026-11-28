package br.com.temporizar.app

import android.content.Intent
import android.os.Bundle
import android.util.Log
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
        // A tela aberta é o momento certo de ligar o serviço em primeiro plano.
        lifecycleScope.launch {
            runCatching {
                if (app.controller.recover() != null) SessionService.start(this@MainActivity)
            }.onFailure { Log.w(TAG, "Falha ao conferir a sessão ao abrir a tela", it) }
        }
    }

    override fun onStop() {
        app.appVisible.value = false
        super.onStop()
    }

    /** Com a sobreposição permitida, o app sai da frente e fica só a pílula flutuante. */
    private fun onSessionStarted() {
        SessionService.start(this)
        if (Permissions.overlayAllowed(this)) moveTaskToBack(true)
    }

    /** Botões da notificação: Finalizar e "Tempo encerrado — toque para anotar". */
    private fun handle(intent: Intent?) {
        val id = intent?.getLongExtra(EXTRA_SESSION_ID, -1L) ?: -1L
        if (id <= 0) return
        when (intent?.action) {
            ACTION_FINISH -> lifecycleScope.launch {
                runCatching {
                    app.controller.finish(id)
                    app.controller.awaitNote(id)
                }.onFailure { Log.w(TAG, "Falha ao finalizar pela notificação", it) }
            }
            ACTION_NOTE -> app.controller.awaitNote(id)
        }
    }

    companion object {
        const val ACTION_FINISH = "br.com.temporizar.app.FINALIZAR"
        const val ACTION_NOTE = "br.com.temporizar.app.ANOTAR"
        const val EXTRA_SESSION_ID = "sessionId"
    }
}
