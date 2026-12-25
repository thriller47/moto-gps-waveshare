package com.motogps.android.ai

import java.util.Locale

/**
 * Outcome emitted by [MotoSttSegmentAccumulator] after a speech segment, partial update,
 * grace timer expiration, total-session deadline, or recognizer error.
 */
sealed interface SttSegmentDecision {
    /**
     * Keeps the voice session open, displays [combinedDisplayTranscript], waits up to
     * [graceTimeoutMs] for continuation speech, and transparently restarts recognition.
     */
    data class ContinueWithGrace(
        val combinedDisplayTranscript: String,
        val graceTimeoutMs: Long
    ) : SttSegmentDecision

    /** A terminal callback without new words during grace: keep the original watchdog. */
    data object AwaitGrace : SttSegmentDecision

    /**
     * Completes listening and forwards [hypotheses] (multiple hypotheses when single-segment,
     * concatenated phrase when multi-segment in legacy mode) to NLU.
     */
    data class FinalizeHypotheses(
        val hypotheses: List<String>,
        val interrupted: Boolean = false
    ) : SttSegmentDecision

    /**
     * Completes listening with no usable speech collected so normal error/fallback handling runs.
     */
    data class FailNoSpeech(
        val errorCode: Int
    ) : SttSegmentDecision
}

/**
 * Pure Kotlin state machine managing continuous multi-segment Android STT buffering with an
 * automatic inter-segment grace window (`2000 ms`) and anti-loop guardrails (`max 3 segments`
 * or `15 s` total session duration). Zero Android framework dependencies for fast JVM testing.
 */
class MotoSttSegmentAccumulator(
    private var sessionStartMs: Long = 0L,
    val maxSegments: Int = MAX_SEGMENTS,
    val maxSessionDurationMs: Long = MAX_SESSION_DURATION_MS,
    val graceWindowMs: Long = GRACE_WINDOW_MS,
    private val preserveSegmentAlternatives: Boolean = false
) {
    private val segments = ArrayList<String>(maxSegments)
    private val alternativesBySegment = ArrayList<List<String>>(maxSegments)
    private var singleSegmentHypotheses: List<String> = emptyList()
    private var currentPartial: String = ""
    private var inGraceWindow: Boolean = false
    private var graceDeadlineMs: Long = 0L
    private var finalized: Boolean = false

    val accumulatedTranscript: String
        get() = segments.joinToString(" ")

    val combinedDisplayTranscript: String
        get() {
            val acc = accumulatedTranscript
            val partial = currentPartial
            return when {
                acc.isNotEmpty() && partial.isNotEmpty() -> "$acc $partial"
                acc.isNotEmpty() -> acc
                else -> partial
            }
        }

    val segmentCount: Int
        get() = segments.size

    val isWithinGraceWindow: Boolean
        get() = inGraceWindow

    val isSessionFinished: Boolean
        get() = finalized

    fun reset(nowMs: Long) {
        sessionStartMs = nowMs
        segments.clear()
        alternativesBySegment.clear()
        singleSegmentHypotheses = emptyList()
        currentPartial = ""
        inGraceWindow = false
        graceDeadlineMs = 0L
        finalized = false
    }

    fun remainingSessionMs(nowMs: Long): Long {
        val elapsedMs = (nowMs - sessionStartMs).coerceAtLeast(0L)
        return (maxSessionDurationMs - elapsedMs).coerceAtLeast(0L)
    }

    fun hasReachedTimeLimit(nowMs: Long): Boolean =
        (nowMs - sessionStartMs).coerceAtLeast(0L) >= maxSessionDurationMs

    /** Acoustic activity alone (wind, engine, traffic) never changes grace state. */
    fun onSpeechStarted() = Unit

    /**
     * Updates the live partial only on new, meaningful text. Empty, punctuation-only
     * and repeated hypotheses leave the watchdog untouched.
     */
    fun onPartialResult(partialText: String?): String? {
        if (finalized) return null
        val cleaned = partialText?.trim().orEmpty()
        if (!hasWords(cleaned) || normalizedPartial(cleaned) == normalizedPartial(currentPartial)) return null
        currentPartial = cleaned
        inGraceWindow = false
        return combinedDisplayTranscript
    }

    /**
     * Processes final matches (`onResults`) for the current STT segment at [nowMs].
     * Appends recognized speech and either enters the grace window or finalizes when
     * segment count / total duration guardrails are hit.
     */
    fun onSegmentResults(rawMatches: List<String>?, nowMs: Long): SttSegmentDecision {
        if (finalized) {
            return if (segments.isNotEmpty()) {
                SttSegmentDecision.FinalizeHypotheses(buildFinalHypotheses())
            } else {
                SttSegmentDecision.FailNoSpeech(errorCode = 0)
            }
        }
        val hypotheses = extractTopUniqueHypotheses(
            rawMatches?.filter { hasWords(it) },
            maxCount = if (preserveSegmentAlternatives) MAX_PER_SEGMENT else MAX_FORWARDED_HYPOTHESES
        )
        val fallbackPartial = currentPartial.takeIf { it.isNotEmpty() }
        currentPartial = ""

        val segmentText = hypotheses.firstOrNull() ?: fallbackPartial
        if (segmentText == null) {
            if (inGraceWindow) return SttSegmentDecision.AwaitGrace
            inGraceWindow = false
            finalized = true
            return if (segments.isNotEmpty()) {
                SttSegmentDecision.FinalizeHypotheses(buildFinalHypotheses())
            } else {
                SttSegmentDecision.FailNoSpeech(errorCode = 0)
            }
        }

        if (hypotheses.isEmpty()) {
            finalized = true
            inGraceWindow = false
            return SttSegmentDecision.FinalizeHypotheses(listOf(segmentText), interrupted = true)
        }
        val segmentHypotheses = hypotheses.ifEmpty { listOf(segmentText) }
        appendSegment(segmentText, segmentHypotheses)

        val remainingMs = remainingSessionMs(nowMs)
        if (segments.size >= maxSegments || remainingMs <= 0L) {
            inGraceWindow = false
            finalized = true
            return SttSegmentDecision.FinalizeHypotheses(buildFinalHypotheses(), interrupted = remainingMs <= 0L)
        }

        val graceTimeoutMs = minOf(graceWindowMs, remainingMs)
        graceDeadlineMs = nowMs + graceTimeoutMs
        inGraceWindow = true
        return SttSegmentDecision.ContinueWithGrace(
            combinedDisplayTranscript = accumulatedTranscript,
            graceTimeoutMs = graceTimeoutMs
        )
    }

    /**
     * Check the absolute monotonic deadline before accepting a recognizer callback,
     * even if Android's main looper has not yet dispatched the watchdog.
     */
    fun onGraceDeadlineReached(nowMs: Long): SttSegmentDecision? =
        if (inGraceWindow && nowMs >= graceDeadlineMs) onGraceTimeoutExpired() else null

    /**
     * Finalizes the accumulated speech when the inter-segment grace timer expires without new speech.
     * Returns `null` if the grace window was already cancelled or the session already finished.
     */
    fun onGraceTimeoutExpired(): SttSegmentDecision? {
        if (finalized || !inGraceWindow) return null
        inGraceWindow = false
        finalized = true
        commitPartialIfPresent()
        return if (segments.isNotEmpty()) {
            SttSegmentDecision.FinalizeHypotheses(buildFinalHypotheses())
        } else {
            SttSegmentDecision.FailNoSpeech(errorCode = 0)
        }
    }

    /**
     * Anti-loop total-session timeout (`15 s`): closes listening and finalizes whatever
     * accumulated transcript / active partial was captured so far.
     */
    fun onSessionDeadlineExpired(): SttSegmentDecision {
        if (finalized) {
            return if (segments.isNotEmpty()) {
                SttSegmentDecision.FinalizeHypotheses(buildFinalHypotheses(), interrupted = true)
            } else {
                SttSegmentDecision.FailNoSpeech(errorCode = 0)
            }
        }
        inGraceWindow = false
        finalized = true
        commitPartialIfPresent()
        return if (segments.isNotEmpty()) {
            SttSegmentDecision.FinalizeHypotheses(buildFinalHypotheses(), interrupted = true)
        } else {
            SttSegmentDecision.FailNoSpeech(errorCode = 0)
        }
    }

    /**
     * Handles recognizer errors during initial listening or transparent segment restart:
     * - A no-match/timeout during grace without new words leaves the original watchdog armed.
     * - Otherwise, preserve buffered speech (or a partial on timeout/no-match) on termination.
     * - When no speech was captured, returns [SttSegmentDecision.FailNoSpeech].
     */
    fun onError(
        errorCode: Int,
        isNoMatchOrTimeout: Boolean,
        isFatalPermission: Boolean = false
    ): SttSegmentDecision {
        if (finalized) {
            return if (segments.isNotEmpty()) {
                SttSegmentDecision.FinalizeHypotheses(buildFinalHypotheses(), interrupted = true)
            } else {
                SttSegmentDecision.FailNoSpeech(errorCode)
            }
        }
        if (inGraceWindow && isNoMatchOrTimeout && !isFatalPermission) {
            return SttSegmentDecision.AwaitGrace
        }
        inGraceWindow = false
        val hasCommittedSegments = segments.isNotEmpty()
        val hasPartial = currentPartial.isNotEmpty()
        if ((hasCommittedSegments && !isFatalPermission) ||
            (isNoMatchOrTimeout && (hasCommittedSegments || hasPartial))
        ) {
            commitPartialIfPresent()
            finalized = true
            return SttSegmentDecision.FinalizeHypotheses(buildFinalHypotheses(), interrupted = true)
        }
        finalized = true
        return SttSegmentDecision.FailNoSpeech(errorCode)
    }

    /**
     * Handles explicit send/stop requests (`onStopAndSendVoice`). If any accumulated segment
     * or partial transcript already exists, finalizes immediately; otherwise returns `null` so
     * the caller can invoke `SpeechRecognizer.stopListening()`.
     */
    fun onManualStop(): SttSegmentDecision? {
        if (finalized) {
            return if (segments.isNotEmpty()) {
                SttSegmentDecision.FinalizeHypotheses(buildFinalHypotheses())
            } else {
                null
            }
        }
        if (segments.isEmpty() && currentPartial.isEmpty()) {
            return null
        }
        inGraceWindow = false
        finalized = true
        commitPartialIfPresent()
        return SttSegmentDecision.FinalizeHypotheses(buildFinalHypotheses())
    }

    private fun hasWords(text: String): Boolean = text.any { it.isLetterOrDigit() }

    private fun normalizedPartial(text: String): String =
        text.trim().lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ")

    private fun appendSegment(primary: String, multiHypotheses: List<String>) {
        segments.add(primary)
        if (preserveSegmentAlternatives) alternativesBySegment.add(multiHypotheses)
        singleSegmentHypotheses = if (segments.size == 1 && multiHypotheses.isNotEmpty()) {
            multiHypotheses
        } else {
            emptyList()
        }
    }

    private fun commitPartialIfPresent() {
        val partial = currentPartial
        currentPartial = ""
        if (partial.isNotEmpty()) {
            appendSegment(partial, listOf(partial))
        }
    }

    private fun buildFinalHypotheses(): List<String> =
        if (preserveSegmentAlternatives) {
            // Exactly one segment differs from the primary; no Cartesian product.
            val candidates = mutableListOf(accumulatedTranscript)
            alternativesBySegment.forEachIndexed { index, alternatives ->
                alternatives.drop(1).forEach { alternative ->
                    candidates.add(segments.mapIndexed { i, primary -> if (i == index) alternative else primary }.joinToString(" "))
                }
            }
            extractTopUniqueHypotheses(candidates, MAX_C7_HYPOTHESES)
        } else if (segments.size == 1 && singleSegmentHypotheses.isNotEmpty()) {
            singleSegmentHypotheses
        } else {
            listOf(accumulatedTranscript)
        }

    companion object {
        const val MAX_SEGMENTS = 3
        const val MAX_SESSION_DURATION_MS = 15_000L
        const val MAX_SESSION_DURATION_SECONDS = 15
        const val GRACE_WINDOW_MS = 2_000L
        const val MAX_FORWARDED_HYPOTHESES = 3
        const val MAX_PER_SEGMENT = 5
        const val MAX_C7_HYPOTHESES = 1 + MAX_SEGMENTS * (MAX_PER_SEGMENT - 1)

        fun extractBestPartial(matches: List<String>?): String? =
            matches?.firstOrNull { it.isNotBlank() }?.trim()

        /**
         * Collects up to [maxCount] distinct non-blank STT hypotheses from `RESULTS_RECOGNITION`,
         * preserving original casing/ordering while deduplicating case-insensitively.
         */
        fun extractTopUniqueHypotheses(
            matches: List<String>?,
            maxCount: Int = MAX_FORWARDED_HYPOTHESES
        ): List<String> {
            if (matches.isNullOrEmpty() || maxCount <= 0) return emptyList()
            val seen = HashSet<String>(maxCount)
            val unique = ArrayList<String>(maxCount)
            for (raw in matches) {
                val cleaned = raw.trim()
                if (cleaned.isEmpty()) continue
                val key = cleaned.lowercase(Locale.ROOT)
                if (seen.add(key)) {
                    unique.add(cleaned)
                    if (unique.size >= maxCount) break
                }
            }
            return unique
        }

    }
}
