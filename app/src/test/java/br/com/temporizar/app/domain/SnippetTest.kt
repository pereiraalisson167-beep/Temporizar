package br.com.temporizar.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class SnippetTest {

    @Test
    fun trechoEmNotaVazia() {
        assertEquals("• Trecho", appendSnippet("", "  Trecho  "))
        assertEquals("• Trecho", appendSnippet("   \n", "Trecho"))
    }

    @Test
    fun trechoEmLinhaNova() {
        assertEquals("Revisei o capítulo\n• Trecho", appendSnippet("Revisei o capítulo", "Trecho"))
        assertEquals("Nota\n• x", appendSnippet("Nota\n\n", "x"))
        val duas = appendSnippet(appendSnippet("", "um"), "dois")
        assertEquals("• um\n• dois", duas)
    }

    @Test
    fun trechoVazioNaoMudaANota() {
        assertEquals("Nota", appendSnippet("Nota", "   "))
        assertEquals("", appendSnippet("", ""))
    }

    @Test
    fun trechoMuitoLongoECortado() {
        val grande = "a".repeat(MAX_SNIPPET + 50)
        assertEquals(MAX_SNIPPET + 2, appendSnippet("", grande).length)
    }

    @Test
    fun rotuloDoBotaoColar() {
        assertEquals("+ Colar: 'Trecho copiado'", pasteLabel("Trecho copiado"))
        assertEquals("+ Colar: 'linha um linha dois'", pasteLabel("  linha um\n\nlinha dois "))
        assertEquals("abcdefghij…", pastePreview("abcdefghijklmnop", max = 10))
        assertEquals("+ Colar: 'Uma frase bem comprida…'", pasteLabel("Uma frase bem comprida que passa do limite"))
    }
}
