package com.motogps.android.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MotoSpeechRecognizerHelperTest {

    @Test
    fun `extractTopUniqueHypotheses caps at three deduplicates case-insensitively and preserves order`() {
        val raw = listOf(
            "  domo ossola  ",
            "",
            "DOMO OSSOLA",
            "Domodossola",
            "domodossola",
            "Domo d'Ossola",
            "Como Ossola"
        )

        val result = MotoSpeechRecognizerHelper.extractTopUniqueHypotheses(raw)

        assertEquals(
            listOf("domo ossola", "Domodossola", "Domo d'Ossola"),
            result
        )
    }

    @Test
    fun `extractTopUniqueHypotheses handles null and blank lists cleanly`() {
        assertEquals(emptyList<String>(), MotoSpeechRecognizerHelper.extractTopUniqueHypotheses(null))
        assertEquals(emptyList<String>(), MotoSpeechRecognizerHelper.extractTopUniqueHypotheses(listOf("   ", "")))
    }

    @Test
    fun `extractBestPartial returns trimmed first non-blank hypothesis`() {
        assertNull(MotoSpeechRecognizerHelper.extractBestPartial(null))
        assertNull(MotoSpeechRecognizerHelper.extractBestPartial(listOf(" ", "")))
        assertEquals(
            "ristorante a Torino",
            MotoSpeechRecognizerHelper.extractBestPartial(listOf(" ", "  ristorante a Torino ", "ristorante a Asti"))
        )
    }

    @Test
    fun `formatSttPromptForGemma formats multiple single and empty hypotheses compactly`() {
        assertEquals(
            "Trascrizione: \"domo ossola\" | Alternative: \"Domodossola\", \"Domo d'Ossola\"",
            MotoSpeechRecognizerHelper.formatSttPromptForGemma(
                listOf("domo ossola", "Domodossola", "Domo d'Ossola")
            )
        )
        assertEquals(
            "un ristorante a Torino",
            MotoSpeechRecognizerHelper.formatSttPromptForGemma(listOf("un ristorante a Torino"))
        )
        assertEquals("", MotoSpeechRecognizerHelper.formatSttPromptForGemma(emptyList()))
    }
}
