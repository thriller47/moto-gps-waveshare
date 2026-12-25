package com.motogps.android.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Main-thread wrapper around Android [SpeechRecognizer] tuned for helmet/motorcycle speech:
 * - Buffers multiple continuous STT segments via [MotoSttSegmentAccumulator] so short pauses or
 *   reconsiderations (e.g. "Portami a Cuneo... no aspetta, andiamo ad Alba") are stitched
 *   together seamlessly without a manual Stop button.
 * - Starts a `2000 ms` grace window after each segment while transparently restarting recognition,
 *   cancelling the watchdog only on new text from STT, never on acoustic activity alone.
 *   Empty terminal results / NO_MATCH / SPEECH_TIMEOUT during grace leave its original deadline
 *   intact; auto-finalization does not wait for Android callbacks. Guardrails: 3 segments / 15 s.
 * - Preserves up to 3 unique STT hypotheses in legacy mode (`EXTRA_MAX_RESULTS = 5`) when a single segment is
 *   spoken and sets generous silence extras (`5000 ms` min / `2500 ms` complete / `2200 ms` partial).
 */
class MotoSpeechRecognizerHelper(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    var singleSegmentResult = false
        private set
    private var accumulator: MotoSttSegmentAccumulator? = null
    private var activeSessionToken: Long = 0L
    private var activeSegmentToken: Long = 0L
    private var activeLanguageTag: String = "it-IT"
    private var activeOnPartialTranscript: ((String) -> Unit)? = null
    private var activeOnHypotheses: ((List<String>) -> Unit)? = null
    private var activeOnError: ((Int, String) -> Unit)? = null
    private var graceRunnable: Runnable? = null
    private var sessionDeadlineRunnable: Runnable? = null
    private var restartSegmentRunnable: Runnable? = null

    fun isAvailable(): Boolean = isAvailable(appContext)

    fun startListening(
        languageTag: String = "it-IT",
        preserveSegmentAlternatives: Boolean = false,
        onPartialTranscript: (String) -> Unit,
        onHypotheses: (List<String>) -> Unit,
        onError: (errorCode: Int, message: String) -> Unit
    ) {
        runOnMain {
            resetSessionLocked()
            if (!isAvailable(appContext)) {
                onError(
                    SpeechRecognizer.ERROR_CLIENT,
                    "Riconoscimento vocale di sistema non disponibile."
                )
                return@runOnMain
            }

            val sessionToken = ++activeSessionToken
            val sessionAcc = MotoSttSegmentAccumulator(sessionStartMs = SystemClock.elapsedRealtime(),
                preserveSegmentAlternatives = preserveSegmentAlternatives)
            accumulator = sessionAcc
            activeLanguageTag = languageTag
            activeOnPartialTranscript = onPartialTranscript
            activeOnHypotheses = onHypotheses
            activeOnError = onError

            val deadlineTask = Runnable {
                if (sessionToken != activeSessionToken) return@Runnable
                handleSessionDeadlineLocked(sessionToken)
            }
            sessionDeadlineRunnable = deadlineTask
            mainHandler.postDelayed(deadlineTask, MotoSttSegmentAccumulator.MAX_SESSION_DURATION_MS)

            startSingleSegmentLocked(sessionToken)
        }
    }

    fun stopListening() {
        runOnMain {
            val sessionToken = activeSessionToken
            val currentAcc = accumulator
            if (currentAcc != null) {
                val manualDecision = currentAcc.onManualStop()
                if (manualDecision != null) {
                    handleDecisionLocked(
                        sessionToken = sessionToken,
                        decision = manualDecision,
                        rawErrorCode = SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    )
                    return@runOnMain
                }
            }
            runCatching { recognizer?.stopListening() }
        }
    }

    fun cancel() {
        runOnMain {
            resetSessionLocked()
        }
    }

    private fun startSingleSegmentLocked(sessionToken: Long) {
        if (sessionToken != activeSessionToken) return
        val currentAcc = accumulator ?: return
        if (currentAcc.isSessionFinished) return

        destroyRecognizerLocked()
        val segmentToken = ++activeSegmentToken

        val sr = try {
            SpeechRecognizer.createSpeechRecognizer(appContext)
        } catch (_: Exception) {
            val decision = currentAcc.onError(
                errorCode = SpeechRecognizer.ERROR_CLIENT,
                isNoMatchOrTimeout = false
            )
            handleDecisionLocked(sessionToken, decision, SpeechRecognizer.ERROR_CLIENT)
            return
        }
        recognizer = sr

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit

            override fun onBeginningOfSpeech() {
                if (sessionToken != activeSessionToken || segmentToken != activeSegmentToken) return
                // Acoustic activity is not a new word. Never cancel grace here.
                currentAcc.onSpeechStarted()
            }

            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                if (sessionToken != activeSessionToken || segmentToken != activeSegmentToken) return
                if (finalizeIfGraceExpiredLocked(sessionToken, SystemClock.elapsedRealtime())) return
                val partial = extractBestPartial(
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ) ?: return
                val combinedDisplay = currentAcc.onPartialResult(partial) ?: return
                // The accumulator accepted new meaningful text; only now disarm grace.
                cancelGraceTimerLocked()
                activeOnPartialTranscript?.invoke(combinedDisplay)
            }

            override fun onResults(results: Bundle?) {
                if (sessionToken != activeSessionToken || segmentToken != activeSegmentToken) return
                val receivedAtMs = SystemClock.elapsedRealtime()
                if (finalizeIfGraceExpiredLocked(sessionToken, receivedAtMs)) return
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val decision = currentAcc.onSegmentResults(matches, receivedAtMs)
                destroyRecognizerLocked()
                // Only a valid new segment replaces the old grace watchdog.
                handleDecisionLocked(sessionToken, decision, SpeechRecognizer.ERROR_NO_MATCH, receivedAtMs)
            }

            override fun onError(error: Int) {
                if (sessionToken != activeSessionToken || segmentToken != activeSegmentToken) return
                if (finalizeIfGraceExpiredLocked(sessionToken, SystemClock.elapsedRealtime())) return
                destroyRecognizerLocked()
                val isNoMatchOrTimeout = error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                val isFatalPermission = error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                val decision = currentAcc.onError(
                    errorCode = error,
                    isNoMatchOrTimeout = isNoMatchOrTimeout,
                    isFatalPermission = isFatalPermission
                )
                handleDecisionLocked(sessionToken, decision, error)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        try {
            sr.startListening(buildRecognizerIntent(activeLanguageTag))
        } catch (_: Exception) {
            destroyRecognizerLocked()
            val decision = currentAcc.onError(
                errorCode = SpeechRecognizer.ERROR_CLIENT,
                isNoMatchOrTimeout = false
            )
            handleDecisionLocked(sessionToken, decision, SpeechRecognizer.ERROR_CLIENT)
        }
    }

    private fun handleDecisionLocked(
        sessionToken: Long,
        decision: SttSegmentDecision,
        rawErrorCode: Int,
        receivedAtMs: Long = SystemClock.elapsedRealtime()
    ) {
        if (sessionToken != activeSessionToken) return
        when (decision) {
            SttSegmentDecision.AwaitGrace -> {
                // Recognition ended without words. Keep the existing watchdog;
                // do not start a fresh grace period or loop on empty segments.
            }

            is SttSegmentDecision.ContinueWithGrace -> {
                activeOnPartialTranscript?.invoke(decision.combinedDisplayTranscript)
                if (sessionToken != activeSessionToken) return
                cancelGraceTimerLocked()
                cancelRestartRunnableLocked()

                val graceTask = Runnable {
                    if (sessionToken != activeSessionToken) return@Runnable
                    val acc = accumulator ?: return@Runnable
                    val expiredDecision = acc.onGraceTimeoutExpired() ?: return@Runnable
                    handleDecisionLocked(
                        sessionToken = sessionToken,
                        decision = expiredDecision,
                        rawErrorCode = SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    )
                }
                graceRunnable = graceTask
                val remainingGraceMs = (receivedAtMs + decision.graceTimeoutMs -
                    SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                mainHandler.postDelayed(graceTask, remainingGraceMs)

                val restartTask = Runnable {
                    restartSegmentRunnable = null
                    startSingleSegmentLocked(sessionToken)
                }
                restartSegmentRunnable = restartTask
                mainHandler.post(restartTask)
            }

            is SttSegmentDecision.FinalizeHypotheses -> {
                singleSegmentResult = accumulator?.segmentCount == 1
                val callback = activeOnHypotheses
                val failure = activeOnError
                resetSessionLocked()
                if (decision.interrupted) {
                    failure?.invoke(rawErrorCode, "Dettatura interrotta. Ripeti il comando completo.")
                } else {
                    callback?.invoke(decision.hypotheses)
                }
            }

            is SttSegmentDecision.FailNoSpeech -> {
                val errorCallback = activeOnError
                val resolvedErrorCode = decision.errorCode.takeIf { it != 0 } ?: rawErrorCode
                val msg = mapError(resolvedErrorCode)
                resetSessionLocked()
                errorCallback?.invoke(resolvedErrorCode, msg)
            }
        }
    }

    private fun finalizeIfGraceExpiredLocked(sessionToken: Long, nowMs: Long): Boolean {
        if (sessionToken != activeSessionToken) return true
        val decision = accumulator?.onGraceDeadlineReached(nowMs) ?: return false
        handleDecisionLocked(sessionToken, decision, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        return true
    }

    private fun handleSessionDeadlineLocked(sessionToken: Long) {
        if (sessionToken != activeSessionToken) return
        val acc = accumulator ?: return
        cancelGraceTimerLocked()
        cancelRestartRunnableLocked()
        destroyRecognizerLocked()
        val decision = acc.onSessionDeadlineExpired()
        handleDecisionLocked(sessionToken, decision, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
    }

    private fun cancelGraceTimerLocked() {
        graceRunnable?.let { mainHandler.removeCallbacks(it) }
        graceRunnable = null
    }

    private fun cancelSessionDeadlineTimerLocked() {
        sessionDeadlineRunnable?.let { mainHandler.removeCallbacks(it) }
        sessionDeadlineRunnable = null
    }

    private fun cancelRestartRunnableLocked() {
        restartSegmentRunnable?.let { mainHandler.removeCallbacks(it) }
        restartSegmentRunnable = null
    }

    private fun resetSessionLocked() {
        activeSessionToken++
        activeSegmentToken++
        cancelGraceTimerLocked()
        cancelSessionDeadlineTimerLocked()
        cancelRestartRunnableLocked()
        destroyRecognizerLocked()
        accumulator = null
        activeOnPartialTranscript = null
        activeOnHypotheses = null
        activeOnError = null
    }

    private fun destroyRecognizerLocked() {
        val current = recognizer ?: return
        // Invalidate callbacks before cancel/destroy, including callbacks arriving
        // during the transition to the next segment or from a timed-out recognizer.
        activeSegmentToken++
        recognizer = null
        runCatching { current.cancel() }
        runCatching { current.destroy() }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        const val EXTRA_MAX_RESULTS_COUNT = 5
        const val MAX_FORWARDED_HYPOTHESES = MotoSttSegmentAccumulator.MAX_FORWARDED_HYPOTHESES
        const val MINIMUM_INPUT_LENGTH_MS = 5000L
        const val COMPLETE_SILENCE_LENGTH_MS = 2500L
        const val POSSIBLY_COMPLETE_SILENCE_LENGTH_MS = 2200L

        fun isAvailable(context: Context): Boolean =
            runCatching { SpeechRecognizer.isRecognitionAvailable(context.applicationContext) }
                .getOrDefault(false)

        fun buildRecognizerIntent(languageTag: String = "it-IT"): Intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, EXTRA_MAX_RESULTS_COUNT)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS,
                    MINIMUM_INPUT_LENGTH_MS
                )
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                    COMPLETE_SILENCE_LENGTH_MS
                )
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                    POSSIBLY_COMPLETE_SILENCE_LENGTH_MS
                )
            }

        fun extractBestPartial(matches: List<String>?): String? =
            MotoSttSegmentAccumulator.extractBestPartial(matches)

        fun extractTopUniqueHypotheses(
            matches: List<String>?,
            maxCount: Int = MAX_FORWARDED_HYPOTHESES
        ): List<String> = MotoSttSegmentAccumulator.extractTopUniqueHypotheses(matches, maxCount)

        private fun mapError(error: Int): String = when (error) {
            SpeechRecognizer.ERROR_AUDIO ->
                "Errore audio microfono durante la dettatura."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                "Permesso microfono negato. Abilita RECORD_AUDIO."
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                "Nessun comando vocale rilevato, riprova."
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_CLIENT ->
                "Dettatura di sistema non raggiungibile. Usa il comando testuale nella schermata diagnostica."
            else ->
                "Errore riconoscimento vocale (codice $error)."
        }
    }
}
