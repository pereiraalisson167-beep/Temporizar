package br.com.temporizar.app

import android.app.Application
import android.util.Log
import br.com.temporizar.app.data.AppDatabase
import br.com.temporizar.app.data.Backups
import br.com.temporizar.app.data.ProjectStore
import br.com.temporizar.app.system.AndroidClock
import br.com.temporizar.app.system.ClipboardReader
import br.com.temporizar.app.system.EndAlarm
import br.com.temporizar.app.system.Notifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Etiqueta dos avisos do app no log (o teste no emulador reprova qualquer "Falha" registrada). */
const val TAG = "Temporizar"

/**
 * Executa e registra a falha no log. Cancelamento (tela ou serviço fechando no meio) não é falha:
 * é repassado, como as corrotinas esperam.
 */
inline fun <T> logFailure(message: String, block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Log.w(TAG, message, e)
    null
}

class TemporizarApp : Application() {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database: AppDatabase by lazy { AppDatabase.build(this) }

    val notifier: Notifier by lazy { Notifier(this) }

    val alarm: EndAlarm by lazy { EndAlarm(this) }

    /** Texto copiado, para o botão "+ Colar" (compartilhado pelo card flutuante e pelas telas). */
    val clipboard: ClipboardReader by lazy { ClipboardReader(this) }

    /** O app está na tela: a janela flutuante some enquanto isso, para não cobrir o próprio app. */
    val appVisible = MutableStateFlow(false)

    /** "+ Novo" na pílula: o Início volta ao topo, no formulário do próximo temporizador ou cronômetro. */
    val newSessionRequests = MutableStateFlow(0)

    /** Projetos (categorias) das sessões. */
    val projects: ProjectStore by lazy { ProjectStore(database) }

    /** Backup e restauração em arquivo, backup automático e planilha. */
    val backups: Backups by lazy { Backups(this, database, scope) }

    val controller: SessionController by lazy {
        SessionController(database.sessions(), AndroidClock(this), alarm, notifier, scope)
    }

    override fun onCreate() {
        super.onCreate()
        notifier.createChannels()
        // Toda vez que o processo nasce: confere as sessões ativas no banco (reinício do celular,
        // regressiva que venceu com o app fechado, alarme a reagendar).
        scope.launch {
            logFailure("Falha ao recuperar a sessão ao abrir o app") { controller.recover() }
        }
    }
}
