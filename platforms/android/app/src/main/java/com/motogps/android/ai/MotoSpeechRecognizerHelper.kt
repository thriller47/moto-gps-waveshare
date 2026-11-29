package com.motogps.android.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Main-thread wrapper around Android [SpeechRecognizer] tuned for helmet/motorcycle speech:
 * enables live partial transcripts (`EXTRA_PARTIAL_RESULTS`), collects up to 5 STT hypotheses
 * (`EXTRA_MAX_RESULTS = 5`), forwards up to the top 3 unique hypotheses to Gemma 4 E2B, and
 * uses generous silence timeouts (2200 ms complete / 2000 ms possibly-complete) to prevent
 * premature clipping on the road.
 */
class MotoSpeechRecognizerHelper(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var lastPartialTranscript: String = ""
    private var manualStopRequested: Boolean = false
    private var activeSessionToken: Long = 0L

    fun isAvailable(): Boolean = isAvailable(appContext)

    fun startListening(
        languageTag: String = "it-IT",
        onPartialTranscript: (String) -> Unit,
        onHypotheses: (List<String>) -> Unit,
        onError: (errorCode: Int, message: String, shouldFallbackToAudio: Boolean) -> Unit
    ) {
        runOnMain {
            destroyLocked()
            if (!isAvailable(appContext)) {
                onError(
                    SpeechRecognizer.ERROR_CLIENT,
                    "Riconoscimento vocale di sistema non disponibile.",
                    true
                )
                return@runOnMain
            }
            val sessionToken = ++activeSessionToken
            lastPartialTranscript = ""
            manualStopRequested = false

            val sr = try {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            } catch (_: Exception) {
                onError(
                    SpeechRecognizer.ERROR_CLIENT,
                    "Impossibile avviare il riconoscimento vocale di sistema.",
                    true
                )
                return@runOnMain
            }
            recognizer = sr

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onPartialResults(partialResults: Bundle?) {
                    if (sessionToken != activeSessionToken) return
                    val partial = extractBestPartial(
                        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ) ?: return
                    lastPartialTranscript = partial
                    onPartialTranscript(partial)
                }

                override fun onResults(results: Bundle?) {
                    if (sessionToken != activeSessionToken) return
                    val hypotheses = extractTopUniqueHypotheses(
                        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION),
                        maxCount = MAX_FORWARDED_HYPOTHESES
                    )
                    val fallbackPartial = lastPartialTranscript.trim().takeIf { it.isNotEmpty() }
                    destroyLocked()
                    when {
                        hypotheses.isNotEmpty() -> onHypotheses(hypotheses)
                        fallbackPartial != null -> onHypotheses(listOf(fallbackPartial))
                        else -> onError(
                            SpeechRecognizer.ERROR_NO_MATCH,
                            "Nessuna parola riconosciuta. Riprova parlando chiaramente.",
                            false
                        )
                    }
                }

                override fun onError(error: Int) {
                    if (sessionToken != activeSessionToken) return
                    val partial = lastPartialTranscript.trim().takeIf { it.isNotEmpty() }
                    val wasManualStop = manualStopRequested
                    destroyLocked()
                    if (partial != null &&
                        (wasManualStop ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                            error == SpeechRecognizer.ERROR_NO_MATCH)
                    ) {
                        onHypotheses(listOf(partial))
                        return
                    }
                    val (msg, fallbackToAudio) = mapError(error)
                    onError(error, msg, fallbackToAudio)
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            try {
                sr.startListening(buildRecognizerIntent(languageTag))
            } catch (_: Exception) {
                destroyLocked()
                onError(
                    SpeechRecognizer.ERROR_CLIENT,
                    "Avvio dettatura vocale non riuscito.",
                    true
                )
            }
        }
    }

    fun stopListening() {
        runOnMain {
            manualStopRequested = true
            runCatching { recognizer?.stopListening() }
        }
    }

    fun cancel() {
        runOnMain {
            activeSessionToken++
            lastPartialTranscript = ""
            manualStopRequested = false
            destroyLocked()
        }
    }

    private fun destroyLocked() {
        val current = recognizer ?: return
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
        const val MAX_FORWARDED_HYPOTHESES = 3
        const val COMPLETE_SILENCE_LENGTH_MS = 2200L
        const val POSSIBLY_COMPLETE_SILENCE_LENGTH_MS = 2000L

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
                    RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                    COMPLETE_SILENCE_LENGTH_MS
                )
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                    POSSIBLY_COMPLETE_SILENCE_LENGTH_MS
                )
            }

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

        /**
         * Formats one or more STT hypotheses compactly for Gemma 4 E2B, e.g.:
         * `Trascrizione: "domo ossola" | Alternative: "domodossola"` when alternatives exist.
         */
        fun formatSttPromptForGemma(hypotheses: List<String>): String {
            val cleaned = extractTopUniqueHypotheses(hypotheses, maxCount = MAX_FORWARDED_HYPOTHESES)
            if (cleaned.isEmpty()) return ""
            val primary = cleaned.first()
            if (cleaned.size == 1) return primary
            val alternatives = cleaned.drop(1).joinToString(", ") { "\"$it\"" }
            return "Trascrizione: \"$primary\" | Alternative: $alternatives"
        }

        private fun mapError(error: Int): Pair<String, Boolean> = when (error) {
            SpeechRecognizer.ERROR_AUDIO ->
                "Errore audio microfono durante la dettatura." to false
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                "Permesso microfono negato. Abilita RECORD_AUDIO." to false
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                "Nessun comando vocale rilevato, riprova." to false
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_CLIENT ->
                "Dettatura di sistema non raggiungibile, passo all'audio locale." to true
            else ->
                "Errore riconoscimento vocale (codice $error)." to true
        }
    }
}
