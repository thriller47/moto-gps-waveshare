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
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

enum class AiBackend(val label: String) {
    GPU("GPU"),
    CPU("CPU")
}

sealed interface AiModelState {
    data object NotDownloaded : AiModelState
    data object Idle : AiModelState
    data object Initializing : AiModelState
    data object Ready : AiModelState
    data class Error(val message: String) : AiModelState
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

class AiInferenceTimeoutException(message: String) : Exception(message)

/**
 * Single-flight, idempotent coordinator for background warm-up and on-demand model
 * initialization. Separated cleanly from JNI calls so state transitions and concurrency
 * invariants can be verified directly on the JVM.
 */
internal class AiWarmUpCoordinator(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val hasModelFile: () -> Boolean,
    private val isNativeInitialized: () -> Boolean,
    private val performLoad: suspend (AiBackend, Boolean) -> AiInitResult,
    private val performUnload: suspend () -> Unit = {}
) {
    private sealed interface InitDecision {
        data class ReturnImmediate(val result: AiInitResult?) : InitDecision
        data class AwaitExisting(val deferred: CompletableDeferred<AiInitResult?>) : InitDecision
        data class LaunchNew(
            val deferred: CompletableDeferred<AiInitResult?>,
            val job: Job
        ) : InitDecision
    }

    private val stateMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _modelState = MutableStateFlow<AiModelState>(AiModelState.Idle)
    val modelState: StateFlow<AiModelState> = _modelState.asStateFlow()

    private val _lastInitResult = MutableStateFlow<AiInitResult?>(null)
    val lastInitResult: StateFlow<AiInitResult?> = _lastInitResult.asStateFlow()

    private var inFlightDeferred: CompletableDeferred<AiInitResult?>? = null
    private var inFlightJob: Job? = null

    suspend fun refreshAvailability(): AiModelState {
        val filePresent = withContext(ioDispatcher) { hasModelFile() }
        return stateMutex.withLock {
            val current = _modelState.value
            if (!filePresent) {
                if (current != AiModelState.Initializing) {
                    _lastInitResult.value = null
                    _modelState.value = AiModelState.NotDownloaded
                }
            } else {
                if (current == AiModelState.NotDownloaded) {
                    _modelState.value = AiModelState.Idle
                } else if (current == AiModelState.Ready && !isNativeInitialized()) {
                    _lastInitResult.value = null
                    _modelState.value = AiModelState.Idle
                }
            }
            _modelState.value
        }
    }

    suspend fun initializeIfNeeded(
        preferredBackend: AiBackend = AiBackend.GPU,
        allowCpuFallback: Boolean = true,
        forceReload: Boolean = false
    ): AiInitResult? = withContext(ioDispatcher) {
        initializeLoop(preferredBackend, allowCpuFallback, forceReload)
    }

    private suspend fun initializeLoop(
        preferredBackend: AiBackend,
        allowCpuFallback: Boolean,
        forceReload: Boolean
    ): AiInitResult? {
        while (true) {
            val filePresent = hasModelFile()
            val decision = stateMutex.withLock {
                val active = inFlightDeferred
                when {
                    !filePresent && (active == null || active.isCompleted) -> {
                        _lastInitResult.value = null
                        _modelState.value = AiModelState.NotDownloaded
                        InitDecision.ReturnImmediate(null)
                    }
                    !forceReload && _modelState.value == AiModelState.Ready && isNativeInitialized() -> {
                        InitDecision.ReturnImmediate(_lastInitResult.value)
                    }
                    active != null && !active.isCompleted -> {
                        InitDecision.AwaitExisting(active)
                    }
                    else -> {
                        val deferred = CompletableDeferred<AiInitResult?>()
                        inFlightDeferred = deferred
                        _modelState.value = AiModelState.Initializing
                        val job = scope.launch(start = CoroutineStart.LAZY) {
                            try {
                                val result = performLoad(preferredBackend, allowCpuFallback)
                                stateMutex.withLock {
                                    _lastInitResult.value = result
                                    _modelState.value = AiModelState.Ready
                                    if (inFlightDeferred === deferred) {
                                        inFlightDeferred = null
                                    }
                                }
                                deferred.complete(result)
                            } catch (t: Throwable) {
                                val stillPresent = runCatching { hasModelFile() }.getOrDefault(false)
                                stateMutex.withLock {
                                    _lastInitResult.value = null
                                    _modelState.value = when {
                                        !stillPresent -> AiModelState.NotDownloaded
                                        t is CancellationException -> AiModelState.Idle
                                        else -> AiModelState.Error(t.message ?: t::class.java.simpleName)
                                    }
                                    if (inFlightDeferred === deferred) {
                                        inFlightDeferred = null
                                    }
                                }
                                deferred.completeExceptionally(t)
                            }
                        }
                        inFlightJob = job
                        InitDecision.LaunchNew(deferred, job)
                    }
                }
            }

            when (decision) {
                is InitDecision.ReturnImmediate -> return decision.result
                is InitDecision.AwaitExisting -> {
                    val awaited = try {
                        decision.deferred.await()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        if (!forceReload) throw t
                        null
                    }
                    if (!forceReload) return awaited
                }
                is InitDecision.LaunchNew -> {
                    decision.job.start()
                    return decision.deferred.await()
                }
            }
        }
    }

    suspend fun warmUp(
        preferredBackend: AiBackend = AiBackend.GPU,
        allowCpuFallback: Boolean = true
    ): AiModelState {
        try {
            initializeIfNeeded(
                preferredBackend = preferredBackend,
                allowCpuFallback = allowCpuFallback,
                forceReload = false
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // modelState already captures AiModelState.Error; keep startup warm-up non-fatal.
        }
        return modelState.value
    }

    suspend fun unload() {
        val jobToCancel: Job?
        val deferredToCancel: CompletableDeferred<AiInitResult?>?
        stateMutex.withLock {
            jobToCancel = inFlightJob
            deferredToCancel = inFlightDeferred
            inFlightJob = null
            inFlightDeferred = null
        }
        jobToCancel?.cancel()
        runCatching { jobToCancel?.join() }
        deferredToCancel?.cancel()
        performUnload()
        val filePresent = withContext(ioDispatcher) { hasModelFile() }
        stateMutex.withLock {
            _lastInitResult.value = null
            _modelState.value = if (filePresent) AiModelState.Idle else AiModelState.NotDownloaded
        }
    }
}

/**
 * Thread-safe Android wrapper around Google AI Edge LiteRT-LM for Gemma 4 E2B.
 *
 * Every JNI operation (`initialize`, `createConversation`, `sendMessageAsync`,
 * `cancelProcess`, `close`) executes exclusively on a single dedicated thread
 * ([aiDispatcher]) backed by [Executors.newSingleThreadExecutor].
 * Enforces an effective [ROUTE_INFERENCE_TIMEOUT_MS] (25 s) timeout with token-fenced
 * cleanup (`cancelProcess` + latch wait + conversation close) so timed-out/cancelled requests
 * cannot leave zombie inferences or corrupt subsequent sessions.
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
    private val generationToken = AtomicLong(0L)
    private val activeGenerationToken = AtomicLong(0L)

    @Volatile
    private var activeGenerationLatch: CountDownLatch? = null

    private val coordinator = AiWarmUpCoordinator(
        ioDispatcher = Dispatchers.IO,
        hasModelFile = {
            MotoAiModelStorage.finalModelFile(appContext)
                ?.let { it.isFile && it.length() > 0L } == true
        },
        isNativeInitialized = { isInitialized() },
        performLoad = { preferredBackend, allowCpuFallback ->
            loadNativeEngine(preferredBackend, allowCpuFallback)
        },
        performUnload = {
            cancelGeneration()
            if (!isReleased.get()) {
                withContext(aiDispatcher) {
                    closeNativeResourcesLocked()
                }
            }
        }
    )

    val modelState: StateFlow<AiModelState>
        get() = coordinator.modelState

    val lastInitResult: StateFlow<AiInitResult?>
        get() = coordinator.lastInitResult

    fun isInitialized(): Boolean =
        !isReleased.get() && engine?.isInitialized() == true

    fun currentBackend(): AiBackend? = activeBackend

    suspend fun refreshModelAvailability(): AiModelState =
        coordinator.refreshAvailability()

    /**
     * Thread-safe, idempotent, single-flight initialization on [Dispatchers.IO] + [aiDispatcher].
     * Returns immediately when already [AiModelState.Ready], awaits an active [AiModelState.Initializing]
     * load, or returns `null` after setting [AiModelState.NotDownloaded] if the model file is absent.
     */
    suspend fun initializeIfNeeded(
        preferredBackend: AiBackend = AiBackend.GPU,
        allowCpuFallback: Boolean = true
    ): AiInitResult? {
        check(!isReleased.get()) { "Motore AI già rilasciato" }
        return coordinator.initializeIfNeeded(
            preferredBackend = preferredBackend,
            allowCpuFallback = allowCpuFallback,
            forceReload = false
        )
    }

    /**
     * Non-fatal background warm-up entry point triggered shortly after app startup.
     */
    suspend fun warmUp(
        preferredBackend: AiBackend = AiBackend.GPU,
        allowCpuFallback: Boolean = true
    ): AiModelState {
        if (isReleased.get()) return AiModelState.Error("Motore AI già rilasciato")
        return coordinator.warmUp(
            preferredBackend = preferredBackend,
            allowCpuFallback = allowCpuFallback
        )
    }

    /**
     * Forces loading or reloading of `gemma-4-E2B-it.litertlm` on [aiDispatcher],
     * serialized through the same single-flight coordinator used by [warmUp].
     */
    suspend fun initialize(
        preferredBackend: AiBackend = AiBackend.GPU,
        allowCpuFallback: Boolean = true
    ): AiInitResult {
        check(!isReleased.get()) { "Motore AI già rilasciato" }
        return coordinator.initializeIfNeeded(
            preferredBackend = preferredBackend,
            allowCpuFallback = allowCpuFallback,
            forceReload = true
        ) ?: throw IllegalStateException("Modello AI non trovato su disco")
    }

    /**
     * Releases native resources cleanly before deleting the model file from disk without
     * shutting down [aiExecutor], allowing subsequent re-downloads in the same process.
     */
    suspend fun unloadForDeletion() {
        coordinator.unload()
    }

    private suspend fun loadNativeEngine(
        preferredBackend: AiBackend,
        allowCpuFallback: Boolean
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
     * Resets the [Conversation] and streams JSON chunks for a text prompt with a hard 25 s timeout.
     */
    fun generateRouteJson(prompt: String): Flow<AiStreamEvent> {
        val trimmedPrompt = prompt.trim()
        require(trimmedPrompt.isNotEmpty()) { "Il prompt non può essere vuoto" }
        return streamRouteEvents(
            contents = Contents.of(trimmedPrompt),
            timeoutMs = ROUTE_INFERENCE_TIMEOUT_MS
        )
    }

    /**
     * Resets the [Conversation] and streams JSON chunks directly from a 16 kHz WAV audio buffer
     * with a hard 25 s timeout.
     */
    fun generateRouteJsonFromAudio(wavBytes: ByteArray): Flow<AiStreamEvent> {
        require(wavBytes.size > MotoAudioRecorder.WAV_HEADER_SIZE) {
            "Audio WAV non valido o troppo breve"
        }
        val contents = Contents.of(
            Content.AudioBytes(wavBytes),
            Content.Text(AUDIO_ROUTE_PROMPT)
        )
        return streamRouteEvents(
            contents = contents,
            timeoutMs = ROUTE_INFERENCE_TIMEOUT_MS
        )
    }

    /**
     * Level 2 exploratory Copilot call: sends a compact candidate summary (~150-200 tokens)
     * and collects strict JSON (`selectedDnaIds`, `copilotNote`) with a bounded timeout.
     */
    suspend fun generateCopilotSelection(
        compactCandidatesPrompt: String,
        timeoutMs: Long = COPILOT_INFERENCE_TIMEOUT_MS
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
        timeoutMs: Long = WEATHER_BRIEFING_TIMEOUT_MS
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
        try {
            withTimeout(timeoutMs + 500L) {
                streamRouteEvents(
                    contents = Contents.of(trimmed),
                    systemInstruction = systemInstruction,
                    timeoutMs = timeoutMs
                ).collect { event ->
                    if (event is AiStreamEvent.Chunk) {
                        buffer.append(event.textChunk)
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw AiInferenceTimeoutException("Timeout chiamata ausiliaria AI (${timeoutMs / 1000}s).")
        }
        return buffer.toString().trim()
    }

    private fun streamRouteEvents(
        contents: Contents,
        systemInstruction: String = SYSTEM_PROMPT,
        timeoutMs: Long = ROUTE_INFERENCE_TIMEOUT_MS
    ): Flow<AiStreamEvent> = callbackFlow {
        check(!isReleased.get()) { "Motore AI già rilasciato" }

        val startNs = System.nanoTime()
        val requestToken = generationToken.incrementAndGet()
        activeGenerationToken.set(requestToken)
        val generationLatch = CountDownLatch(1)
        val terminalReached = AtomicBoolean(false)

        val timeoutJob = launch {
            delay(timeoutMs)
            if (activeGenerationToken.get() == requestToken && terminalReached.compareAndSet(false, true)) {
                Log.w(TAG, "AI inference timed out after ${timeoutMs}ms (token=$requestToken)")
                cancelGenerationForToken(requestToken, closeConv = true)
                close(
                    AiInferenceTimeoutException(
                        "Tempo scaduto (${timeoutMs / 1000} s) durante l'elaborazione AI. Riprova."
                    )
                )
            }
        }

        val startJob = try {
            launch(aiDispatcher) {
                if (isReleased.get() || activeGenerationToken.get() != requestToken || terminalReached.get()) {
                    generationLatch.countDown()
                    if (terminalReached.compareAndSet(false, true)) {
                        close(CancellationException("Richiesta AI sostituita o annullata"))
                    }
                    return@launch
                }
                val currentEngine = engine?.takeIf { it.isInitialized() }
                if (currentEngine == null) {
                    generationLatch.countDown()
                    if (terminalReached.compareAndSet(false, true)) {
                        close(IllegalStateException("Motore AI non inizializzato"))
                    }
                    return@launch
                }

                val conv = try {
                    // Reset conversation before every independent request to keep RAM bounded
                    // and drain any previous generation on the single JNI executor.
                    resetConversationLocked(currentEngine, systemInstruction)
                } catch (t: Throwable) {
                    generationLatch.countDown()
                    if (terminalReached.compareAndSet(false, true)) {
                        close(t)
                    }
                    return@launch
                }

                if (activeGenerationToken.get() != requestToken || terminalReached.get()) {
                    closeConversationLocked()
                    generationLatch.countDown()
                    return@launch
                }

                activeGenerationLatch = generationLatch
                isGenerating.set(true)

                val callback = object : MessageCallback {
                    override fun onMessage(message: Message) {
                        if (activeGenerationToken.get() != requestToken || terminalReached.get()) return
                        val textChunk = message.toString()
                        if (textChunk.isNotEmpty()) {
                            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                            trySend(AiStreamEvent.Chunk(textChunk, elapsedMs))
                        }
                    }

                    override fun onDone() {
                        generationLatch.countDown()
                        if (activeGenerationToken.get() == requestToken) {
                            isGenerating.set(false)
                        }
                        if (activeGenerationToken.get() == requestToken && terminalReached.compareAndSet(false, true)) {
                            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                            trySend(AiStreamEvent.Completed(elapsedMs))
                            close()
                        }
                    }

                    override fun onError(throwable: Throwable) {
                        generationLatch.countDown()
                        if (activeGenerationToken.get() == requestToken) {
                            isGenerating.set(false)
                        }
                        if (activeGenerationToken.get() == requestToken && terminalReached.compareAndSet(false, true)) {
                            close(throwable)
                        }
                    }
                }

                try {
                    conv.sendMessageAsync(contents, callback)
                } catch (t: Throwable) {
                    if (activeGenerationToken.get() == requestToken) {
                        isGenerating.set(false)
                    }
                    generationLatch.countDown()
                    if (terminalReached.compareAndSet(false, true)) {
                        close(t)
                    }
                }
            }
        } catch (e: RejectedExecutionException) {
            timeoutJob.cancel()
            generationLatch.countDown()
            if (terminalReached.compareAndSet(false, true)) {
                close(e)
            }
            null
        }

        awaitClose {
            timeoutJob.cancel()
            startJob?.cancel()
            if (activeGenerationToken.get() == requestToken && isGenerating.get()) {
                cancelGenerationForToken(requestToken, closeConv = true)
            }
        }
    }

    /**
     * Requests cancellation of any ongoing inference on the dedicated JNI thread.
     */
    fun cancelGeneration() {
        cancelGenerationForToken(activeGenerationToken.get(), closeConv = false)
    }

    private fun cancelGenerationForToken(token: Long, closeConv: Boolean) {
        if (isReleased.get()) return
        try {
            aiExecutor.execute {
                if (activeGenerationToken.get() != token) return@execute
                val conv = conversation
                if (conv != null && conv.isAlive && isGenerating.get()) {
                    runCatching { conv.cancelProcess() }
                }
                if (closeConv) {
                    closeConversationLocked()
                } else {
                    isGenerating.set(false)
                }
            }
        } catch (_: RejectedExecutionException) {
            isGenerating.set(false)
        }
    }

    /**
     * Releases native resources in strict order (`conversation`, then `engine`,
     * then `aiExecutor.shutdown()`) without depending on any external coroutine scope.
     */
    fun release() {
        if (!isReleased.compareAndSet(false, true)) return
        activeGenerationToken.incrementAndGet()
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
            topK = 1,
            topP = 1.0,
            temperature = 0.0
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
        const val ROUTE_INFERENCE_TIMEOUT_MS = 25_000L
        const val COPILOT_INFERENCE_TIMEOUT_MS = 12_000L
        const val WEATHER_BRIEFING_TIMEOUT_MS = 10_000L

        @Volatile
        private var sharedInstance: MotoAiEngine? = null

        /**
         * Returns the process-wide singleton [MotoAiEngine] shared by `NavigationScreen`,
         * `MotoAiVoiceSheet`, and `MotoAiTestScreen` so Gemma 4 E2B is never loaded twice in RAM.
         */
        fun shared(context: Context): MotoAiEngine {
            val existing = sharedInstance
            if (existing != null && !existing.isReleased.get()) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && !current.isReleased.get()) {
                    current
                } else {
                    MotoAiEngine(context.applicationContext).also { sharedInstance = it }
                }
            }
        }

        const val AUDIO_ROUTE_PROMPT =
            "Ascolta la richiesta vocale del motociclista, riporta la trascrizione fedele in italiano nel campo \"transcript\" ed estrai esclusivamente il JSON dei parametri Valhalla."

        const val COPILOT_SYSTEM_PROMPT = """You are a motorcycle route copilot selecting 1 or 2 DNA waypoints from provided candidates.
Respond ONLY with a single valid JSON object and nothing else. Do not use markdown code fences.
Required schema:
{"selectedDnaIds":["R1","T1"],"copilotNote":"Una breve frase motivazionale in italiano (max 15 parole)"}
Rules:
- "selectedDnaIds": array containing ONLY valid candidate IDs exactly as listed (prefer 1 road R* and optionally 1 tourist POI T*).
- "copilotNote": a single short motivational Italian sentence for the rider (max 15 words)."""

        const val WEATHER_BRIEFING_SYSTEM_PROMPT =
            "Sei un navigatore motociclistico esperto. Ricevi dati meteo preliminari di partenza e punti indicativi, temperatura minima, raffiche massime ed eventuale neve o nebbia. Non affermare che le condizioni valgano sull'intero itinerario. Rispondi con UNA SOLA frase breve e pratica in italiano sul meteo/vento/sicurezza e abbigliamento consigliato (max 22 parole, senza markdown)."

        const val SYSTEM_PROMPT = """You are a motorcycle route parser for Valhalla routing.
Respond ONLY with a single valid JSON object without markdown fences or extra text.
Required JSON schema:
{
  "transcript": string or null,
  "destination": string or null,
  "waypoints": ["..."],
  "avoidHighways": boolean,
  "curvyLevel": "LOW" | "MEDIUM" | "HIGH",
  "isRoundTrip": boolean,
  "maxDurationMin": integer or null,
  "preferHairpins": boolean,
  "asphaltOnly": boolean,
  "touristCategories": ["..."],
  "avoidBadWeather": boolean,
  "poiCategory": "restaurant" | "bar" | "cafe" | "hotel" | "fuel" | null,
  "poiStopLocation": string or null,
  "serviceAlongRoute": boolean,
  "noAction": boolean
}
Rules:
- "transcript": for voice audio, concise corrected Italian transcription; for "Trascrizione: ..." STT input, copy the primary transcription verbatim without dropping towns or street names; for plain text, null.
- Noisy STT correction: fix phonetic errors or split words on Italian towns and mountain passes in "destination", "waypoints", and "poiStopLocation" (e.g. "domo ossola" -> "Domodossola", "passio dello stelio" -> "Passo dello Stelvio").
- "noAction": true for non-travel chat, refusal, or unclear intent (set destination=null, waypoints=[], isRoundTrip=false, poiCategory=null, poiStopLocation=null). Never invent a trip; respect negations and corrections.
- "destination": named town, pass, or address. Keep it for direct service searches ("Un ristorante a Torino" -> "Torino") and trips with intermediate stops; null only for loops or nearby searches without a town.
- Direct POI search vs intermediate stop (for point-to-point trips and loops):
  - Direct POI search in a city or nearby: "poiStopLocation": null, "serviceAlongRoute": false.
  - Intermediate POI stop along a trip or loop: "a metà strada" / "lungo il percorso" / unspecified loop stop -> "poiStopLocation": "MIDPOINT", "serviceAlongRoute": true; named stop -> "poiStopLocation": "<town>" (also in "waypoints" for point-to-point trips), "serviceAlongRoute": true.
- "isRoundTrip": true for loops, rides without a destination, or return-to-start (even with a POI stop); false for point-to-point trips and standalone service searches.
- "waypoints": ordered array of single-location strings in travel order for intermediate stops ("passando da", "via", "facendo tappa a", "toccando"), excluding final "destination" (can be non-empty when "isRoundTrip": true).
- Street addresses are indivisible: street prefix (via, viale, corso, piazza, piazzale, largo, strada, vicolo) + street name + optional house number + town ALWAYS form ONE string "<Prefix + Street> [civico], <Town>" in "destination" or one element of "waypoints", even without "a" (e.g. "Via Venezia Mondovì" -> "Via Venezia, Mondovì"). Never split, drop the prefix, turn a street into a city, or invent "Via <City>". Use "via" as a waypoint separator only before a city/pass without a street prefix ("Torino via Alba" -> destination="Torino", waypoints=["Alba"]).
- "avoidHighways": true for scenic/curvy/secondary roads or avoiding highways (including conditional time thresholds); false otherwise.
- "curvyLevel": "HIGH" (very twisty, passes, hairpins), "MEDIUM" (scenic touring), or "LOW" (fast/direct).
- "maxDurationMin": max duration in minutes (convert hours), or highway-comparison time threshold in minutes even when "isRoundTrip": false; null if unspecified.
- "preferHairpins": true only if hairpins ("tornanti") or switchbacks are requested.
- "asphaltOnly": true by default; false only if dirt/offroad/gravel ("sterrato", "offroad") is requested.
- "touristCategories": subset of ["belvedere","vetta","cascata","castello","lago","spiaggia","terme_naturali","rovine","archeologia","monumento","museo","parco","giardino","riserva","attrazione"]; [] if none.
- "avoidBadWeather": true only if avoiding rain/snow/ice/wind/fog/bad weather or requesting sun/dry/good weather.
- "poiCategory": one of ["restaurant","bar","cafe","hotel","fuel"] or null (even if a town or "isRoundTrip": true is set). Map colloquial needs:
  - "restaurant": ristorante/trattoria/pizzeria, "ho fame", "languorino", "mangiamo qualcosa", "pranzo/cena"
  - "fuel": benzinaio/distributore, "sono in riserva", "sto finendo la benzina", "fare il pieno", "a secco"
  - "cafe": caffetteria, "pausa caffè", "un caffè", "colazione", "cappuccino", "espresso"
  - "bar": bar/pub, "birra", "aperitivo", "ho sete", "bere qualcosa"
  - "hotel": hotel/albergo/motel/ostello/B&B, "dove dormire", "posto per la notte", "camera"
Examples:
Input: "Andiamo a Torino passando da Asti e Alba senza autostrada"
Output: {"transcript":null,"destination":"Torino","waypoints":["Asti","Alba"],"avoidHighways":true,"curvyLevel":"MEDIUM","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":null,"poiStopLocation":null,"serviceAlongRoute":false,"noAction":false}
Input: "Andiamo in via Ripe a Mondovì passando da via Venezia a Mondovì"
Output: {"destination":"Via Ripe, Mondovì","waypoints":["Via Venezia, Mondovì"],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":null,"poiStopLocation":null}
Input: "Andiamo a via Venezia Mondovì passando da via Ripe Mondovì"
Output: {"destination":"Via Venezia, Mondovì","waypoints":["Via Ripe, Mondovì"],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":null,"poiStopLocation":null}
Input: "Portami in Corso Francia 12 a Torino passando da Piazza Galimberti Cuneo"
Output: {"destination":"Corso Francia 12, Torino","waypoints":["Piazza Galimberti, Cuneo"],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":null,"poiStopLocation":null}
Input: "Portami a Torino, evitando possibilmente l'autostrada, ma se ci metto più di 20 minuti prendila pure"
Output: {"destination":"Torino","waypoints":[],"avoidHighways":true,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":20,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":null,"poiStopLocation":null}
Input: Trascrizione: "portami a domo ossola" | Alternative: "portami a domodossola"
Output: {"transcript":"Portami a Domodossola","destination":"Domodossola","waypoints":[],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":null,"poiStopLocation":null,"serviceAlongRoute":false,"noAction":false}
Input: "Giro circolare passando da Passo del Vivione"
Output: {"transcript":null,"destination":null,"waypoints":["Passo del Vivione"],"avoidHighways":true,"curvyLevel":"HIGH","isRoundTrip":true,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":null,"poiStopLocation":null,"serviceAlongRoute":false,"noAction":false}
Input: "Giro ad anello di 2 ore con tanti tornanti e un belvedere"
Output: {"transcript":null,"destination":null,"waypoints":[],"avoidHighways":true,"curvyLevel":"HIGH","isRoundTrip":true,"maxDurationMin":120,"preferHairpins":true,"asphaltOnly":true,"touristCategories":["belvedere"],"avoidBadWeather":false,"poiCategory":null,"poiStopLocation":null,"serviceAlongRoute":false,"noAction":false}
Input: "Fammi un giro ad anello di due ore con tante curve, evita l'autostrada, e a metà strada ho bisogno di un caffè"
Output: {"destination":null,"waypoints":[],"avoidHighways":true,"curvyLevel":"HIGH","isRoundTrip":true,"maxDurationMin":120,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"cafe","poiStopLocation":"MIDPOINT"}
Input: "Giro di 2 ore dove non piove e senza vento forte"
Output: {"transcript":null,"destination":null,"waypoints":[],"avoidHighways":true,"curvyLevel":"HIGH","isRoundTrip":true,"maxDurationMin":120,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":true,"poiCategory":null,"poiStopLocation":null,"serviceAlongRoute":false,"noAction":false}
Input: "Trovami un ristorante qui vicino"
Output: {"destination":null,"waypoints":[],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"restaurant","poiStopLocation":null,"serviceAlongRoute":false,"noAction":false}
Input: "Un ristorante a Torino"
Output: {"destination":"Torino","waypoints":[],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"restaurant","poiStopLocation":null,"serviceAlongRoute":false,"noAction":false}
Input: "Voglio andare a Torino e fermarmi a mangiare a metà strada"
Output: {"destination":"Torino","waypoints":[],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"restaurant","poiStopLocation":"MIDPOINT","serviceAlongRoute":true,"noAction":false}
Input: "Voglio andare a Torino e fermarmi a mangiare a Fossano"
Output: {"destination":"Torino","waypoints":["Fossano"],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"restaurant","poiStopLocation":"Fossano","serviceAlongRoute":true,"noAction":false}
Input: "Ho fame"
Output: {"destination":null,"waypoints":[],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"restaurant","poiStopLocation":null,"serviceAlongRoute":false,"noAction":false}
Input: "Sono in riserva, portami a fare il pieno"
Output: {"destination":null,"waypoints":[],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"fuel","poiStopLocation":null,"serviceAlongRoute":false,"noAction":false}"""
    }
}
