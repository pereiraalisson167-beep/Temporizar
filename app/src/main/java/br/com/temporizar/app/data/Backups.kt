package br.com.temporizar.app.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.room.withTransaction
import br.com.temporizar.app.BuildConfig
import br.com.temporizar.app.TAG
import br.com.temporizar.app.domain.sessionsCsv
import br.com.temporizar.app.logFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId

/** Situação do backup, para a tela "Backup e planilha". */
data class BackupState(
    val lastManualAt: Long?,
    val folder: String?,
    val folderName: String,
    val autoAt: Long?,
    val autoError: String
)

/**
 * Backup e restauração em arquivo, backup automático numa pasta e planilha (CSV), como no Acalmar.
 *
 * - Backup: um arquivo .json com os projetos e as sessões concluídas.
 * - Restaurar substitui as sessões concluídas e os projetos pelos do arquivo; com uma sessão em
 *   andamento, recusa (finalizar antes).
 * - Backup automático: grava uma cópia numa pasta escolhida quando o app abre ou sai da tela, se
 *   algo mudou e já passou uma hora da última. São 3 arquivos em rodízio por dia: se um for gravado
 *   pela metade (celular desligou no meio), os outros continuam inteiros.
 */
class Backups(context: Context, private val db: AppDatabase, private val scope: CoroutineScope) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val running = Mutex()

    /** Última conferência sem mudanças (só na memória), para não reler tudo a cada troca de app. */
    @Volatile
    private var lastCheckMs = 0L

    private val _state = MutableStateFlow(readState())
    val state: StateFlow<BackupState> = _state

    private fun readState() = BackupState(
        lastManualAt = prefs.getLong(K_MANUAL_AT, 0L).takeIf { it > 0 },
        folder = prefs.getString(K_FOLDER, null)?.takeIf { it.isNotBlank() },
        folderName = prefs.getString(K_FOLDER_NAME, null).orEmpty(),
        autoAt = prefs.getLong(K_AUTO_AT, 0L).takeIf { it > 0 },
        autoError = prefs.getString(K_AUTO_ERROR, null).orEmpty()
    )

    private fun edit(block: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(block).apply()
        _state.value = readState()
    }

    // ---- Backup e restauração ----

    private suspend fun snapshot(): BackupFile = db.withTransaction {
        BackupFile(
            app = BackupFile.APP_TAG,
            schema = BackupFile.CURRENT_SCHEMA,
            exportedAt = System.currentTimeMillis(),
            appVersion = BuildConfig.VERSION_NAME,
            projects = db.projects().all(),
            sessions = db.sessions().finishedList()
        )
    }

    /** Grava o backup no arquivo escolhido e devolve o que foi gravado. */
    suspend fun exportBackup(out: OutputStream): BackupSummary {
        val file = snapshot()
        withContext(Dispatchers.IO) {
            out.write(file.toJson().toByteArray(Charsets.UTF_8))
            out.flush()
        }
        edit { putLong(K_MANUAL_AT, System.currentTimeMillis()) }
        return file.summary()
    }

    /** Confere o arquivo e devolve o que ele contém, sem alterar nada no app. */
    suspend fun inspect(open: () -> InputStream): BackupSummary =
        withContext(Dispatchers.IO) { read(open).summary() }

    /**
     * Substitui as sessões concluídas e os projetos pelos do arquivo. Se o arquivo for inválido ou
     * houver sessão em andamento, nada é alterado (lança erro com a mensagem para a tela).
     */
    suspend fun restore(open: () -> InputStream): BackupSummary {
        val data = withContext(Dispatchers.IO) { read(open) }.restorable()
        db.withTransaction {
            check(db.sessions().activeCount() == 0) { ACTIVE_SESSION }
            db.sessions().deleteFinished()
            db.projects().deleteAll()
            db.projects().insertAll(data.projects)
            db.sessions().insertAll(data.sessions)
        }
        return BackupSummary(data.sessions.size, data.projects.size)
    }

    private fun read(open: () -> InputStream): BackupFile =
        open().use { BackupFile.parse(it.readBytes().toString(Charsets.UTF_8)) }

    // ---- Planilha ----

    /** Grava a planilha (CSV) com todas as sessões concluídas e devolve quantas foram. */
    suspend fun exportCsv(out: OutputStream): Int {
        val (projects, sessions) = db.withTransaction { db.projects().all() to db.sessions().finishedList() }
        val csv = sessionsCsv(sessions.map { it.toHistoryItem() }, projects.associate { it.id to it.name }, ZoneId.systemDefault())
        withContext(Dispatchers.IO) {
            // Marca UTF-8 no começo: o Excel mostra os acentos certos.
            out.write(("﻿" + csv).toByteArray(Charsets.UTF_8))
            out.flush()
        }
        return sessions.size
    }

    // ---- Backup automático ----

    /** Chamado quando o app abre ou sai da tela. Nunca lança erro. */
    fun runIfDue() {
        scope.launch { logFailure("Falha no backup automático") { run(force = false) } }
    }

    /** "Copiar agora". Devolve a mensagem de erro, ou nulo se deu certo. */
    suspend fun runNow(): String? = run(force = true)

    private suspend fun run(force: Boolean): String? {
        val folder = state.value.folder ?: return "Nenhuma pasta escolhida."
        // "Copiar agora" espera uma cópia em andamento terminar; a conferência automática só desiste.
        if (force) running.lock() else if (!running.tryLock()) return null
        try {
            val now = System.currentTimeMillis()
            val last = state.value.autoAt ?: 0L
            if (!force && now - last in 0 until MIN_INTERVAL_MS) return null
            if (!force && now - lastCheckMs in 0 until CHECK_INTERVAL_MS) return null

            val file = snapshot()
            val fingerprint = fingerprint(file)
            if (!force && fingerprint == prefs.getString(K_AUTO_HASH, null)) {
                lastCheckMs = now
                return null
            }
            val error = try {
                withContext(Dispatchers.IO) { write(Uri.parse(folder), file) }
                null
            } catch (e: Exception) {
                Log.w(TAG, "Falha ao gravar o backup automático", e)
                when (e) {
                    is SecurityException -> "O app perdeu o acesso à pasta. Escolha a pasta de novo."
                    else -> "Não foi possível gravar na pasta escolhida. Confira se ela ainda existe e se há espaço no celular."
                }
            }
            if (error == null) {
                edit {
                    putString(K_AUTO_HASH, fingerprint)
                    putLong(K_AUTO_AT, System.currentTimeMillis())
                    remove(K_AUTO_ERROR)
                }
            } else {
                edit { putString(K_AUTO_ERROR, error) }
            }
            return error
        } finally {
            running.unlock()
        }
    }

    /** "Impressão digital" dos dados, para saber se algo mudou desde a última cópia. */
    private fun fingerprint(file: BackupFile): String {
        val stable = file.copy(exportedAt = 0, appVersion = "").toJson()
        val digest = MessageDigest.getInstance("SHA-256").digest(stable.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun write(tree: Uri, file: BackupFile) {
        val resolver = appContext.contentResolver
        val parentId = DocumentsContract.getTreeDocumentId(tree)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
        val name = autoFileName(LocalDate.now().toEpochDay())

        // Procura o arquivo do rodízio de hoje; se já existe, é substituído.
        var target: Uri? = null
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == name) {
                    target = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                    break
                }
            }
        }
        val document = target
            ?: DocumentsContract.createDocument(resolver, parent, "application/json", name)
            ?: throw IOException("A pasta não aceitou um arquivo novo.")
        val out = resolver.openOutputStream(document, "wt") ?: throw IOException("Não foi possível abrir o arquivo.")
        out.use { it.write(file.toJson().toByteArray(Charsets.UTF_8)) }
    }

    /** Liga o backup automático na pasta escolhida (guarda a permissão de gravar nela). */
    fun setFolder(tree: Uri) {
        appContext.contentResolver.takePersistableUriPermission(
            tree,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        val old = state.value.folder
        if (old != null && old != tree.toString()) releaseAccess(Uri.parse(old))
        edit {
            putString(K_FOLDER, tree.toString())
            putString(K_FOLDER_NAME, folderLabel(tree))
            remove(K_AUTO_ERROR)
            remove(K_AUTO_HASH)
        }
    }

    fun clearFolder() {
        state.value.folder?.let { releaseAccess(Uri.parse(it)) }
        edit {
            remove(K_FOLDER)
            remove(K_FOLDER_NAME)
            remove(K_AUTO_ERROR)
            remove(K_AUTO_HASH)
            remove(K_AUTO_AT)
        }
    }

    private fun releaseAccess(tree: Uri) {
        runCatching {
            appContext.contentResolver.releasePersistableUriPermission(
                tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
    }

    companion object {
        private const val PREFS = "backup"
        private const val K_MANUAL_AT = "ultimo_backup"
        private const val K_FOLDER = "pasta"
        private const val K_FOLDER_NAME = "pasta_nome"
        private const val K_AUTO_AT = "auto_em"
        private const val K_AUTO_ERROR = "auto_erro"
        private const val K_AUTO_HASH = "auto_impressao"

        const val ACTIVE_SESSION = "Finalize a sessão em andamento antes de restaurar."

        /** Intervalo mínimo entre duas cópias automáticas. */
        const val MIN_INTERVAL_MS = 60L * 60 * 1000

        /** Intervalo mínimo entre duas conferências que não encontraram mudança. */
        const val CHECK_INTERVAL_MS = 15L * 60 * 1000

        const val SLOTS = 3

        /** Nome do arquivo do dia: 3 arquivos em rodízio. */
        fun autoFileName(epochDay: Long): String =
            "temporizar-backup-automatico-${Math.floorMod(epochDay, SLOTS.toLong()) + 1}.json"

        /** Nome da pasta para mostrar na tela (ex.: "Documents/Temporizar"). */
        fun folderLabel(tree: Uri): String =
            runCatching { DocumentsContract.getTreeDocumentId(tree).substringAfter(':').ifBlank { "Armazenamento do celular" } }
                .getOrDefault("Pasta escolhida")
    }
}
