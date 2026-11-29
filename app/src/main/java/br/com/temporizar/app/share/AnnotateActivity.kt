package br.com.temporizar.app.share

import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import br.com.temporizar.app.MainActivity
import br.com.temporizar.app.TAG
import br.com.temporizar.app.TemporizarApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * "Anotar no Temporizar": aparece no menu do texto selecionado de qualquer app (ACTION_PROCESS_TEXT)
 * e no Compartilhar texto (ACTION_SEND). Anexa o trecho ("• trecho" em linha nova) à nota da sessão
 * em andamento, mostra um aviso curto e fecha. Não depende de a janela flutuante estar em foco.
 *
 * Tela transparente: quem está usando outro app continua vendo esse app por trás.
 */
class AnnotateActivity : ComponentActivity() {

    private val app get() = application as TemporizarApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            // Recriada pelo sistema no meio do caminho: o trecho já foi tratado.
            finish()
            return
        }
        val snippet = snippetFrom(intent)
        if (snippet.isNullOrBlank()) {
            toast("Nada para anotar")
            finish()
            return
        }
        lifecycleScope.launch {
            val target = try {
                app.controller.appendToCurrent(snippet)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Falha ao anotar o trecho", e)
                toast("Não foi possível anotar o trecho")
                finish()
                return@launch
            }
            if (target != null) {
                toast("Anotado em \"${target.taskName}\"")
                finish()
            } else {
                askToOpenApp()
            }
        }
    }

    /** Sem sessão em andamento: avisa e oferece abrir o app. */
    private fun askToOpenApp() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val theme = if (night) {
            android.R.style.Theme_DeviceDefault_Dialog_Alert
        } else {
            android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
        }
        AlertDialog.Builder(this, theme)
            .setTitle("Nenhuma sessão em andamento")
            .setMessage("Inicie uma sessão no Temporizar para anotar trechos nela.")
            .setPositiveButton("Abrir o Temporizar") { _, _ ->
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                finish()
            }
            .setNegativeButton("Fechar") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun toast(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        /** O texto selecionado (PROCESS_TEXT) ou compartilhado (SEND). */
        fun snippetFrom(intent: Intent?): String? = when (intent?.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
            else -> null
        }
    }
}
