package br.com.temporizar.app.data

import br.com.temporizar.app.domain.Status
import br.com.temporizar.app.domain.plural
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Json do backup: aceita campos que esta versão não conhece e grava os valores padrão. */
val BackupJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/**
 * Arquivo de backup: um JSON com os projetos e as sessões concluídas (a sessão em andamento entra
 * no backup seguinte). Campo novo precisa de valor padrão, para backups antigos continuarem
 * restaurando — BackupTest lê um arquivo de cada versão.
 */
@Serializable
data class BackupFile(
    /** Marca obrigatória: impede que um arquivo qualquer seja aceito como backup. */
    val app: String,
    val schema: Int = 1,
    val exportedAt: Long = 0,
    val appVersion: String = "",
    val projects: List<Project> = emptyList(),
    val sessions: List<Session> = emptyList()
) {
    fun toJson(): String = BackupJson.encodeToString(serializer(), this)

    /**
     * O que entra na restauração: projetos sem repetição e só as sessões concluídas, sem repetição;
     * sessão que aponta para um projeto ausente do arquivo fica sem projeto.
     */
    fun restorable(): Restorable {
        val projects = this.projects.distinctBy { it.id }.distinctBy { it.uuid }
        val projectIds = projects.map { it.id }.toSet()
        val sessions = this.sessions
            .filter { it.status == Status.CONCLUIDA.name }
            .distinctBy { it.id }
            .distinctBy { it.uuid }
            .map { if (it.projectId != null && it.projectId !in projectIds) it.copy(projectId = null) else it }
        return Restorable(projects, sessions)
    }

    fun summary(): BackupSummary = restorable().let { BackupSummary(it.sessions.size, it.projects.size) }

    companion object {
        const val APP_TAG = "temporizar"
        const val CURRENT_SCHEMA = 2
        const val NOT_A_BACKUP = "O arquivo escolhido não é um backup do Temporizar."

        /** Lê um arquivo de backup; lança erro se o arquivo não for um backup válido. */
        fun parse(text: String): BackupFile {
            val file = try {
                BackupJson.decodeFromString(serializer(), text.removePrefix("﻿"))
            } catch (e: Exception) {
                throw IllegalArgumentException(NOT_A_BACKUP, e)
            }
            require(file.app == APP_TAG) { NOT_A_BACKUP }
            return file
        }
    }
}

data class Restorable(val projects: List<Project>, val sessions: List<Session>)

data class BackupSummary(val sessions: Int, val projects: Int) {
    /** "12 sessões e 2 projetos", "1 sessão". */
    fun describe(): String {
        val s = plural(sessions, "sessão", "sessões")
        return if (projects == 0) s else "$s e ${plural(projects, "projeto", "projetos")}"
    }
}
