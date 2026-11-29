package com.motogps.android.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `concatenates paused segments after grace cancellation and finalizes on grace expiration`() {
        val acc = MotoSttSegmentAccumulator(sessionStartMs = 0L)

        assertEquals("Portami a Cuneo", acc.onPartialResult("Portami a Cuneo"))
        val firstDecision = acc.onSegmentResults(listOf("Portami a Cuneo"), nowMs = 3_000L)
        assertTrue(firstDecision is SttSegmentDecision.ContinueWithGrace)
        val firstGrace = firstDecision as SttSegmentDecision.ContinueWithGrace
        assertEquals("Portami a Cuneo", firstGrace.combinedDisplayTranscript)
        assertEquals(MotoSttSegmentAccumulator.GRACE_WINDOW_MS, firstGrace.graceTimeoutMs)
        assertTrue(acc.isWithinGraceWindow)
        assertEquals(1, acc.segmentCount)

        // Blank partial must not cancel the grace window prematurely
        assertNull(acc.onPartialResult("   "))
        assertTrue(acc.isWithinGraceWindow)

        // Acoustic activity alone is not proof that the rider resumed speaking.
        acc.onSpeechStarted()
        assertTrue(acc.isWithinGraceWindow)
        assertEquals(
            "Portami a Cuneo no aspetta, andiamo ad",
            acc.onPartialResult("  no aspetta, andiamo ad ")
        )
        assertFalse(acc.isWithinGraceWindow)
        assertNull(acc.onGraceTimeoutExpired())
        assertNull(acc.onPartialResult("NO ASPETTA,   ANDIAMO AD"))

        val secondDecision = acc.onSegmentResults(
            listOf("no aspetta, andiamo ad Alba"),
            nowMs = 7_500L
        )
        assertTrue(secondDecision is SttSegmentDecision.ContinueWithGrace)
        val secondGrace = secondDecision as SttSegmentDecision.ContinueWithGrace
        assertEquals("Portami a Cuneo no aspetta, andiamo ad Alba", secondGrace.combinedDisplayTranscript)
        assertEquals(2, acc.segmentCount)

        val finalized = acc.onGraceTimeoutExpired()
        assertTrue(finalized is SttSegmentDecision.FinalizeHypotheses)
        assertEquals(
            listOf("Portami a Cuneo no aspetta, andiamo ad Alba"),
            (finalized as SttSegmentDecision.FinalizeHypotheses).hypotheses
        )
        assertTrue(acc.isSessionFinished)
    }

    @Test
    fun `single segment preserves multiple STT hypotheses on grace timeout including restart NO_MATCH`() {
        val accGrace = MotoSttSegmentAccumulator(sessionStartMs = 1_000L)
        val seg1Decision = accGrace.onSegmentResults(
            listOf("domo ossola", "Domodossola", "Domo d'Ossola"),
            nowMs = 3_000L
        )
        assertTrue(seg1Decision is SttSegmentDecision.ContinueWithGrace)
        val graceFinal = accGrace.onGraceTimeoutExpired() as SttSegmentDecision.FinalizeHypotheses
        assertEquals(listOf("domo ossola", "Domodossola", "Domo d'Ossola"), graceFinal.hypotheses)

        val accNoMatch = MotoSttSegmentAccumulator(sessionStartMs = 1_000L)
        assertTrue(
            accNoMatch.onSegmentResults(
                listOf("domo ossola", "Domodossola"),
                nowMs = 3_000L
            ) is SttSegmentDecision.ContinueWithGrace
        )
        val errorDecision = accNoMatch.onError(
            errorCode = 7,
            isNoMatchOrTimeout = true
        )
        assertEquals(SttSegmentDecision.AwaitGrace, errorDecision)
        assertTrue(accNoMatch.isWithinGraceWindow)
        val errorFinal = accNoMatch.onGraceTimeoutExpired() as SttSegmentDecision.FinalizeHypotheses
        assertEquals(listOf("domo ossola", "Domodossola"), errorFinal.hypotheses)
    }

    @Test
    fun `acoustic events and blank partials leave fixed two second grace armed`() {
        val acc = MotoSttSegmentAccumulator(sessionStartMs = 0L)
        val grace = acc.onSegmentResults(listOf("Portami a Torino"), nowMs = 4_000L)
            as SttSegmentDecision.ContinueWithGrace
        assertEquals(2_000L, grace.graceTimeoutMs)
        repeat(5) {
            acc.onSpeechStarted()
            assertNull(acc.onPartialResult(null))
            assertNull(acc.onPartialResult(""))
            assertNull(acc.onPartialResult("   "))
            assertNull(acc.onPartialResult("..."))
            assertTrue(acc.isWithinGraceWindow)
        }
        assertNull(acc.onGraceDeadlineReached(5_999L))
        val final = acc.onGraceDeadlineReached(6_000L) as SttSegmentDecision.FinalizeHypotheses
        assertEquals(listOf("Portami a Torino"), final.hypotheses)
        assertTrue(acc.isSessionFinished)
        assertNull(acc.onGraceTimeoutExpired())
        assertNull(acc.onPartialResult("callback tardiva"))
    }

    @Test
    fun `empty final result does not replace grace deadline or consume a segment`() {
        val acc = MotoSttSegmentAccumulator(sessionStartMs = 0L)
        acc.onSegmentResults(listOf("Voglio un caffè"), nowMs = 3_000L)
        acc.onSpeechStarted()
        val decision = acc.onSegmentResults(listOf(" ", "..."), nowMs = 4_500L)
        assertEquals(SttSegmentDecision.AwaitGrace, decision)
        assertEquals(1, acc.segmentCount)
        assertTrue(acc.isWithinGraceWindow)
        val final = acc.onGraceTimeoutExpired() as SttSegmentDecision.FinalizeHypotheses
        assertEquals(listOf("Voglio un caffè"), final.hypotheses)
    }

    @Test
    fun `real final result without partial starts a fresh grace and keeps session cap`() {
        val acc = MotoSttSegmentAccumulator(sessionStartMs = 0L)
        acc.onSegmentResults(listOf("Portami a Cuneo"), nowMs = 12_500L)
        acc.onSpeechStarted()
        assertNull(acc.onGraceDeadlineReached(14_000L))
        val next = acc.onSegmentResults(listOf("no, ad Alba"), nowMs = 14_000L)
            as SttSegmentDecision.ContinueWithGrace
        assertEquals("Portami a Cuneo no, ad Alba", next.combinedDisplayTranscript)
        assertEquals(1_000L, next.graceTimeoutMs)
        assertTrue(acc.isWithinGraceWindow)
        assertNull(acc.onGraceDeadlineReached(14_999L))
        val final = acc.onGraceDeadlineReached(15_000L) as SttSegmentDecision.FinalizeHypotheses
        assertEquals(listOf("Portami a Cuneo no, ad Alba"), final.hypotheses)
    }

    @Test
    fun `handles NO_MATCH and SPEECH_TIMEOUT with empty vs populated buffer`() {
        val emptyAcc = MotoSttSegmentAccumulator(sessionStartMs = 0L)
        val emptyFail = emptyAcc.onError(errorCode = 6, isNoMatchOrTimeout = true)
        assertTrue(emptyFail is SttSegmentDecision.FailNoSpeech)
        assertEquals(6, (emptyFail as SttSegmentDecision.FailNoSpeech).errorCode)

        val populatedAcc = MotoSttSegmentAccumulator(sessionStartMs = 0L)
        assertTrue(
            populatedAcc.onSegmentResults(listOf("Portami a Torino"), nowMs = 3_000L)
                is SttSegmentDecision.ContinueWithGrace
        )
        assertEquals("Portami a Torino via Asti", populatedAcc.onPartialResult("via Asti"))
        val timeoutFinal = populatedAcc.onError(errorCode = 6, isNoMatchOrTimeout = true)
        assertTrue(timeoutFinal is SttSegmentDecision.FinalizeHypotheses)
        assertEquals(
            listOf("Portami a Torino via Asti"),
            (timeoutFinal as SttSegmentDecision.FinalizeHypotheses).hypotheses
        )
    }

    @Test
    fun `enforces max three segments and fifteen second total duration guardrails`() {
        val accSegments = MotoSttSegmentAccumulator(sessionStartMs = 0L)
        assertTrue(accSegments.onSegmentResults(listOf("Primo"), nowMs = 2_000L) is SttSegmentDecision.ContinueWithGrace)
        assertTrue(accSegments.onSegmentResults(listOf("secondo"), nowMs = 5_000L) is SttSegmentDecision.ContinueWithGrace)
        val third = accSegments.onSegmentResults(listOf("terzo"), nowMs = 8_000L)
        assertTrue(third is SttSegmentDecision.FinalizeHypotheses)
        assertEquals(listOf("Primo secondo terzo"), (third as SttSegmentDecision.FinalizeHypotheses).hypotheses)
        assertTrue(accSegments.isSessionFinished)

        val accTimeLimit = MotoSttSegmentAccumulator(sessionStartMs = 1_000L)
        val atDeadline = accTimeLimit.onSegmentResults(listOf("Giro ad anello"), nowMs = 16_000L)
        assertTrue(atDeadline is SttSegmentDecision.FinalizeHypotheses)
        assertEquals(listOf("Giro ad anello"), (atDeadline as SttSegmentDecision.FinalizeHypotheses).hypotheses)

        val accNoiseDeadline = MotoSttSegmentAccumulator(sessionStartMs = 0L)
        accNoiseDeadline.onSegmentResults(listOf("Un caffè"), nowMs = 4_000L)
        accNoiseDeadline.onPartialResult("a metà strada")
        val deadlineFinal = accNoiseDeadline.onSessionDeadlineExpired()
        assertTrue(deadlineFinal is SttSegmentDecision.FinalizeHypotheses)
        assertEquals(
            listOf("Un caffè a metà strada"),
            (deadlineFinal as SttSegmentDecision.FinalizeHypotheses).hypotheses
        )
    }
}
