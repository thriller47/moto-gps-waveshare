package com.motogps.android.ai

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

enum class AiBackend(val label: String) {
    GPU("GPU"),
    CPU("CPU")
}

data class AiInitResult(
    val activeBackend: AiBackend,
    val usedCpuFallback: Boolean = false,
    val fallbackReason: String? = null,
    val initDurationMs: Long = 0L
)

sealed interface AiStreamEvent {
    data class Chunk(val textChunk: String, val elapsedMs: Long) : AiStreamEvent
    data class Completed(val elapsedMs: Long) : AiStreamEvent
}

/**
 * Thread-safe Android wrapper around Google AI Edge LiteRT-LM for Gemma 4 E2B.
 *
 * Every JNI operation (`initialize`, `createConversation`, `sendMessageAsync`,
 * `cancelProcess`, `close`) executes exclusively on a single dedicated thread
 * ([aiDispatcher]) backed by [Executors.newSingleThreadExecutor].
 * Keeps `audioBackend = Backend.CPU()` and `visionBackend = null` to limit RAM on 8 GB phones,
 * and resets [Conversation] before every text or audio request to avoid context/KV-cache growth.
 */
class MotoAiEngine(context: Context) {
    private val appContext = context.applicationContext

    private val aiExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "moto-ai-jni").apply { isDaemon = true }
    }
    private val aiDispatcher: CoroutineDispatcher = aiExecutor.asCoroutineDispatcher()

    @Volatile
    private var engine: Engine? = null

    @Volatile
    private var conversation: Conversation? = null

    @Volatile
    private var activeBackend: AiBackend? = null

    private val isGenerating = AtomicBoolean(false)
    private val isReleased = AtomicBoolean(false)

    @Volatile
    private var activeGenerationLatch: CountDownLatch? = null

    fun isInitialized(): Boolean =
        !isReleased.get() && engine?.isInitialized() == true

    fun currentBackend(): AiBackend? = activeBackend

    /**
     * Loads `gemma-4-E2B-it.litertlm` from `getExternalFilesDir("models")` on
     * [aiDispatcher], supporting [Backend.GPU] with optional fallback to [Backend.CPU].
     */
    suspend fun initialize(
        preferredBackend: AiBackend = AiBackend.GPU,
        allowCpuFallback: Boolean = true
    ): AiInitResult = withContext(aiDispatcher) {
        check(!isReleased.get()) { "Motore AI già rilasciato" }

        val modelFile = MotoAiModelStorage.finalModelFile(appContext)
            ?.takeIf { it.isFile && it.length() > 0L }
            ?: throw IllegalStateException("Modello AI non trovato su disco")

        closeNativeResourcesLocked()

        val startNs = System.nanoTime()
        val cachePath = appContext.cacheDir.absolutePath

        if (preferredBackend == AiBackend.GPU) {
            try {
                initializeBackendLocked(modelFile.absolutePath, cachePath, Backend.GPU())
                activeBackend = AiBackend.GPU
                val durationMs = (System.nanoTime() - startNs) / 1_000_000L
                return@withContext AiInitResult(
                    activeBackend = AiBackend.GPU,
                    usedCpuFallback = false,
                    initDurationMs = durationMs
                )
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (!allowCpuFallback) throw t
                Log.w(TAG, "GPU backend initialization failed; falling back to CPU", t)
                initializeBackendLocked(modelFile.absolutePath, cachePath, Backend.CPU())
                activeBackend = AiBackend.CPU
                val durationMs = (System.nanoTime() - startNs) / 1_000_000L
                return@withContext AiInitResult(
                    activeBackend = AiBackend.CPU,
                    usedCpuFallback = true,
                    fallbackReason = t.message ?: t::class.java.simpleName,
                    initDurationMs = durationMs
                )
            }
        } else {
            initializeBackendLocked(modelFile.absolutePath, cachePath, Backend.CPU())
            activeBackend = AiBackend.CPU
            val durationMs = (System.nanoTime() - startNs) / 1_000_000L
            return@withContext AiInitResult(
                activeBackend = AiBackend.CPU,
                usedCpuFallback = false,
                initDurationMs = durationMs
            )
        }
    }

    /**
     * Recreates a clean [Conversation] between independent routing prompts.
     */
    suspend fun resetConversation() = withContext(aiDispatcher) {
        check(!isReleased.get()) { "Motore AI già rilasciato" }
        val currentEngine = engine?.takeIf { it.isInitialized() }
            ?: throw IllegalStateException("Motore AI non inizializzato")
        resetConversationLocked(currentEngine)
    }

    fun askStream(prompt: String): Flow<String> =
        generateRouteJson(prompt).mapNotNull { (it as? AiStreamEvent.Chunk)?.textChunk }

    fun askAudioStream(wavBytes: ByteArray): Flow<String> =
        generateRouteJsonFromAudio(wavBytes).mapNotNull { (it as? AiStreamEvent.Chunk)?.textChunk }

    /**
     * Resets the [Conversation] and streams JSON chunks for a text prompt.
     */
    fun generateRouteJson(prompt: String): Flow<AiStreamEvent> {
        val trimmedPrompt = prompt.trim()
        require(trimmedPrompt.isNotEmpty()) { "Il prompt non può essere vuoto" }
        return streamRouteEvents(Contents.of(trimmedPrompt))
    }

    /**
     * Resets the [Conversation] and streams JSON chunks directly from a 16 kHz WAV audio buffer.
     */
    fun generateRouteJsonFromAudio(wavBytes: ByteArray): Flow<AiStreamEvent> {
        require(wavBytes.size > MotoAudioRecorder.WAV_HEADER_SIZE) {
            "Audio WAV non valido o troppo breve"
        }
        val contents = Contents.of(
            Content.AudioBytes(wavBytes),
            Content.Text(AUDIO_ROUTE_PROMPT)
        )
        return streamRouteEvents(contents)
    }

    /**
     * Level 2 exploratory Copilot call: sends a compact candidate summary (~150-200 tokens)
     * and collects strict JSON (`selectedDnaIds`, `copilotNote`) with a bounded timeout.
     */
    suspend fun generateCopilotSelection(
        compactCandidatesPrompt: String,
        timeoutMs: Long = 12_000L
    ): String = generateOneShot(
        systemInstruction = COPILOT_SYSTEM_PROMPT,
        userPrompt = compactCandidatesPrompt,
        timeoutMs = timeoutMs
    )

    /**
     * Generates a single concise Italian motorcycle weather briefing sentence from a
     * compact Open-Meteo summary string.
     */
    suspend fun generateWeatherBriefing(
        compactWeatherSummary: String,
        timeoutMs: Long = 10_000L
    ): String = generateOneShot(
        systemInstruction = WEATHER_BRIEFING_SYSTEM_PROMPT,
        userPrompt = compactWeatherSummary,
        timeoutMs = timeoutMs
    )

    private suspend fun generateOneShot(
        systemInstruction: String,
        userPrompt: String,
        timeoutMs: Long
    ): String {
        val trimmed = userPrompt.trim()
        require(trimmed.isNotEmpty()) { "Prompt vuoto" }
        val buffer = StringBuilder()
        withTimeout(timeoutMs) {
            streamRouteEvents(
                contents = Contents.of(trimmed),
                systemInstruction = systemInstruction
            ).collect { event ->
                if (event is AiStreamEvent.Chunk) {
                    buffer.append(event.textChunk)
                }
            }
        }
        return buffer.toString().trim()
    }

    private fun streamRouteEvents(
        contents: Contents,
        systemInstruction: String = SYSTEM_PROMPT
    ): Flow<AiStreamEvent> = callbackFlow {
        check(!isReleased.get()) { "Motore AI già rilasciato" }

        val startNs = System.nanoTime()
        val generationLatch = CountDownLatch(1)

        val startJob = try {
            launch(aiDispatcher) {
                if (isReleased.get()) {
                    generationLatch.countDown()
                    close(IllegalStateException("Motore AI già rilasciato"))
                    return@launch
                }
                val currentEngine = engine?.takeIf { it.isInitialized() }
                if (currentEngine == null) {
                    generationLatch.countDown()
                    close(IllegalStateException("Motore AI non inizializzato"))
                    return@launch
                }

                val conv = try {
                    // Reset conversation before every independent request to keep RAM bounded.
                    resetConversationLocked(currentEngine, systemInstruction)
                } catch (t: Throwable) {
                    generationLatch.countDown()
                    close(t)
                    return@launch
                }

                activeGenerationLatch = generationLatch
                isGenerating.set(true)

                val callback = object : MessageCallback {
                    override fun onMessage(message: Message) {
                        val textChunk = message.toString()
                        if (textChunk.isNotEmpty()) {
                            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                            trySend(AiStreamEvent.Chunk(textChunk, elapsedMs))
                        }
                    }

                    override fun onDone() {
                        isGenerating.set(false)
                        generationLatch.countDown()
                        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                        trySend(AiStreamEvent.Completed(elapsedMs))
                        close()
                    }

                    override fun onError(throwable: Throwable) {
                        isGenerating.set(false)
                        generationLatch.countDown()
                        close(throwable)
                    }
                }

                try {
                    conv.sendMessageAsync(contents, callback)
                } catch (t: Throwable) {
                    isGenerating.set(false)
                    generationLatch.countDown()
                    close(t)
                }
            }
        } catch (e: RejectedExecutionException) {
            generationLatch.countDown()
            close(e)
            null
        }

        awaitClose {
            startJob?.cancel()
            if (isGenerating.get()) {
                cancelGeneration()
            }
        }
    }

    /**
     * Requests cancellation of any ongoing inference on the dedicated JNI thread.
     */
    fun cancelGeneration() {
        if (isReleased.get() || !isGenerating.get()) return
        try {
            aiExecutor.execute {
                val conv = conversation
                if (conv != null && conv.isAlive && isGenerating.get()) {
                    runCatching { conv.cancelProcess() }
                }
            }
        } catch (_: RejectedExecutionException) {
            // Executor already shut down.
        }
    }

    /**
     * Releases native resources in strict order (`conversation`, then `engine`,
     * then `aiExecutor.shutdown()`) without depending on any external coroutine scope.
     */
    fun release() {
        if (!isReleased.compareAndSet(false, true)) return
        try {
            aiExecutor.execute {
                closeNativeResourcesLocked()
            }
        } catch (_: RejectedExecutionException) {
            // Executor already shut down.
        } finally {
            aiExecutor.shutdown()
        }
    }

    private fun initializeBackendLocked(
        modelPath: String,
        cachePath: String,
        backend: Backend
    ) {
        val engineConfig = EngineConfig(
            modelPath = modelPath,
            backend = backend,
            visionBackend = null,
            audioBackend = Backend.CPU(),
            cacheDir = cachePath
        )
        val newEngine = Engine(engineConfig)
        try {
            newEngine.initialize()
            val newConversation = newEngine.createConversation(buildConversationConfig())
            engine = newEngine
            conversation = newConversation
        } catch (t: Throwable) {
            if (newEngine.isInitialized()) {
                runCatching { newEngine.close() }
            }
            throw t
        }
    }

    private fun resetConversationLocked(
        currentEngine: Engine,
        systemInstruction: String = SYSTEM_PROMPT
    ): Conversation {
        closeConversationLocked()
        return currentEngine.createConversation(buildConversationConfig(systemInstruction)).also {
            conversation = it
        }
    }

    private fun buildConversationConfig(
        systemInstruction: String = SYSTEM_PROMPT
    ): ConversationConfig = ConversationConfig(
        systemInstruction = Contents.of(systemInstruction),
        samplerConfig = SamplerConfig(
            topK = 10,
            topP = 0.9,
            temperature = 0.2
        ),
        thinkingConfig = ThinkingConfig(
            enableThinking = false
        )
    )

    private fun closeNativeResourcesLocked() {
        closeConversationLocked()
        engine?.let { currentEngine ->
            if (currentEngine.isInitialized()) {
                runCatching { currentEngine.close() }
            }
        }
        engine = null
        activeBackend = null
    }

    private fun closeConversationLocked() {
        val conv = conversation
        if (conv != null && conv.isAlive) {
            if (isGenerating.get()) {
                runCatching { conv.cancelProcess() }
                runCatching { activeGenerationLatch?.await(1500, TimeUnit.MILLISECONDS) }
            }
            runCatching { conv.close() }
        }
        conversation = null
        isGenerating.set(false)
        activeGenerationLatch = null
    }

    companion object {
        private const val TAG = "MotoAiEngine"

        const val AUDIO_ROUTE_PROMPT =
            "Ascolta la richiesta vocale del motociclista ed estrai esclusivamente il JSON dei parametri Valhalla."

        const val COPILOT_SYSTEM_PROMPT = """You are a motorcycle route copilot selecting 1 or 2 DNA waypoints from provided candidates.
Respond ONLY with a single valid JSON object and nothing else. Do not use markdown code fences.
Required schema:
{"selectedDnaIds":["R1","T1"],"copilotNote":"Una breve frase motivazionale in italiano (max 15 parole)"}
Rules:
- "selectedDnaIds": array containing ONLY valid candidate IDs exactly as listed (prefer 1 road R* and optionally 1 tourist POI T*).
- "copilotNote": a single short motivational Italian sentence for the rider (max 15 words)."""

        const val WEATHER_BRIEFING_SYSTEM_PROMPT =
            "Sei un navigatore motociclistico esperto. Ricevi dati meteo compatti di partenza, metà giro, arrivo, temperatura minima, raffiche massime ed eventuale neve o nebbia. Rispondi con UNA SOLA frase breve e pratica in italiano sul meteo/vento/sicurezza e abbigliamento consigliato (max 22 parole, senza markdown)."

        const val SYSTEM_PROMPT = """You are a motorcycle route parser for Valhalla routing.
Respond ONLY with a single valid JSON object and nothing else. Do not wrap in markdown code fences, do not add explanations or extra text.
Required JSON schema:
{
  "destination": string or null,
  "waypoints": ["..."],
  "avoidHighways": boolean,
  "curvyLevel": "LOW" | "MEDIUM" | "HIGH",
  "isRoundTrip": boolean,
  "maxDurationMin": integer or null,
  "preferHairpins": boolean,
  "asphaltOnly": boolean,
  "touristCategories": ["..."],
  "avoidBadWeather": boolean
}
Rules:
- "destination": final target place, mountain pass, city, or address extracted from the user request, or null for a round trip without a specific destination.
- "waypoints": ordered JSON array of single-location strings in exact travel order (one place per element, NEVER combine multiple cities in the same string) for intermediate stops requested with "passando da", "via", "facendo tappa a", "toccando". Do NOT include the final "destination" inside "waypoints". "waypoints" can be non-empty even when "isRoundTrip" is true (with "destination": null). Use [] if there are no intermediate stops.
- "avoidHighways": true if the user wants scenic/secondary/curvy roads or explicitly avoids highways; false otherwise.
- "curvyLevel": "HIGH" for very twisty, mountain pass, or hairpin rides; "MEDIUM" for balanced scenic touring; "LOW" for fast or direct rides.
- "isRoundTrip": true if the user asks for a loop, circular tour, or returning to the start; false otherwise.
- "maxDurationMin": maximum riding duration in minutes if specified (convert hours to minutes), or null if unspecified.
- "preferHairpins": true if the user explicitly asks for hairpins ("tornanti"), switchbacks, or mountain climbs; false otherwise.
- "asphaltOnly": true by default to avoid unpaved/gravel roads; false only if the user explicitly asks for dirt/offroad/gravel ("sterrato", "offroad").
- "touristCategories": array of valid POI categories chosen strictly from ["belvedere","vetta","cascata","castello","lago","spiaggia","terme_naturali","rovine","archeologia","monumento","museo","parco","giardino","riserva","attrazione"]; use [] if none requested.
- "avoidBadWeather": true ONLY if the user explicitly asks to avoid rain, snow, ice, freezing cold, strong wind, fog, or bad weather, OR asks for good/sunny/dry weather ("dove non piove", "senza pioggia", "niente neve", "evita vento", "bel tempo", "sole"); false otherwise.
Examples:
Input: "Andiamo a Torino passando da Asti e Alba senza autostrada"
Output: {"destination":"Torino","waypoints":["Asti","Alba"],"avoidHighways":true,"curvyLevel":"MEDIUM","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false}
Input: "Giro circolare passando da Passo del Vivione"
Output: {"destination":null,"waypoints":["Passo del Vivione"],"avoidHighways":true,"curvyLevel":"HIGH","isRoundTrip":true,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false}
Input: "Giro ad anello di 2 ore con tanti tornanti e un belvedere"
Output: {"destination":null,"waypoints":[],"avoidHighways":true,"curvyLevel":"HIGH","isRoundTrip":true,"maxDurationMin":120,"preferHairpins":true,"asphaltOnly":true,"touristCategories":["belvedere"],"avoidBadWeather":false}
Input: "Giro di 2 ore dove non piove e senza vento forte"
Output: {"destination":null,"waypoints":[],"avoidHighways":true,"curvyLevel":"HIGH","isRoundTrip":true,"maxDurationMin":120,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":true}"""
    }
}
