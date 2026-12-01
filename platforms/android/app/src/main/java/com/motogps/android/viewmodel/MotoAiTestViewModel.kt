package com.motogps.android.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.motogps.android.ai.AiBackend
import com.motogps.android.ai.AiDnaSelection
import com.motogps.android.ai.AiInferenceTimeoutException
import com.motogps.android.ai.AiInitResult
import com.motogps.android.ai.AiModelState
import com.motogps.android.ai.AiPoiSelection
import com.motogps.android.ai.AiPlaceValidation
import com.motogps.android.ai.AiRouteComparison
import com.motogps.android.ai.AiRouteIntent
import com.motogps.android.ai.AiStreamEvent
import com.motogps.android.ai.MotoNluEngine
import com.motogps.android.ai.MotoAiEngine
import com.motogps.android.ai.MotoAiModelStorage
import com.motogps.android.ai.MotoAiRouteMapper
import com.motogps.android.ai.MotoAiRouteParser
import com.motogps.android.ai.MotoAudioRecorder
import com.motogps.android.ai.MotoSpeechRecognizerHelper
import com.motogps.android.ai.MotoSttSegmentAccumulator
import org.json.JSONObject
import org.json.JSONArray
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

enum class AiEngineInitState {
    UNINITIALIZED,
    INITIALIZING,
    READY,
    ERROR
}

enum class AiVoicePhase {
    IDLE,
    LISTENING,
    WAITING_FOR_MODEL,
    PLANNING,
    DNA_SEARCHING,
    READY,
    ERROR
}

data class MotoAiTestUiState(
    val modelState: AiModelState = AiModelState.Idle,
    val voicePhase: AiVoicePhase = AiVoicePhase.IDLE,
    val modelInstalled: Boolean = false,
    val modelSizeMb: Long = 0L,
    val selectedBackend: AiBackend = AiBackend.GPU,
    val allowCpuFallback: Boolean = true,
    val activeBackend: AiBackend? = null,
    val usedCpuFallback: Boolean = false,
    val fallbackReason: String? = null,
    val initState: AiEngineInitState = AiEngineInitState.UNINITIALIZED,
    val initDurationMs: Long? = null,
    val promptText: String = "",
    val rawSttTranscript: String? = null,
    val recognizedText: String? = null,
    val livePartialTranscript: String = "",
    val sttHypotheses: List<String> = emptyList(),
    val isRecordingAudio: Boolean = false,
    val recordingSeconds: Int = 0,
    val voiceMaxDurationSeconds: Int = MotoAudioRecorder.MAX_DURATION_SECONDS,
    val lastInputWasAudio: Boolean = false,
    val isGenerating: Boolean = false,
    val streamedOutput: String = "",
    val inferenceDurationMs: Long? = null,
    val jsonValid: Boolean? = null,
    val parsedIntent: AiRouteIntent? = null,
    val placeValidation: AiPlaceValidation = AiPlaceValidation.Pending,
    val dnaSelection: AiDnaSelection? = null,
    val poiSelection: AiPoiSelection? = null,
    val routeComparison: AiRouteComparison? = null,
    val isCopilotSelecting: Boolean = false,
    val isSearchingPoi: Boolean = false,
    val isComparingRoutes: Boolean = false,
    val isCheckingWeather: Boolean = false,
    val weatherCompactSummary: String? = null,
    val weatherBriefing: String? = null,
    val weatherError: String? = null,
    val parseError: String? = null,
    val statusMessage: String = "Modello non inizializzato",
    val errorMessage: String? = null,
    val nluPilot: Boolean = false,
    val nluReview: List<String> = emptyList()
) {
    val routePlacesResolved: Boolean
        get() = placeValidation is AiPlaceValidation.Resolved

    val placeValidationError: String?
        get() = when (val validation = placeValidation) {
            is AiPlaceValidation.DestinationNotFound -> validation.userMessage
            is AiPlaceValidation.LookupFailed -> "Ricerca geografica non riuscita: ${validation.detail}"
            else -> null
        }
}

class MotoAiTestViewModel(context: Context) : ViewModel() {
    private val appContext = context.applicationContext
    private val audioRecorder = MotoAudioRecorder(appContext)
    private val speechRecognizer = MotoSpeechRecognizerHelper(appContext)
    private val aiEngine: MotoAiEngine = MotoAiEngine.shared(appContext)
    private val useNlu = MotoNluEngine.available(appContext)
    private val nlu = MotoNluEngine(appContext)

    private var initJob: Job? = null
    private var warmUpJob: Job? = null
    private var generationJob: Job? = null
    private var audioRecordingJob: Job? = null
    private var voiceFlowJob: Job? = null
    private var dnaPreviewJob: Job? = null
    private var weatherCheckJob: Job? = null

    @Volatile
    private var activeSpeechStt: Boolean = false

    @Volatile
    private var currentCenterLocation: Pair<Double, Double>? = null

    private class SttFallbackToAudioException(message: String) : Exception(message)

    private val _uiState = MutableStateFlow(MotoAiTestUiState(nluPilot=useNlu))
    val uiState: StateFlow<MotoAiTestUiState> = _uiState.asStateFlow()

    init {
        if (!useNlu) viewModelScope.launch {
            combine(aiEngine.modelState, aiEngine.lastInitResult) { modelState, initResult ->
                modelState to initResult
            }.collect { (modelState, initResult) ->
                syncEngineState(modelState, initResult)
            }
        }
        refreshModelAvailability()
    }

    private fun syncEngineState(
        modelState: AiModelState,
        initResult: AiInitResult?
    ) {
        val mappedInitState = when (modelState) {
            AiModelState.NotDownloaded, AiModelState.Idle -> AiEngineInitState.UNINITIALIZED
            AiModelState.Initializing -> AiEngineInitState.INITIALIZING
            AiModelState.Ready -> AiEngineInitState.READY
            is AiModelState.Error -> AiEngineInitState.ERROR
        }
        _uiState.update { state ->
            val updatedStatus = when {
                state.isRecordingAudio -> state.statusMessage
                state.voicePhase == AiVoicePhase.WAITING_FOR_MODEL &&
                    modelState == AiModelState.Initializing -> state.statusMessage
                state.isGenerating -> state.statusMessage
                modelState == AiModelState.NotDownloaded -> "Modello non installato"
                modelState == AiModelState.Idle -> "Modello pronto per l'avvio"
                modelState == AiModelState.Initializing ->
                    "Inizializzazione ${state.selectedBackend.label} + Audio CPU in corso..."
                modelState == AiModelState.Ready -> if (initResult?.usedCpuFallback == true) {
                    "Pronto su CPU (fallback da GPU) in ${initResult.initDurationMs} ms"
                } else {
                    "Pronto su ${(initResult?.activeBackend ?: state.selectedBackend).label} (audio CPU) in ${initResult?.initDurationMs ?: 0L} ms"
                }
                modelState is AiModelState.Error -> "Errore inizializzazione"
                else -> state.statusMessage
            }
            state.copy(
                modelState = modelState,
                initState = mappedInitState,
                modelInstalled = if (modelState == AiModelState.NotDownloaded) false else state.modelInstalled,
                modelSizeMb = if (modelState == AiModelState.NotDownloaded) 0L else state.modelSizeMb,
                selectedBackend = initResult?.activeBackend ?: state.selectedBackend,
                activeBackend = if (modelState == AiModelState.Ready) {
                    initResult?.activeBackend ?: aiEngine.currentBackend()
                } else {
                    null
                },
                usedCpuFallback = initResult?.usedCpuFallback ?: false,
                fallbackReason = initResult?.fallbackReason,
                initDurationMs = initResult?.initDurationMs,
                statusMessage = updatedStatus
            )
        }
    }

    fun updateCurrentLocation(latitude: Double, longitude: Double) {
        if (!latitude.isFinite() || !longitude.isFinite() ||
            latitude !in -85.0..85.0 || longitude !in -180.0..180.0
        ) {
            return
        }
        val previous = currentCenterLocation
        currentCenterLocation = latitude to longitude
        val intent = _uiState.value.parsedIntent
        val stateNow = _uiState.value
        val needsDnaRefresh = previous == null && intent != null && stateNow.dnaSelection == null
        val needsPoiRefresh = previous == null && intent?.poiCategory != null &&
            (intent.destination.isNullOrBlank() || intent.isIntermediatePoiStop || intent.isRoundTrip) &&
            stateNow.poiSelection == null
        val needsComparisonRefresh = previous == null && intent != null &&
            intent.supportsHighwayComparison && stateNow.routeComparison == null
        if (needsDnaRefresh || needsPoiRefresh || needsComparisonRefresh) {
            dnaPreviewJob?.cancel()
            dnaPreviewJob = viewModelScope.launch {
                refreshPreviewEnrichmentAsync(requireNotNull(intent))
            }
        }
    }

    fun selectServicePoi(index: Int) {
        _uiState.update { state ->
            val current = state.poiSelection ?: return@update state
            if (index !in current.candidates.indices || current.selectedIndex == index) {
                return@update state
            }
            state.copy(poiSelection = current.copy(selectedIndex = index))
        }
    }

    fun selectRouteComparisonOption(index: Int) {
        _uiState.update { state ->
            val current = state.routeComparison ?: return@update state
            val maxIdx = if (current.hasComparison) 1 else 0
            if (index !in 0..maxIdx || current.selectedIndex == index) {
                return@update state
            }
            state.copy(routeComparison = current.copy(selectedIndex = index))
        }
    }

    private suspend fun refreshModelAvailabilityAsync(): AiModelState {
        if (useNlu) {
            val bytes = withContext(Dispatchers.IO) { MotoNluEngine.bytes(appContext) }
            _uiState.update { it.copy(modelState=AiModelState.Ready, initState=AiEngineInitState.READY,
                modelInstalled=true, modelSizeMb=MotoAiModelStorage.bytesToMb(bytes), selectedBackend=AiBackend.CPU,
                activeBackend=AiBackend.CPU, statusMessage="BERTino V7.2 sperimentale · verifica al primo comando") }
            return AiModelState.Ready
        }
        val installedBytes = withContext(Dispatchers.IO) {
            MotoAiModelStorage.installedModelSizeBytes(appContext)
        }
        val installed = installedBytes > 0L
        val sizeMb = MotoAiModelStorage.bytesToMb(installedBytes)
        val engineState = aiEngine.refreshModelAvailability()
        _uiState.update { state ->
            state.copy(
                modelInstalled = installed,
                modelSizeMb = sizeMb,
                modelState = engineState
            )
        }
        return engineState
    }

    fun refreshModelAvailability() {
        viewModelScope.launch {
            refreshModelAvailabilityAsync()
        }
    }

    /**
     * Triggered once (~1500 ms after main screen composition) in a background coroutine.
     * Idempotent and single-flight: safe across recompositions, rotations, or concurrent mic taps.
     */
    fun warmUp() {
        if (useNlu) return
        if (warmUpJob?.isActive == true) return
        val state = _uiState.value
        warmUpJob = viewModelScope.launch(Dispatchers.IO) {
            aiEngine.warmUp(
                preferredBackend = state.selectedBackend,
                allowCpuFallback = state.allowCpuFallback
            )
        }
    }

    fun selectBackend(backend: AiBackend) {
        if (useNlu) return
        val state = _uiState.value
        if (state.initState == AiEngineInitState.INITIALIZING || state.isGenerating || state.isRecordingAudio) {
            return
        }
        _uiState.update { it.copy(selectedBackend = backend, errorMessage = null) }
    }

    fun setAllowCpuFallback(enabled: Boolean) {
        if (useNlu) return
        val state = _uiState.value
        if (state.initState == AiEngineInitState.INITIALIZING || state.isGenerating || state.isRecordingAudio) {
            return
        }
        _uiState.update { it.copy(allowCpuFallback = enabled) }
    }

    fun updatePrompt(prompt: String) {
        _uiState.update { it.copy(promptText = prompt) }
    }

    fun onAudioPermissionDenied() {
        _uiState.update {
            it.copy(
                errorMessage = "Permesso microfono negato. Abilita RECORD_AUDIO per usare i comandi vocali."
            )
        }
    }

    /**
     * Manual full initialization / backend reload from diagnostic [MotoAiTestScreen].
     */
    fun initializeModel() {
        if (useNlu) { refreshModelAvailability(); return }
        if (_uiState.value.initState == AiEngineInitState.INITIALIZING) return

        cancelAudioRecording()
        voiceFlowJob?.cancel()
        weatherCheckJob?.cancel()
        dnaPreviewJob?.cancel()
        generationJob?.cancel()
        aiEngine.cancelGeneration()
        initJob?.cancel()

        val preferred = _uiState.value.selectedBackend
        val fallback = _uiState.value.allowCpuFallback

        initJob = viewModelScope.launch {
            val availability = refreshModelAvailabilityAsync()
            if (availability is AiModelState.NotDownloaded) {
                _uiState.update {
                    it.copy(
                        initState = AiEngineInitState.ERROR,
                        errorMessage = "Scarica prima il modello Gemma 4 E2B da Mappe offline."
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isGenerating = false,
                    isCopilotSelecting = false,
                    isSearchingPoi = false,
                    isComparingRoutes = false,
                    isCheckingWeather = false,
                    errorMessage = null,
                    statusMessage = "Inizializzazione ${preferred.label} + Audio CPU in corso..."
                )
            }
            try {
                aiEngine.initialize(
                    preferredBackend = preferred,
                    allowCpuFallback = fallback
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        errorMessage = t.message ?: t::class.java.simpleName,
                        statusMessage = "Errore inizializzazione"
                    )
                }
            }
        }
    }

    fun resetSession() {
        if (!useNlu && !aiEngine.isInitialized()) return

        cancelAudioRecording()
        voiceFlowJob?.cancel()
        weatherCheckJob?.cancel()
        dnaPreviewJob?.cancel()
        generationJob?.cancel()
        aiEngine.cancelGeneration()

        viewModelScope.launch {
            try {
                if (!useNlu) aiEngine.resetConversation()
                _uiState.update {
                    it.copy(
                        voicePhase = AiVoicePhase.IDLE,
                        isGenerating = false,
                        isCopilotSelecting = false,
                        isSearchingPoi = false,
                        isComparingRoutes = false,
                        isCheckingWeather = false,
                        streamedOutput = "",
                        inferenceDurationMs = null,
                        jsonValid = null,
                        parsedIntent = null,
                        placeValidation = AiPlaceValidation.Pending,
                        dnaSelection = null,
                        poiSelection = null,
                        routeComparison = null,
                        rawSttTranscript = null,
                        recognizedText = null,
                        livePartialTranscript = "",
                        sttHypotheses = emptyList(),
                        weatherCompactSummary = null,
                        weatherBriefing = null,
                        weatherError = null,
                        parseError = null,
                        lastInputWasAudio = false,
                        errorMessage = null,
                        statusMessage = "Sessione resettata"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        errorMessage = t.message ?: "Errore durante il reset sessione"
                    )
                }
            }
        }
    }

    fun sendPrompt() {
        val state = _uiState.value
        if ((!useNlu && !aiEngine.isInitialized()) || state.isGenerating || state.isRecordingAudio) {
            return
        }
        val prompt = state.promptText.trim()
        if (prompt.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Inserisci un prompt testuale prima di inviare.") }
            return
        }
        weatherCheckJob?.cancel()
        dnaPreviewJob?.cancel()
        generationJob?.cancel()
        generationJob = viewModelScope.launch {
            if (useNlu) { executeNlu(prompt, false); return@launch }
            executeRouteStream(isAudio = false, explicitPrompt = prompt) {
                aiEngine.generateRouteJson(prompt)
            }
        }
    }

    private fun cancelActiveWorkForNewRecording(): Pair<Job?, Job?> {
        val previousAudioJob = audioRecordingJob
        val previousVoiceJob = voiceFlowJob
        audioRecordingJob = null
        voiceFlowJob = null
        weatherCheckJob?.cancel()
        dnaPreviewJob?.cancel()
        generationJob?.cancel()
        previousAudioJob?.cancel()
        previousVoiceJob?.cancel()
        aiEngine.cancelGeneration()
        activeSpeechStt = false
        speechRecognizer.cancel()
        audioRecorder.requestStop()
        return previousAudioJob to previousVoiceJob
    }

    private suspend fun joinPreviousVoiceJobs(previousJobs: Pair<Job?, Job?>) {
        previousJobs.first?.join()
        previousJobs.second?.join()
    }

    /**
     * Entry point for [MotoAiVoiceSheet] opened directly from [NavigationScreen]:
     * - If model is [AiModelState.NotDownloaded] or [AiModelState.Error] (unless retrying), keeps the
     *   sheet open in that informative state without touching the microphone.
     * - If the model file is present ([AiModelState.Idle], [AiModelState.Initializing], or
     *   [AiModelState.Ready]), immediately starts STT / audio recording while letting warm-up finish
     *   in parallel; if Gemma is still loading after recording ends, awaits `initializeIfNeeded()`.
     */
    fun startVoiceSheetFlow(forceRetryInit: Boolean = false) {
        val previousVoiceJobs = cancelActiveWorkForNewRecording()

        voiceFlowJob = viewModelScope.launch {
            joinPreviousVoiceJobs(previousVoiceJobs)
            _uiState.update {
                it.copy(
                    voicePhase = AiVoicePhase.IDLE,
                    isRecordingAudio = false,
                    recordingSeconds = 0,
                    voiceMaxDurationSeconds = MotoSttSegmentAccumulator.MAX_SESSION_DURATION_SECONDS,
                    isGenerating = false,
                    isCopilotSelecting = false,
                    isSearchingPoi = false,
                    isComparingRoutes = false,
                    isCheckingWeather = false,
                    streamedOutput = "",
                    inferenceDurationMs = null,
                    jsonValid = null,
                    parsedIntent = null,
                    placeValidation = AiPlaceValidation.Pending,
                    dnaSelection = null,
                    poiSelection = null,
                    routeComparison = null,
                    rawSttTranscript = null,
                    recognizedText = null,
                    livePartialTranscript = "",
                    sttHypotheses = emptyList(),
                    weatherCompactSummary = null,
                    weatherBriefing = null,
                    weatherError = null,
                    parseError = null,
                    errorMessage = null
                )
            }

            val stateNow = refreshModelAvailabilityAsync()
            if (stateNow is AiModelState.NotDownloaded) {
                _uiState.update {
                    it.copy(
                        voicePhase = AiVoicePhase.IDLE,
                        statusMessage = "Modello AI non installato"
                    )
                }
                return@launch
            }

            if (stateNow is AiModelState.Error && !forceRetryInit) {
                _uiState.update {
                    it.copy(
                        voicePhase = AiVoicePhase.ERROR,
                        errorMessage = stateNow.message,
                        statusMessage = "Errore inizializzazione AI"
                    )
                }
                return@launch
            }

            if (!audioRecorder.hasRecordPermission()) {
                onAudioPermissionDenied()
                _uiState.update { it.copy(voicePhase = AiVoicePhase.ERROR) }
                return@launch
            }

            if (!useNlu && (stateNow !is AiModelState.Ready || forceRetryInit)) {
                val preferred = _uiState.value.selectedBackend
                val fallback = _uiState.value.allowCpuFallback
                warmUpJob = viewModelScope.launch(Dispatchers.IO) {
                    if (forceRetryInit) {
                        runCatching {
                            aiEngine.initialize(preferredBackend = preferred, allowCpuFallback = fallback)
                        }
                    } else {
                        aiEngine.warmUp(preferredBackend = preferred, allowCpuFallback = fallback)
                    }
                }
            }

            recordAndProcessVoiceInternal()
        }
    }

    fun stopVoiceRecordingAndProcess() {
        if (!_uiState.value.isRecordingAudio) return
        if (activeSpeechStt) {
            speechRecognizer.stopListening()
            _uiState.update {
                it.copy(statusMessage = "Finalizzazione trascrizione vocale...")
            }
        } else {
            audioRecorder.requestStop()
            _uiState.update {
                it.copy(statusMessage = "Finalizzazione audio e invio al modello...")
            }
        }
    }

    fun dismissVoiceSheet() {
        cancelAudioRecording()
        voiceFlowJob?.cancel()
        voiceFlowJob = null
        generationJob?.cancel()
        generationJob = null
        dnaPreviewJob?.cancel()
        dnaPreviewJob = null
        weatherCheckJob?.cancel()
        weatherCheckJob = null
        aiEngine.cancelGeneration()
        _uiState.update {
            val resetPhase = if (it.voicePhase == AiVoicePhase.LISTENING ||
                it.voicePhase == AiVoicePhase.WAITING_FOR_MODEL ||
                it.voicePhase == AiVoicePhase.PLANNING
            ) {
                AiVoicePhase.IDLE
            } else {
                it.voicePhase
            }
            it.copy(
                voicePhase = resetPhase,
                isRecordingAudio = false,
                recordingSeconds = 0,
                livePartialTranscript = "",
                isGenerating = false,
                isCopilotSelecting = false,
                isSearchingPoi = false,
                isComparingRoutes = false,
                isCheckingWeather = false
            )
        }
    }

    fun toggleVoiceRecording() {
        val state = _uiState.value
        if (state.isRecordingAudio) {
            stopVoiceRecordingAndProcess()
            return
        }
        if ((!useNlu && !aiEngine.isInitialized()) || state.isGenerating) {
            return
        }
        if (!audioRecorder.hasRecordPermission()) {
            onAudioPermissionDenied()
            return
        }

        val previousVoiceJobs = cancelActiveWorkForNewRecording()
        audioRecordingJob = viewModelScope.launch {
            joinPreviousVoiceJobs(previousVoiceJobs)
            _uiState.update {
                it.copy(
                    isRecordingAudio = true,
                    recordingSeconds = 0,
                    voiceMaxDurationSeconds = MotoSttSegmentAccumulator.MAX_SESSION_DURATION_SECONDS,
                    streamedOutput = "",
                    inferenceDurationMs = null,
                    jsonValid = null,
                    parsedIntent = null,
                    placeValidation = AiPlaceValidation.Pending,
                    dnaSelection = null,
                    poiSelection = null,
                    routeComparison = null,
                    rawSttTranscript = null,
                    recognizedText = null,
                    livePartialTranscript = "",
                    sttHypotheses = emptyList(),
                    isCopilotSelecting = false,
                    isSearchingPoi = false,
                    isComparingRoutes = false,
                    isCheckingWeather = false,
                    weatherCompactSummary = null,
                    weatherBriefing = null,
                    weatherError = null,
                    parseError = null,
                    errorMessage = null
                )
            }
            recordAndProcessVoiceInternal()
        }
    }

    private suspend fun captureSttHypothesesAsync(): List<String> =
        suspendCancellableCoroutine { cont ->
            activeSpeechStt = true
            cont.invokeOnCancellation {
                activeSpeechStt = false
                speechRecognizer.cancel()
            }
            speechRecognizer.startListening(
                onPartialTranscript = { partial ->
                    _uiState.update { state ->
                        if (state.isRecordingAudio) {
                            state.copy(
                                livePartialTranscript = partial,
                                recognizedText = partial
                            )
                        } else {
                            state
                        }
                    }
                },
                onHypotheses = { hypotheses ->
                    activeSpeechStt = false
                    if (cont.isActive) {
                        cont.resume(hypotheses)
                    }
                },
                onError = { _, message, shouldFallbackToAudio ->
                    activeSpeechStt = false
                    if (cont.isActive) {
                        val ex = if (shouldFallbackToAudio) {
                            SttFallbackToAudioException(message)
                        } else {
                            IllegalStateException(message)
                        }
                        cont.resumeWith(Result.failure(ex))
                    }
                }
            )
        }

    private suspend fun recordAndProcessVoiceInternal() {
        val useSpeechStt = speechRecognizer.isAvailable()
        val initialMaxSeconds = if (useSpeechStt) {
            MotoSttSegmentAccumulator.MAX_SESSION_DURATION_SECONDS
        } else {
            MotoAudioRecorder.MAX_DURATION_SECONDS
        }
        _uiState.update {
            it.copy(
                voicePhase = AiVoicePhase.LISTENING,
                isRecordingAudio = true,
                recordingSeconds = 0,
                voiceMaxDurationSeconds = initialMaxSeconds,
                livePartialTranscript = "",
                sttHypotheses = emptyList(),
                statusMessage = if (useSpeechStt) {
                    "In ascolto (puoi fare brevi pause · max $initialMaxSeconds s)..."
                } else {
                    "In ascolto (max $initialMaxSeconds s)..."
                }
            )
        }
        try {
            var sttHypotheses: List<String>? = null
            if (useSpeechStt) {
                val elapsedTimerJob = viewModelScope.launch {
                    for (sec in 1..initialMaxSeconds) {
                        delay(1_000L)
                        if (!_uiState.value.isRecordingAudio || !activeSpeechStt) break
                        _uiState.update { it.copy(recordingSeconds = sec) }
                    }
                }
                sttHypotheses = try {
                    captureSttHypothesesAsync()
                } catch (_: SttFallbackToAudioException) {
                    _uiState.update {
                        it.copy(
                            recordingSeconds = 0,
                            voiceMaxDurationSeconds = MotoAudioRecorder.MAX_DURATION_SECONDS,
                            livePartialTranscript = "",
                            statusMessage = if (useNlu) "Dettatura Android non disponibile" else "Dettatura di sistema non raggiungibile, registro audio locale..."
                        )
                    }
                    null
                } finally {
                    activeSpeechStt = false
                    elapsedTimerJob.cancel()
                }
            }

            if (sttHypotheses != null && sttHypotheses.isNotEmpty()) {
                val primaryHypothesis = sttHypotheses.first()
                val compactPrompt = MotoSpeechRecognizerHelper.formatSttPromptForGemma(sttHypotheses)
                _uiState.update {
                    it.copy(
                        isRecordingAudio = false,
                        recordingSeconds = 0,
                        livePartialTranscript = "",
                        sttHypotheses = sttHypotheses,
                        rawSttTranscript = primaryHypothesis,
                        recognizedText = primaryHypothesis
                    )
                }
                if (!currentCoroutineContextActive()) return
                if (useNlu) { executeNlu(primaryHypothesis, true); return }
                if (!ensureEngineInitializedForVoice()) return

                executeRouteStream(
                    isAudio = true,
                    explicitPrompt = primaryHypothesis,
                    sttHypotheses = sttHypotheses,
                    rawSttTranscript = primaryHypothesis
                ) {
                    aiEngine.generateRouteJson(compactPrompt)
                }
                return
            }

            if (useNlu) {
                _uiState.update { it.copy(voicePhase=AiVoicePhase.ERROR,isRecordingAudio=false,recordingSeconds=0,
                    errorMessage="Dettatura Android non disponibile. Usa il comando testuale nella schermata diagnostica.",
                    statusMessage="Nessuna trascrizione STT",livePartialTranscript="") }
                return
            }
            val wavBytes = audioRecorder.recordWavUntilStopped { elapsedSec ->
                _uiState.update {
                    it.copy(
                        recordingSeconds = elapsedSec,
                        voiceMaxDurationSeconds = MotoAudioRecorder.MAX_DURATION_SECONDS
                    )
                }
            }
            _uiState.update {
                it.copy(isRecordingAudio = false, recordingSeconds = 0, livePartialTranscript = "")
            }
            if (!currentCoroutineContextActive()) return
            if (!ensureEngineInitializedForVoice()) return

            executeRouteStream(isAudio = true, explicitPrompt = null) {
                aiEngine.generateRouteJsonFromAudio(wavBytes)
            }
        } catch (e: CancellationException) {
            activeSpeechStt = false
            _uiState.update {
                it.copy(
                    voicePhase = AiVoicePhase.IDLE,
                    isRecordingAudio = false,
                    recordingSeconds = 0,
                    livePartialTranscript = "",
                    statusMessage = "Registrazione vocale annullata"
                )
            }
            throw e
        } catch (t: Throwable) {
            activeSpeechStt = false
            _uiState.update {
                it.copy(
                    voicePhase = AiVoicePhase.ERROR,
                    isRecordingAudio = false,
                    recordingSeconds = 0,
                    livePartialTranscript = "",
                    errorMessage = t.message ?: t::class.java.simpleName,
                    statusMessage = "Errore acquisizione audio"
                )
            }
        }
    }

    private suspend fun ensureEngineInitializedForVoice(): Boolean {
        if (aiEngine.isInitialized()) return true
        _uiState.update {
            it.copy(
                voicePhase = AiVoicePhase.WAITING_FOR_MODEL,
                statusMessage = "Avvio Gemma in corso..."
            )
        }
        val initResult = aiEngine.initializeIfNeeded(
            preferredBackend = _uiState.value.selectedBackend,
            allowCpuFallback = _uiState.value.allowCpuFallback
        )
        if (initResult == null) {
            _uiState.update {
                it.copy(
                    voicePhase = AiVoicePhase.IDLE,
                    statusMessage = "Modello non installato"
                )
            }
            return false
        }
        return true
    }

    private suspend fun currentCoroutineContextActive(): Boolean =
        kotlinx.coroutines.currentCoroutineContext().isActive

    fun cancelAudioRecording() {
        activeSpeechStt = false
        speechRecognizer.cancel()
        audioRecorder.requestStop()
        audioRecordingJob?.cancel()
        audioRecordingJob = null
        _uiState.update {
            if (it.isRecordingAudio) {
                it.copy(
                    voicePhase = AiVoicePhase.IDLE,
                    isRecordingAudio = false,
                    recordingSeconds = 0,
                    livePartialTranscript = "",
                    statusMessage = "Registrazione vocale annullata"
                )
            } else {
                it
            }
        }
    }

    /**
     * Triggered strictly by the manual "Controlla meteo" button.
     * Queries Open-Meteo on the proposed route points (3s timeout) including min temperature,
     * max gusts, snow and fog indicators, and summarizes into one Gemma 4 E2B briefing sentence.
     */
    fun checkRouteWeatherManual() {
        val state = _uiState.value
        val intent = state.parsedIntent ?: return
        if (!intent.hasRouteTarget || !state.routePlacesResolved) return
        val center = currentCenterLocation ?: state.poiSelection?.selectedPlace?.let {
            it.latitude to it.longitude
        }
        if (center == null) {
            _uiState.update {
                it.copy(weatherError = "Attendi un fix GPS per verificare il meteo lungo il giro.")
            }
            return
        }
        weatherCheckJob?.cancel()
        weatherCheckJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isCheckingWeather = true,
                    weatherError = null,
                    weatherCompactSummary = null,
                    weatherBriefing = null
                )
            }
            try {
                val dnaStops = state.dnaSelection?.toMandatoryPlaces().orEmpty()
                val poiCoord = state.poiSelection?.selectedPlace?.let { it.latitude to it.longitude }
                val sampleLatLons = listOf(
                    center,
                    poiCoord ?: dnaStops.firstOrNull()?.let { it.latitude to it.longitude } ?: center,
                    dnaStops.lastOrNull()?.let { it.latitude to it.longitude } ?: poiCoord ?: center
                )
                val nowEpoch = System.currentTimeMillis() / 1000L
                val totalSeconds = ((intent.maxDurationMin ?: 120) * 60L).coerceIn(3600L, 6 * 3600L)
                val targetEpochs = listOf(
                    nowEpoch,
                    nowEpoch + totalSeconds / 2L,
                    nowEpoch + totalSeconds
                )

                val readings = withContext(Dispatchers.IO) {
                    ExplorerWeather.fetchQuickReadings(
                        latLons = sampleLatLons,
                        targetEpochs = targetEpochs,
                        timeoutMs = 3_000
                    )
                }
                val depReading = readings.getOrNull(0)?.getOrNull(0)
                val midReading = readings.getOrNull(1)?.getOrNull(1)
                val arrReading = readings.getOrNull(2)?.getOrNull(2)
                val compact = ExplorerWeather.buildManualBriefingInput(
                    departure = depReading,
                    midpoint = midReading,
                    arrival = arrReading
                )

                val complete = depReading != null && midReading != null && arrReading != null
                val briefing = if (complete && !useNlu && aiEngine.isInitialized() && !_uiState.value.isGenerating) {
                    runCatching { aiEngine.generateWeatherBriefing(compact) }.getOrNull()
                        ?.takeIf { it.isNotBlank() }
                } else {
                    null
                }

                _uiState.update { current ->
                    if (current.parsedIntent == intent) {
                        current.copy(
                            isCheckingWeather = false,
                            weatherCompactSummary = compact,
                            weatherBriefing = if (complete) briefing ?: compact else null,
                            weatherError = if (complete) null else "Previsioni parziali o mancanti: nessuna valutazione affidabile del rischio."
                        )
                    } else {
                        current
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { current ->
                    current.copy(
                        isCheckingWeather = false,
                        weatherError = MotoAiRouteMapper.WEATHER_OFFLINE_BADGE
                    )
                }
            }
        }
    }

    private suspend fun refreshPreviewEnrichmentAsync(intent: AiRouteIntent) {
        if (_uiState.value.parsedIntent != intent) return
        val center = currentCenterLocation
        _uiState.update { state ->
            if (state.parsedIntent == intent) state.copy(
                placeValidation = AiPlaceValidation.Pending,
                voicePhase = AiVoicePhase.DNA_SEARCHING
            ) else state
        }
        val validation = withContext(Dispatchers.IO) {
            MotoAiRouteMapper.validateExplicitPlaces(intent, center) { query, bias ->
                OfflinePhotonPlaceSearch.searchHybridPlaces(appContext, query, bias)
            }
        }
        if (validation !is AiPlaceValidation.Resolved) {
            _uiState.update { state ->
                if (state.parsedIntent == intent) state.copy(
                    placeValidation = validation,
                    dnaSelection = null,
                    poiSelection = null,
                    routeComparison = null,
                    isCopilotSelecting = false,
                    isSearchingPoi = false,
                    isComparingRoutes = false,
                    voicePhase = AiVoicePhase.ERROR
                ) else state
            }
            return
        }
        if (_uiState.value.parsedIntent != intent) return
        val needsDna = intent.hasRouteTarget && center != null && (
            MotoAiRouteMapper.isExploratoryRequest(intent) ||
                intent.preferHairpins ||
                intent.avoidBadWeather ||
                intent.touristCategories.isNotEmpty()
            )
        val needsPoi = intent.hasRouteTarget && intent.poiCategory != null
        val needsComparison = intent.supportsHighwayComparison && center != null

        if (!needsDna && !needsPoi && !needsComparison) {
            _uiState.update { state ->
                if (state.parsedIntent == intent) {
                    state.copy(
                        isCopilotSelecting = false,
                        isSearchingPoi = false,
                        isComparingRoutes = false,
                        placeValidation = validation,
                        voicePhase = AiVoicePhase.READY
                    )
                } else {
                    state
                }
            }
            return
        }

        val copilotEngine = aiEngine.takeIf {
            !useNlu && needsDna && MotoAiRouteMapper.isExploratoryRequest(intent) && it.isInitialized()
        }
        _uiState.update { state ->
            if (state.parsedIntent == intent) {
                state.copy(
                    isCopilotSelecting = needsDna,
                    isSearchingPoi = needsPoi,
                    isComparingRoutes = needsComparison,
                    voicePhase = AiVoicePhase.DNA_SEARCHING
                )
            } else {
                state
            }
        }

        val (selection, poiSelection, comparisonSelection) = coroutineScope {
            val dnaDeferred = if (needsDna) {
                val dnaCenter = requireNotNull(center)
                async(Dispatchers.IO) {
                    try {
                        MotoAiRouteMapper.selectDnaStopsAsync(
                            context = appContext,
                            intent = intent,
                            centerLat = dnaCenter.first,
                            centerLon = dnaCenter.second,
                            askCopilot = copilotEngine?.let { activeEngine ->
                                { prompt -> activeEngine.generateCopilotSelection(prompt) }
                            }
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
            } else {
                null
            }

            if (needsPoi && intent.isRoundTrip) {
                val stopQuery = MotoAiRouteMapper.effectivePoiStopLocation(intent)
                val dnaResult = dnaDeferred?.await()
                // Preflight has resolved all explicit waypoints. Do not silently
                // drop an unresolved stop or re-query the chain with a new bias.
                val explicitStops = validation.waypoints.filterNot {
                    !stopQuery.isNullOrBlank() &&
                        !stopQuery.equals("MIDPOINT", ignoreCase = true) &&
                        MotoAiRouteMapper.matchesStopLocationQuery(it.name, stopQuery)
                }
                val loopMandatoryStops = explicitStops + dnaResult?.toMandatoryPlaces().orEmpty()

                val loopPoi = try {
                    withContext(Dispatchers.IO) {
                        MotoAiRouteMapper.resolveServicePoiSelection(
                            context = appContext,
                            intent = intent,
                            gpsCenter = center,
                            roundTripMandatoryStops = loopMandatoryStops
                        ) { query, bias ->
                            OfflinePhotonPlaceSearch.searchHybridPlaces(appContext, query, bias)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AiPoiSelection(
                        category = requireNotNull(intent.poiCategory),
                        isIntermediateStop = true,
                        errorMessage = e.message ?: MotoAiRouteParser.poiCategoryNotFoundMessage(
                            requireNotNull(intent.poiCategory)
                        )
                    )
                }
                Triple(dnaResult, loopPoi, null)
            } else {
                val poiDeferred = if (needsPoi) {
                    async(Dispatchers.IO) {
                        try {
                            MotoAiRouteMapper.resolveServicePoiSelection(
                                context = appContext,
                                intent = intent,
                                gpsCenter = center
                            ) { query, bias ->
                                OfflinePhotonPlaceSearch.searchHybridPlaces(appContext, query, bias)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            AiPoiSelection(
                                category = requireNotNull(intent.poiCategory),
                                errorMessage = e.message ?: MotoAiRouteParser.poiCategoryNotFoundMessage(
                                    requireNotNull(intent.poiCategory)
                                )
                            )
                        }
                    }
                } else {
                    null
                }

                val dnaResult = dnaDeferred?.await()
                val poiResult = poiDeferred?.await()
                val comparisonResult = if (needsComparison) {
                    try {
                        withContext(Dispatchers.IO) {
                            MotoAiRouteMapper.resolveHighwayComparison(
                                context = appContext,
                                intent = intent,
                                gpsCenter = center,
                                preselectedDnaStops = dnaResult?.toMandatoryPlaces().orEmpty(),
                                selectedServicePoi = poiResult?.selectedPlace
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                }

                Triple(dnaResult, poiResult, comparisonResult)
            }
        }

        _uiState.update { state ->
            if (state.parsedIntent == intent) {
                state.copy(
                    dnaSelection = selection?.takeIf {
                        it.hasAny || it.weatherOfflineNotice != null || it.weatherResidualWarning != null
                    },
                    poiSelection = poiSelection,
                    routeComparison = comparisonSelection,
                    isCopilotSelecting = false,
                    isSearchingPoi = false,
                    isComparingRoutes = false,
                    placeValidation = validation,
                    voicePhase = AiVoicePhase.READY
                )
            } else {
                state
            }
        }
    }

    private suspend fun executeNlu(text: String, isAudio: Boolean) {
        _uiState.update { it.copy(voicePhase=AiVoicePhase.PLANNING,isGenerating=true,lastInputWasAudio=isAudio,
            recognizedText=text,rawSttTranscript=if(isAudio)text else null,parsedIntent=null,placeValidation=AiPlaceValidation.Pending,
            dnaSelection=null,poiSelection=null,routeComparison=null,nluReview=emptyList(),streamedOutput="",
            jsonValid=null,parseError=null,errorMessage=null,weatherBriefing=null,weatherCompactSummary=null,weatherError=null,
            statusMessage="BERTino interpreta la richiesta...") }
        val started=System.nanoTime()
        try {
            val mapped=withContext(Dispatchers.IO) { nlu.infer(text) }
            val intent=mapped.intent.copy(rawSttTranscript=if(isAudio)text else null)
            if(intent.noAction) {
                _uiState.update { it.copy(voicePhase=AiVoicePhase.ERROR,isGenerating=false,jsonValid=true,
                    errorMessage="Nessun comando di navigazione riconosciuto.",statusMessage="Nessuna azione") }
                return
            }
            val elapsed=(System.nanoTime()-started)/1_000_000L
            val debug=JSONObject().apply {
                put("engine","BERTino V7.2")
                put("transcript",text)
                put("destination",intent.destination ?: JSONObject.NULL)
                put("waypoints",JSONArray(intent.waypoints))
                put("is_round_trip",intent.isRoundTrip)
                put("max_duration_min",intent.maxDurationMin ?: JSONObject.NULL)
                put("curvy_level",intent.curvyLevel.name)
                put("avoid_highways",intent.avoidHighways)
                put("asphalt_only",intent.asphaltOnly)
                put("prefer_hairpins",intent.preferHairpins)
                put("avoid_bad_weather",intent.avoidBadWeather)
                put("tourist_categories",JSONArray(intent.touristCategories))
                put("poi_category",intent.poiCategory ?: JSONObject.NULL)
                put("poi_stop_location",intent.poiStopLocation ?: JSONObject.NULL)
                put("service_along_route",intent.serviceAlongRoute)
                put("review",JSONArray(mapped.review))
                mapped.raw?.let { raw ->
                    put("raw_tags",JSONArray(raw.tags.sorted()))
                    put("mode_confidence",raw.modeConfidence)
                    put("raw_normalized_spans",JSONArray(raw.spans.map { s -> JSONObject().apply {
                        put("role",s.role);put("start_utf16",s.start);put("end_utf16",s.end);put("text",s.text)
                    } }))
                }
            }.toString(2)
            _uiState.update { it.copy(voicePhase=AiVoicePhase.DNA_SEARCHING,isGenerating=false,jsonValid=true,
                parsedIntent=intent,inferenceDurationMs=elapsed,nluReview=mapped.review,
                streamedOutput=debug,statusMessage="BERTino · $elapsed ms · verifica anteprima") }
            refreshPreviewEnrichmentAsync(intent)
        } catch(e: CancellationException) {
            _uiState.update { it.copy(isGenerating=false,voicePhase=AiVoicePhase.IDLE,parsedIntent=null) }
            throw e
        } catch(t: Throwable) {
            _uiState.update { it.copy(isGenerating=false,voicePhase=AiVoicePhase.ERROR,parsedIntent=null,jsonValid=false,
                errorMessage=t.message ?: "Errore motore BERTino",statusMessage="Errore NLU: nessun percorso avviato") }
        }
    }

    private suspend fun executeRouteStream(
        isAudio: Boolean,
        explicitPrompt: String?,
        sttHypotheses: List<String> = emptyList(),
        rawSttTranscript: String? = null,
        streamFactory: () -> Flow<AiStreamEvent>
    ) {
        val state = _uiState.value
        val buffer = StringBuilder()
        val immutableStt = rawSttTranscript?.trim()?.takeIf { it.isNotEmpty() }

        _uiState.update {
            it.copy(
                voicePhase = AiVoicePhase.PLANNING,
                isGenerating = true,
                lastInputWasAudio = isAudio,
                streamedOutput = "",
                inferenceDurationMs = 0L,
                jsonValid = null,
                parsedIntent = null,
                placeValidation = AiPlaceValidation.Pending,
                dnaSelection = null,
                poiSelection = null,
                routeComparison = null,
                rawSttTranscript = immutableStt,
                recognizedText = immutableStt ?: explicitPrompt,
                livePartialTranscript = "",
                sttHypotheses = sttHypotheses,
                isCopilotSelecting = false,
                isSearchingPoi = false,
                isComparingRoutes = false,
                isCheckingWeather = false,
                weatherCompactSummary = null,
                weatherBriefing = null,
                weatherError = null,
                parseError = null,
                errorMessage = null,
                statusMessage = if (isAudio) {
                    "Gemma sta pianificando il giro (${state.activeBackend?.label ?: state.selectedBackend.label})..."
                } else {
                    "Generazione in streaming (${state.activeBackend?.label ?: state.selectedBackend.label})..."
                }
            )
        }
        try {
            streamFactory().collect { event ->
                when (event) {
                    is AiStreamEvent.Chunk -> {
                        buffer.append(event.textChunk)
                        val partial = buffer.toString()
                        _uiState.update {
                            it.copy(
                                streamedOutput = partial,
                                inferenceDurationMs = event.elapsedMs
                            )
                        }
                    }
                    is AiStreamEvent.Completed -> {
                        val finalOutput = buffer.toString()
                        val parsed = MotoAiRouteParser.parse(
                            rawOutput = finalOutput,
                            rawSttTranscript = immutableStt
                        )
                        val intent = parsed.getOrNull()?.let {
                            MotoAiRouteParser.repairExplicitService(
                                it,
                                immutableStt ?: explicitPrompt ?: it.transcript
                            )
                        } ?: MotoAiRouteParser.fallbackFromRawRequest(immutableStt ?: explicitPrompt)
                        val displayTranscript = when {
                            immutableStt != null -> immutableStt
                            intent == null -> explicitPrompt
                            !explicitPrompt.isNullOrBlank() -> explicitPrompt
                            !intent.transcript.isNullOrBlank() -> intent.transcript
                            else -> buildReadableIntentFallback(intent)
                        }
                        _uiState.update {
                            it.copy(
                                voicePhase = if (intent != null) AiVoicePhase.DNA_SEARCHING else AiVoicePhase.ERROR,
                                isGenerating = false,
                                streamedOutput = finalOutput,
                                inferenceDurationMs = event.elapsedMs,
                                jsonValid = intent != null,
                                parsedIntent = intent,
                                placeValidation = AiPlaceValidation.Pending,
                                dnaSelection = null,
                                poiSelection = null,
                                routeComparison = null,
                                rawSttTranscript = immutableStt ?: it.rawSttTranscript,
                                recognizedText = displayTranscript,
                                parseError = if (intent == null) parsed.exceptionOrNull()?.message else null,
                                errorMessage = if (intent == null) {
                                    parsed.exceptionOrNull()?.message ?: "Risposta JSON non valida"
                                } else {
                                    null
                                },
                                statusMessage = "Completato in ${event.elapsedMs} ms"
                            )
                        }
                        if (intent != null) {
                            refreshPreviewEnrichmentAsync(intent)
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            _uiState.update {
                it.copy(
                    voicePhase = AiVoicePhase.IDLE,
                    isGenerating = false,
                    statusMessage = "Generazione annullata"
                )
            }
            throw e
        } catch (t: AiInferenceTimeoutException) {
            _uiState.update {
                it.copy(
                    voicePhase = AiVoicePhase.ERROR,
                    isGenerating = false,
                    errorMessage = t.message ?: "Tempo scaduto (25 s) durante l'elaborazione AI. Riprova.",
                    statusMessage = "Timeout AI (25 s)"
                )
            }
        } catch (t: Throwable) {
            _uiState.update {
                it.copy(
                    voicePhase = AiVoicePhase.ERROR,
                    isGenerating = false,
                    errorMessage = t.message ?: t::class.java.simpleName,
                    statusMessage = "Errore durante l'inferenza"
                )
            }
        }
    }

    private fun buildReadableIntentFallback(intent: AiRouteIntent): String {
        val base = when {
            !intent.hasRouteTarget -> "Nessuna richiesta di navigazione riconosciuta"
            intent.isRoundTrip -> buildString {
                append("Giro ad anello")
                intent.maxDurationMin?.let { append(" di $it min") }
                if (intent.poiCategory != null) {
                    val catLabel = MotoAiRouteParser.poiCategoryDisplayLabel(intent.poiCategory).lowercase()
                    val stopLabel = MotoAiRouteMapper.effectivePoiStopLocation(intent)
                    if (stopLabel.equals("MIDPOINT", ignoreCase = true) || stopLabel.isNullOrBlank()) {
                        append(" con sosta $catLabel a metà giro")
                    } else {
                        append(" con sosta $catLabel a $stopLabel")
                    }
                }
            }
            intent.poiCategory != null && intent.isIntermediatePoiStop && intent.destination != null -> {
                val stopLabel = MotoAiRouteMapper.effectivePoiStopLocation(intent)
                val catLabel = MotoAiRouteParser.poiCategoryDisplayLabel(intent.poiCategory).lowercase()
                if (stopLabel.equals("MIDPOINT", ignoreCase = true)) {
                    "${intent.destination} · sosta $catLabel a metà strada"
                } else {
                    "${intent.destination} · sosta $catLabel a ${stopLabel ?: ""}".trim()
                }
            }
            intent.poiCategory != null && intent.destination == null ->
                "${MotoAiRouteParser.poiCategoryDisplayLabel(intent.poiCategory)} nelle vicinanze"
            intent.poiCategory != null && intent.destination != null ->
                "${MotoAiRouteParser.poiCategoryDisplayLabel(intent.poiCategory)} vicino a ${intent.destination}"
            else -> intent.destination?.let { "Percorso verso $it" } ?: "Percorso personalizzato"
        }
        val stopQuery = MotoAiRouteMapper.effectivePoiStopLocation(intent)
        val filteredWaypoints = if ((intent.isIntermediatePoiStop || intent.isRoundTripPoiStop) && stopQuery != null) {
            intent.waypoints.filterNot { MotoAiRouteMapper.matchesStopLocationQuery(it, stopQuery) }
        } else {
            intent.waypoints
        }
        val via = if (filteredWaypoints.isNotEmpty()) {
            " passando da ${filteredWaypoints.joinToString(" → ")}"
        } else {
            ""
        }
        return "$base$via"
    }

    fun cancelInference() {
        voiceFlowJob?.cancel()
        generationJob?.cancel()
        dnaPreviewJob?.cancel()
        aiEngine.cancelGeneration()
        _uiState.update {
            it.copy(
                voicePhase = AiVoicePhase.IDLE,
                isGenerating = false,
                isCopilotSelecting = false,
                isSearchingPoi = false,
                isComparingRoutes = false,
                placeValidation = AiPlaceValidation.Pending,
                statusMessage = "Generazione annullata"
            )
        }
    }

    fun releaseForModelDeletion() {
        if (useNlu) return // NLU bundle is an immutable debug APK asset; deletion refers to Gemma only.
        cancelAudioRecording()
        voiceFlowJob?.cancel()
        weatherCheckJob?.cancel()
        dnaPreviewJob?.cancel()
        initJob?.cancel()
        warmUpJob?.cancel()
        generationJob?.cancel()
        aiEngine.cancelGeneration()
        viewModelScope.launch {
            aiEngine.unloadForDeletion()
            refreshModelAvailabilityAsync()
        }
        _uiState.update {
            it.copy(
                modelInstalled = false,
                modelSizeMb = 0L,
                modelState = AiModelState.NotDownloaded,
                voicePhase = AiVoicePhase.IDLE,
                initState = AiEngineInitState.UNINITIALIZED,
                activeBackend = null,
                usedCpuFallback = false,
                fallbackReason = null,
                initDurationMs = null,
                isGenerating = false,
                isCopilotSelecting = false,
                isSearchingPoi = false,
                isComparingRoutes = false,
                isCheckingWeather = false,
                parsedIntent = null,
                placeValidation = AiPlaceValidation.Pending,
                dnaSelection = null,
                poiSelection = null,
                routeComparison = null,
                rawSttTranscript = null,
                recognizedText = null,
                livePartialTranscript = "",
                sttHypotheses = emptyList(),
                weatherCompactSummary = null,
                weatherBriefing = null,
                weatherError = null,
                parseError = null,
                jsonValid = null,
                statusMessage = "Modello eliminato"
            )
        }
    }

    override fun onCleared() {
        cancelAudioRecording()
        voiceFlowJob?.cancel()
        weatherCheckJob?.cancel()
        dnaPreviewJob?.cancel()
        initJob?.cancel()
        warmUpJob?.cancel()
        generationJob?.cancel()
        aiEngine.cancelGeneration()
        speechRecognizer.cancel()
        super.onCleared()
    }
}

class MotoAiTestViewModelFactory(private val context: Context) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MotoAiTestViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return MotoAiTestViewModel(context.applicationContext) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
