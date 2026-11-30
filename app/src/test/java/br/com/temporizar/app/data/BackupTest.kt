package br.com.temporizar.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupTest {

    /** Backup gravado pela versão 1.1.0 (banco versão 2). Não mudar: backups antigos têm que restaurar. */
    private val backupV2 = """
        {"app":"temporizar","schema":2,"exportedAt":1764460800000,"appVersion":"1.1.0",
         "projects":[{"id":1,"uuid":"p-1","name":"Cliente A","nameKey":"cliente a","createdAt":1,"updatedAt":2}],
         "sessions":[
           {"id":10,"uuid":"s-10","taskName":"Estudar","taskKey":"estudar","mode":"REGRESSIVA","plannedMs":1500000,
            "status":"CONCLUIDA","startedAtWall":1764450000000,"runStartElapsed":null,"runStartWall":null,
            "accumulatedMs":1500000,"bootCount":3,"endedAtWall":1764451500000,"durationMs":1500000,
            "note":"Revisei o capítulo 3\n• trecho","interrupted":false,"updatedAt":1764451500000,"projectId":1},
           {"id":11,"uuid":"s-11","taskName":"Leitura","taskKey":"leitura","mode":"CRONOMETRO","plannedMs":null,
            "status":"CONCLUIDA","startedAtWall":1764452000000,"runStartElapsed":null,"runStartWall":null,
            "accumulatedMs":600000,"bootCount":3,"endedAtWall":1764452600000,"durationMs":600000,
            "note":"","interrupted":true,"updatedAt":1764452600000,"projectId":7},
           {"id":12,"uuid":"s-12","taskName":"Projeto","taskKey":"projeto","mode":"CRONOMETRO","plannedMs":null,
            "status":"RODANDO","startedAtWall":1764453000000,"runStartElapsed":5000,"runStartWall":1764453000000,
            "accumulatedMs":0,"bootCount":3,"endedAtWall":null,"durationMs":null,
            "note":"","interrupted":false,"updatedAt":1764453000000,"projectId":null}
         ],
         "campoDoFuturo":"ignorado"}
    """.trimIndent()

    @Test
    fun leBackupDaVersao2() {
        val file = BackupFile.parse(backupV2)
        assertEquals(2, file.schema)
        val restorable = file.restorable()
        assertEquals(listOf("Cliente A"), restorable.projects.map { it.name })
        // Só as concluídas; a que apontava para um projeto inexistente fica sem projeto.
        assertEquals(listOf(10L, 11L), restorable.sessions.map { it.id })
        assertEquals(1L, restorable.sessions[0].projectId)
        assertNull(restorable.sessions[1].projectId)
        assertEquals("Revisei o capítulo 3\n• trecho", restorable.sessions[0].note)
        assertTrue(restorable.sessions[1].interrupted)
        assertEquals("2 sessões e 1 projeto", file.summary().describe())
    }

    @Test
    fun backupSemCamposNovosUsaOsPadroes() {
        // Sem projects, sem projectId, sem note e sem interrupted: valores padrão.
        val old = """
            {"app":"temporizar","sessions":[
              {"id":1,"uuid":"a","taskName":"Ler","taskKey":"ler","mode":"CRONOMETRO","plannedMs":null,
               "status":"CONCLUIDA","startedAtWall":1,"runStartElapsed":null,"runStartWall":null,
               "accumulatedMs":60000,"bootCount":1,"endedAtWall":60001,"durationMs":60000,"updatedAt":2}]}
        """.trimIndent()
        val session = BackupFile.parse(old).restorable().sessions.single()
        assertEquals("", session.note)
        assertEquals(false, session.interrupted)
        assertNull(session.projectId)
        assertEquals("1 sessão", BackupFile.parse(old).summary().describe())
    }

    @Test
    fun idaEVoltaSemPerderNada() {
        val file = BackupFile.parse(backupV2)
        val again = BackupFile.parse(file.toJson())
        assertEquals(file, again)
    }

    @Test
    fun arquivoQueNaoEBackupERecusado() {
        for (text in listOf("{\"app\":\"acalmar\"}", "não é json", "{}")) {
            try {
                BackupFile.parse(text)
                fail("deveria recusar: $text")
            } catch (e: IllegalArgumentException) {
                assertEquals(BackupFile.NOT_A_BACKUP, e.message)
            }
        }
    }

    @Test
    fun aceitaMarcaUtf8NoComeco() {
        assertEquals("temporizar", BackupFile.parse("﻿{\"app\":\"temporizar\"}").app)
    }
}
