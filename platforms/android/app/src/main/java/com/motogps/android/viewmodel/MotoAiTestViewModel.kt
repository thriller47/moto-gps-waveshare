package com.motogps.android.viewmodel

import com.motogps.android.diagnostics.AiPipelineTrace

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.motogps.android.ai.AiDnaSelection
import com.motogps.android.ai.AiModelState
import com.motogps.android.ai.AiPoiSelection
import com.motogps.android.ai.AiPlaceValidation
import com.motogps.android.ai.AiRouteComparison
import com.motogps.android.ai.AiRouteIntent
import com.motogps.android.ai.C7AndroidBridge
import com.motogps.android.ai.C7Runtime
import com.motogps.android.ai.C7RouteContext
import com.motogps.android.ai.NluMapped
import com.motogps.android.ai.ContextualNlu
import com.motogps.android.ai.ContextualRouteCommand
import com.motogps.android.ai.MotoNluEngine
import com.motogps.android.ai.OperationalNluOwner
import com.motogps.android.ai.MotoAiRouteMapper
import com.motogps.android.ai.MotoAiRouteParser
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

data class TouristZone(val category: String, val center: PlaceSearchResult?)

data class MotoAiTestUiState(
    val touristZone: TouristZone? = null,
    val c7Enabled: Boolean = false,
    val c7RouteContext: C7RouteContext? = null,
    val c7ProfileChange: com.motogps.android.ai.C7ProfileChange? = null,
    val modelState: AiModelState = AiModelState.Idle,
    val voicePhase: AiVoicePhase = AiVoicePhase.IDLE,
    val modelInstalled: Boolean = false,
    val modelSizeMb: Long = 0L,
    val initState: AiEngineInitState = AiEngineInitState.UNINITIALIZED,
    val promptText: String = "",
    val rawSttTranscript: String? = null,
    val recognizedText: String? = null,
    val livePartialTranscript: String = "",
    val voiceOptions: List<String> = emptyList(),
    val placeOptions: List<PlaceSearchResult> = emptyList(),
    val placeQuery: String = "",
    val selectedPlaces: Map<String,PlaceSearchResult> = emptyMap(),
    val sttHypotheses: List<String> = emptyList(),
    val isRecordingAudio: Boolean = false,
    val recordingSeconds: Int = 0,
    val voiceMaxDurationSeconds: Int = MotoSttSegmentAccumulator.MAX_SESSION_DURATION_SECONDS,
    val lastInputWasAudio: Boolean = false,
    val isGenerating: Boolean = false,
    val streamedOutput: String = "",
    val inferenceDurationMs: Long? = null,
    val jsonValid: Boolean? = null,
    val parsedIntent: AiRouteIntent? = null,
    val contextualCommand: ContextualRouteCommand? = null,
    val placeValidation: AiPlaceValidation = AiPlaceValidation.Pending,
    val dnaSelection: AiDnaSelection? = null,
    val poiSelection: AiPoiSelection? = null,
    val routeComparison: AiRouteComparison? = null,
    val isSelectingDna: Boolean = false,
    val isSearchingPoi: Boolean = false,
    val isComparingRoutes: Boolean = false,
    val isCheckingWeather: Boolean = false,
    val weatherCompactSummary: String? = null,
    val weatherBriefing: String? = null,
    val weatherError: String? = null,
    val parseError: String? = null,
    val statusMessage: String = "Modello non inizializzato",
    val errorMessage: String? = null,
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
    private val speechRecognizer = MotoSpeechRecognizerHelper(appContext)
    private var nlu: OperationalNluOwner<MotoNluEngine>? = null
    private var nluDisposed = false
    private fun operationalNlu(): OperationalNluOwner<MotoNluEngine> {
        if (nluDisposed) throw CancellationException("ViewModel NLU dismesso")
        return nlu ?: OperationalNluOwner { MotoNluEngine(appContext) }.also { nlu = it }
    }

    private fun retireOperationalNlu() {
        nlu?.retire()
        nlu = null
    }
    private val c1062Shadow = com.motogps.android.ai.C1062Shadow(appContext)

    internal fun bindShadowPreferences(value: StateFlow<com.motogps.android.routing.RoutePreferences>) =
        c1062Shadow.setPreferencesSource { value.value }

    private var generationJob: Job? = null
    private var audioRecordingJob: Job? = null
    private var voiceFlowJob: Job? = null
    private var dnaPreviewJob: Job? = null
    private var weatherCheckJob: Job? = null

    @Volatile
    private var activeSpeechStt: Boolean = false

    @Volatile
    private var currentCenterLocation: Pair<Double, Double>? = null

    private val enginePrefs = appContext.getSharedPreferences("motonlu_engine", Context.MODE_PRIVATE)
    private val _uiState = MutableStateFlow(MotoAiTestUiState(c7Enabled = enginePrefs.getBoolean("c7_enabled", false)))
    val uiState: StateFlow<MotoAiTestUiState> = _uiState.asStateFlow()

    init {
        refreshModelAvailability()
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

    fun setC7Enabled(enabled: Boolean) {
        val s = _uiState.value
        if (s.c7Enabled == enabled || s.isRecordingAudio || s.isGenerating ||
            voiceFlowJob?.isActive == true || generationJob?.isActive == true ||
            dnaPreviewJob?.isActive == true || weatherCheckJob?.isActive == true) return
        if (enabled) {
            retireOperationalNlu()
            c1062Shadow.invalidate()
        } else c1062Shadow.close()
        enginePrefs.edit().putBoolean("c7_enabled", enabled).apply()
        _uiState.value = MotoAiTestUiState(c7Enabled = enabled)
        refreshModelAvailability()
    }

    private suspend fun refreshModelAvailabilityAsync(): AiModelState {
        val c7 = _uiState.value.c7Enabled
        if (c7) {
            _uiState.update { it.copy(modelState=AiModelState.Ready, initState=AiEngineInitState.READY,
                modelInstalled=true, modelSizeMb=0L, statusMessage="C7b.6.3 sperimentale · parser locale") }
            return AiModelState.Ready
        }
        val bytes = withContext(Dispatchers.IO) {
            if (MotoNluEngine.available(appContext)) MotoNluEngine.bytes(appContext) else 0L
        }
        if (_uiState.value.c7Enabled != c7) return AiModelState.Ready
        val present = bytes > 0L
        val availability = if (present) AiModelState.Ready else AiModelState.NotDownloaded
        _uiState.update { it.copy(
            modelState=availability,
            initState=if(present) AiEngineInitState.READY else AiEngineInitState.UNINITIALIZED,
            modelInstalled=present, modelSizeMb=bytes/1048576L,
            statusMessage=if(present) "BERTino V7.2 · verifica al primo comando" else "Bundle BERTino assente dall'APK"
        ) }
        return availability
    }

    fun refreshModelAvailability() {
        viewModelScope.launch {
            refreshModelAvailabilityAsync()
        }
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

    fun initializeModel() = refreshModelAvailability()

    fun resetSession() {
        c1062Shadow.invalidate()
        cancelAudioRecording()
        voiceFlowJob?.cancel()
        weatherCheckJob?.cancel()
        dnaPreviewJob?.cancel()
        generationJob?.cancel()

        viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        voicePhase = AiVoicePhase.IDLE,
                        isGenerating = false,
                        isSelectingDna = false,
                        isSearchingPoi = false,
                        isComparingRoutes = false,
                        isCheckingWeather = false,
                        streamedOutput = "",
                        inferenceDurationMs = null,
                        jsonValid = null,
                        parsedIntent = null, c7RouteContext = null, c7ProfileChange = null, touristZone = null,
                        placeValidation = AiPlaceValidation.Pending,
                        dnaSelection = null,
                        poiSelection = null,
                        routeComparison = null,
                        rawSttTranscript = null,
                        recognizedText = null,
                        livePartialTranscript = "",
                        sttHypotheses = emptyList(), voiceOptions = emptyList(), placeOptions = emptyList(), selectedPlaces = emptyMap(),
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
        if (!state.modelInstalled || state.isGenerating || state.isRecordingAudio) {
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
            executeNlu(prompt, false)
        }
    }

    private fun cancelActiveWorkForNewRecording(): Pair<Job?, Job?> {
        c1062Shadow.invalidate()
        val previousAudioJob = audioRecordingJob
        val previousVoiceJob = voiceFlowJob
        audioRecordingJob = null
        voiceFlowJob = null
        weatherCheckJob?.cancel()
        dnaPreviewJob?.cancel()
        generationJob?.cancel()
        previousAudioJob?.cancel()
        previousVoiceJob?.cancel()
        activeSpeechStt = false
        speechRecognizer.cancel()
        return previousAudioJob to previousVoiceJob
    }

    private suspend fun joinPreviousVoiceJobs(previousJobs: Pair<Job?, Job?>) {
        previousJobs.first?.join()
        previousJobs.second?.join()
    }

    /** Start Android speech recognition only when the bundled NLU is available. */
    fun startVoiceSheetFlow(forceRetryInit: Boolean = false, contextual: Boolean = false) {
        val previousVoiceJobs = cancelActiveWorkForNewRecording()
        // Clear any previous confirmed interpretation before a new sheet can render it.
        _uiState.update { it.copy(parsedIntent = null, c7RouteContext = null, c7ProfileChange = null, touristZone = null, contextualCommand = null,
            voicePhase = AiVoicePhase.IDLE, errorMessage = null, parseError = null) }

        voiceFlowJob = viewModelScope.launch {
            joinPreviousVoiceJobs(previousVoiceJobs)
            _uiState.update {
                it.copy(
                    voicePhase = AiVoicePhase.IDLE,
                    isRecordingAudio = false,
                    recordingSeconds = 0,
                    voiceMaxDurationSeconds = MotoSttSegmentAccumulator.MAX_SESSION_DURATION_SECONDS,
                    isGenerating = false,
                    isSelectingDna = false,
                    isSearchingPoi = false,
                    isComparingRoutes = false,
                    isCheckingWeather = false,
                    streamedOutput = "",
                    inferenceDurationMs = null,
                    jsonValid = null,
                    parsedIntent = null, c7RouteContext = null, c7ProfileChange = null, touristZone = null,
                    contextualCommand = null,
                    placeValidation = AiPlaceValidation.Pending,
                    dnaSelection = null,
                    poiSelection = null,
                    routeComparison = null,
                    rawSttTranscript = null,
                    recognizedText = null,
                    livePartialTranscript = "",
                    sttHypotheses = emptyList(), voiceOptions = emptyList(), placeOptions = emptyList(), selectedPlaces = emptyMap(),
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

            if (androidx.core.content.ContextCompat.checkSelfPermission(appContext, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                onAudioPermissionDenied()
                _uiState.update { it.copy(voicePhase = AiVoicePhase.ERROR) }
                return@launch
            }

            recordAndProcessVoiceInternal(contextual)
        }
    }

    fun stopVoiceRecordingAndProcess() {
        if (!_uiState.value.isRecordingAudio) return
        if (activeSpeechStt) {
            speechRecognizer.stopListening()
            _uiState.update {
                it.copy(statusMessage = "Finalizzazione trascrizione vocale...")
            }
        }
    }

    fun dismissVoiceSheet() {
        c1062Shadow.invalidate()
        cancelAudioRecording()
        voiceFlowJob?.cancel()
        voiceFlowJob = null
        generationJob?.cancel()
        generationJob = null
        dnaPreviewJob?.cancel()
        dnaPreviewJob = null
        weatherCheckJob?.cancel()
        weatherCheckJob = null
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
                contextualCommand = null,
                c7RouteContext = null, c7ProfileChange = null, touristZone = null,
                parsedIntent = if (it.c7Enabled) null else it.parsedIntent,
                isRecordingAudio = false,
                recordingSeconds = 0,
                livePartialTranscript = "",
                isGenerating = false,
                isSelectingDna = false,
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
        if (!state.modelInstalled || state.isGenerating) {
            return
        }
        if (androidx.core.content.ContextCompat.checkSelfPermission(appContext, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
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
                    parsedIntent = null, c7RouteContext = null, c7ProfileChange = null, touristZone = null,
                    contextualCommand = null,
                    placeValidation = AiPlaceValidation.Pending,
                    dnaSelection = null,
                    poiSelection = null,
                    routeComparison = null,
                    rawSttTranscript = null,
                    recognizedText = null,
                    livePartialTranscript = "",
                    sttHypotheses = emptyList(), voiceOptions = emptyList(), placeOptions = emptyList(), selectedPlaces = emptyMap(),
                    isSelectingDna = false,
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
                preserveSegmentAlternatives = _uiState.value.c7Enabled,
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
                onError = { _, message ->
                    activeSpeechStt = false
                    if (cont.isActive) {
                        cont.resumeWith(Result.failure(IllegalStateException(message)))
                    }
                }
            )
        }

    private suspend fun recordAndProcessVoiceInternal(contextual: Boolean = false) {
        if (!speechRecognizer.isAvailable()) {
            _uiState.update { it.copy(voicePhase=AiVoicePhase.ERROR,isRecordingAudio=false,recordingSeconds=0,
                errorMessage="Dettatura Android non disponibile. Usa il comando testuale nella schermata diagnostica.",
                statusMessage="Nessuna trascrizione STT",livePartialTranscript="") }
            return
        }
        val initialMaxSeconds = MotoSttSegmentAccumulator.MAX_SESSION_DURATION_SECONDS
        _uiState.update {
            it.copy(
                voicePhase = AiVoicePhase.LISTENING,
                isRecordingAudio = true,
                recordingSeconds = 0,
                voiceMaxDurationSeconds = initialMaxSeconds,
                livePartialTranscript = "",
                sttHypotheses = emptyList(), voiceOptions = emptyList(), placeOptions = emptyList(), selectedPlaces = emptyMap(),
                statusMessage = "In ascolto (puoi fare brevi pause · max $initialMaxSeconds s)..."
            )
        }
        try {
            val elapsedTimerJob = viewModelScope.launch {
                for (sec in 1..initialMaxSeconds) {
                    delay(1_000L)
                    if (!_uiState.value.isRecordingAudio || !activeSpeechStt) break
                    _uiState.update { it.copy(recordingSeconds = sec) }
                }
            }
            val sttHypotheses = try {
                captureSttHypothesesAsync()
            } finally {
                activeSpeechStt = false
                elapsedTimerJob.cancel()
            }
            if (sttHypotheses.isEmpty()) {
                _uiState.update { it.copy(voicePhase=AiVoicePhase.ERROR,isRecordingAudio=false,recordingSeconds=0,
                    errorMessage="Nessuna trascrizione STT: ripeti il comando.",
                    statusMessage="Nessuna trascrizione STT",livePartialTranscript="") }
                return
            }
            val primaryHypothesis = sttHypotheses.first()
            _uiState.update {
                it.copy(isRecordingAudio=false,recordingSeconds=0,livePartialTranscript="",
                    sttHypotheses=sttHypotheses,rawSttTranscript=primaryHypothesis,recognizedText=primaryHypothesis)
            }
            if (!currentCoroutineContextActive()) return
            if (_uiState.value.c7Enabled) {
                val choice = withContext(Dispatchers.Default) {
                    com.motogps.android.ai.C7SpeechHypotheses.select(sttHypotheses, contextual)
                }
                if (speechRecognizer.singleSegmentResult) {
                    _uiState.update { it.copy(voiceOptions = sttHypotheses.distinctBy { h ->
                        C7Runtime.normalizedInput(h)
                    }.take(3)) }
                }
                executeNlu(choice.text, true, contextual, primaryHypothesis, choice.reason)
            } else executeNlu(primaryHypothesis, true, contextual)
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

    private suspend fun currentCoroutineContextActive(): Boolean =
        kotlinx.coroutines.currentCoroutineContext().isActive

    fun cancelAudioRecording() {
        activeSpeechStt = false
        speechRecognizer.cancel()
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
     * max gusts, snow and fog indicators, with the deterministic compact summary.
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
                _uiState.update { current ->
                    if (current.parsedIntent == intent) {
                        current.copy(
                            isCheckingWeather = false,
                            weatherCompactSummary = compact,
                            weatherBriefing = if (complete) compact else null,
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
        val trace=AiPipelineTrace.forIntent(intent) ?: AiPipelineTrace.newRequest("ai_refresh").also {
            AiPipelineTrace.attach(intent,it)
        }
        withContext(AiPipelineTrace.context(trace,"preflight")) {
            AiPipelineTrace.measure("AI_PREFLIGHT") { refreshPreviewEnrichmentBody(intent) }
            val state=_uiState.value
            AiPipelineTrace.event("AI_PREFLIGHT_RESULT","phase_result=${state.voicePhase.name} current=${state.parsedIntent==intent}")
        }
    }

    private suspend fun refreshPreviewEnrichmentBody(intent: AiRouteIntent) {
        if (_uiState.value.parsedIntent != intent) return
        val center = currentCenterLocation
        AiPipelineTrace.scope()?.request?.setAnchor(center)
        _uiState.update { state ->
            if (state.parsedIntent == intent) state.copy(
                placeValidation = AiPlaceValidation.Pending,
                voicePhase = AiVoicePhase.DNA_SEARCHING
            ) else state
        }
        suspend fun searchPlaces(query: String, bias: Pair<Double, Double>?): List<PlaceSearchResult> {
            val ctx = _uiState.value.c7RouteContext?.takeIf { it.intent == intent }
            val pinned = ctx?.selectedPlaces?.get(query) ?: ctx?.bareTarget?.takeIf { query == intent.destination }
            return if (pinned != null) listOf(pinned)
            else OfflinePhotonPlaceSearch.searchHybridPlaces(appContext, query, bias)
        }
        val validation = withContext(Dispatchers.IO) {
            AiPipelineTrace.measure("AI_VALIDATE","stops=${intent.waypoints.size}") {
                MotoAiRouteMapper.validateExplicitPlaces(intent, center, ::searchPlaces)
            }
        }
        if (validation !is AiPlaceValidation.Resolved) {
            _uiState.update { state ->
                if (state.parsedIntent == intent) state.copy(
                    placeValidation = validation,
                    dnaSelection = null,
                    poiSelection = null,
                    routeComparison = null,
                    isSelectingDna = false,
                    isSearchingPoi = false,
                    isComparingRoutes = false,
                    voicePhase = AiVoicePhase.ERROR
                ) else state
            }
            return
        }
        if (_uiState.value.parsedIntent != intent) return
        val freeC7Explorer = _uiState.value.c7Enabled &&
            (MotoAiRouteMapper.isFreeExplorerRequest(intent) || MotoAiRouteMapper.isWeatherExplorerRequest(intent))
        val needsDna = !freeC7Explorer && intent.hasRouteTarget && center != null && (
            MotoAiRouteMapper.isExploratoryRequest(intent) ||
                intent.preferHairpins ||
                intent.avoidBadWeather ||
                intent.touristCategories.isNotEmpty()
            )
        val needsPoi = intent.hasRouteTarget && intent.poiCategory != null
        val needsComparison = intent.supportsHighwayComparison && center != null &&
            !_uiState.value.c7Enabled

        if (!needsDna && !needsPoi && !needsComparison) {
            _uiState.update { state ->
                if (state.parsedIntent == intent) {
                    state.copy(
                        isSelectingDna = false,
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

        _uiState.update { state ->
            if (state.parsedIntent == intent) {
                state.copy(
                    isSelectingDna = needsDna,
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
                            centerLon = dnaCenter.second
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
                            searchPlaces(query, bias)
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
                                searchPlaces(query, bias)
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

        if (needsPoi) {
            val ctx = _uiState.value.c7RouteContext?.takeIf { it.intent == intent }
            val pinned = intent.destination?.let { it in ctx?.selectedPlaces.orEmpty() } == true
            AiPipelineTrace.event("AI_POI_RESULT",
                "named=${!intent.destination.isNullOrBlank()} near=${intent.nearbyNamedAnchor} pinned=$pinned candidates=${poiSelection?.candidates?.size ?: 0} selected=${poiSelection?.selectedPlace != null} index=${poiSelection?.indexAvailable == true} error=${poiSelection?.errorMessage != null}")
        }
        _uiState.update { state ->
            if (state.parsedIntent == intent) {
                state.copy(
                    dnaSelection = selection?.takeIf {
                        it.hasAny || it.weatherOfflineNotice != null || it.weatherResidualWarning != null
                    },
                    poiSelection = poiSelection,
                    routeComparison = comparisonSelection,
                    isSelectingDna = false,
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

    private class ChoosePlace(val query: String, val choices: List<PlaceSearchResult>) :
        IllegalArgumentException("Più località chiamate «$query». Scegli quella corretta.")

    fun chooseVoiceOption(value: String, place: PlaceSearchResult?, contextual: Boolean) {
        val state = _uiState.value
        if (!state.c7Enabled || state.isGenerating || state.isRecordingAudio || state.voicePhase != AiVoicePhase.ERROR) return
        if (place == null && value !in state.voiceOptions) return
        if (place != null && (value != state.placeQuery || place !in state.placeOptions)) return
        val text = if (place == null) value else state.recognizedText ?: return
        val chosen = if (place == null) emptyMap() else state.selectedPlaces + (value to place)
        dnaPreviewJob?.cancel()
        generationJob?.cancel()
        generationJob = viewModelScope.launch {
            executeNlu(text, state.lastInputWasAudio, contextual, state.rawSttTranscript, "manual", chosen)
        }
    }

    private val stopMemory by lazy { StopMemory(appContext) }

    private suspend fun executeNlu(text: String, isAudio: Boolean, contextual: Boolean = false,
        rawAudioText: String? = null, sttSelection: String? = null, chosen: Map<String,PlaceSearchResult> = emptyMap()) {
        val rawAudio = if (isAudio) rawAudioText ?: text else null
        fun JSONObject.withStt(): JSONObject = apply {
            if (isAudio && sttSelection != null) {
                put("raw_stt_transcript", rawAudio)
                put("stt_hypotheses", JSONArray(_uiState.value.sttHypotheses))
                put("stt_selection", sttSelection)
            }
        }
        val c7 = _uiState.value.c7Enabled
        // Capture the current owner on Main before dispatch. A cancelled old
        // request must never lazily create a session in a replacement owner.
        val operational = if (!c7 && !contextual) operationalNlu() else null
        val shadow = if (c7) runCatching { c1062Shadow.begin(text, contextual) }.getOrNull() else null
        _uiState.update { it.copy(voicePhase=AiVoicePhase.PLANNING,isGenerating=true,lastInputWasAudio=isAudio,
            placeOptions=emptyList(),selectedPlaces=chosen,placeQuery="",
            recognizedText=text,rawSttTranscript=rawAudio,parsedIntent=null,c7RouteContext=null,c7ProfileChange = null, touristZone = null,contextualCommand=null,
            placeValidation=AiPlaceValidation.Pending,
            dnaSelection=null,poiSelection=null,routeComparison=null,nluReview=emptyList(),streamedOutput="",
            jsonValid=null,parseError=null,errorMessage=null,weatherBriefing=null,weatherCompactSummary=null,weatherError=null,
            statusMessage=if(c7) "C7 interpreta la richiesta..." else "BERTino interpreta la richiesta...") }
        val trace=AiPipelineTrace.newRequest(if(isAudio) "voice" else "ai_text")
        val started=System.nanoTime()
        try {
            if (contextual) {
                // Explicit editor context: never reinterpret an unsupported
                // edit as a fresh V7.2 navigation request.
                val command = if(c7) {
                    val edit = try { C7Runtime.edit(text) } catch (e: IllegalArgumentException) {
                        runCatching { shadow?.editorRefusal() }
                        throw e
                    }
                    runCatching { shadow?.editor(edit) }
                    if (edit is ContextualRouteCommand.FindStop) {
                        val spec = C7AndroidBridge.proposal(C7Runtime.normalizedInput(text),true) as C7AndroidBridge.Proposal.EditStop
                        ContextualRouteCommand.FindStop(stopMemory.read(edit.request.kind).applyTo(edit.request,spec.request.explicitBudget))
                    } else edit
                }
                    else ContextualNlu.parse(text)
                val elapsed = (System.nanoTime() - started) / 1_000_000L
                _uiState.update { it.copy(
                    contextualCommand = command, voicePhase = AiVoicePhase.READY,
                    isGenerating = false, jsonValid = true, inferenceDurationMs = elapsed,
                    statusMessage = "Comando contestuale · verifica prima di confermare",
                    streamedOutput = JSONObject().put("engine", if(c7) "C7" else "SI4 contextual grammar")
                        .put("transcript", text).put("command", command.summary()).withStt().toString(2)
                ) }
                return
            }
            if (c7) {
                val change = com.motogps.android.ai.C7ProfilePolicy.parse(text)
                if (change != null) {
                    runCatching { shadow?.profile(change) }
                    _uiState.update { it.copy(c7ProfileChange=change,voicePhase=AiVoicePhase.READY,
                        isGenerating=false,jsonValid=true,statusMessage="Conferma il nuovo profilo predefinito",
                        streamedOutput=JSONObject().put("engine","C7").put("profile_change",change.summary()).withStt().toString(2)) }
                    return
                }
            }
            if (c7) {
                val search = com.motogps.android.ai.C7TouristSearch.parse(text)
                if (search != null) {
                    runCatching { shadow?.tourist(search) }
                    val center = search.town?.let { query ->
                        chosen[query] ?: withContext(Dispatchers.IO) {
                            val options = OfflinePhotonPlaceSearch.exactC7Options(appContext, query)
                            if (options.size > 1) throw ChoosePlace(query, options)
                            options.singleOrNull() ?: throw IllegalArgumentException(
                                "Località «$query» non trovata nell'indice offline. Ripeti il nome.")
                        }
                    }
                    _uiState.update { it.copy(touristZone = TouristZone(search.category, center),
                        voicePhase = AiVoicePhase.READY, isGenerating = false, jsonValid = true,
                        statusMessage = "Conferma la ricerca turistica",
                        streamedOutput = JSONObject().put("engine","C7").put("zone",search.category)
                            .put("center",search.town ?: "GPS").withStt().toString(2)) }
                    return
                }
            }
            var explicitPreferences: Set<String> = emptySet()
            var requiredStop: SmartStopRequest? = null
            var bareTarget: PlaceSearchResult? = null
            var confirmedPoiCenter: Pair<String,PlaceSearchResult>? = null
            var clarification: String? = null
            val mapped=withContext(Dispatchers.IO+AiPipelineTrace.context(trace,"nlu")) {
                AiPipelineTrace.measure("AI_NLU") {
                    if (!c7) checkNotNull(operational).useResource { it.infer(text) } else {
                        fun exact(query: String): PlaceSearchResult? {
                            chosen[query]?.let { return it }
                            val options = OfflinePhotonPlaceSearch.exactC7Options(appContext,query)
                            if (options.size > 1) throw ChoosePlace(query, options)
                            return options.singleOrNull()
                        }
                        val proposal = C7Runtime.routeProposal(text,
                            exact = { OfflinePhotonPlaceSearch.exactC7Locality(appContext,it) },
                            streetConflict = { town, street ->
                                OfflinePhotonPlaceSearch.c7StreetConflict(appContext,town,street)
                            },
                            localityCount = { OfflinePhotonPlaceSearch.exactC7Options(appContext,it).size })
                        runCatching { shadow?.route(proposal) }
                        val candidate = when(proposal) {
                            is C7AndroidBridge.Proposal.Route -> { explicitPreferences=proposal.explicitPreferences; proposal.intent }
                            is C7AndroidBridge.Proposal.RouteWithStop -> {
                                explicitPreferences=proposal.explicitPreferences
                                val request = C7Runtime.stop(proposal.pendingStop, ::exact)
                                requiredStop = stopMemory.read(request.kind).applyTo(request,proposal.pendingStop.explicitBudget)
                                proposal.baseIntent
                            }
                            is C7AndroidBridge.Proposal.BareLocality -> {
                                bareTarget = exact(proposal.query)
                                require(bareTarget != null) { "Località non univoca nell'indice offline: indica la destinazione completa." }
                                AiRouteIntent(destination=proposal.query,avoidHighways=false,curvyLevel=com.motogps.android.ai.CurvyLevel.LOW,
                                    isRoundTrip=false,maxDurationMin=null,transcript=text)
                            }
                            is C7AndroidBridge.Proposal.Clarify -> {
                                clarification = C7Runtime.clarification(text, proposal.reason)
                                AiPipelineTrace.event("AI_NLU_CLARIFY","reason=${proposal.reason}")
                                return@measure null
                            }
                            else -> throw IllegalArgumentException("Apri prima un itinerario da modificare")
                        }
                        // A named direct POI has a search centre, not a city
                        // destination. Prefer the same exact settlement selection
                        // as tourist search; retain address/landmark fallback.
                        if (!candidate.isRoundTrip && candidate.poiCategory != null &&
                            !candidate.isIntermediatePoiStop) {
                            candidate.destination?.let { query ->
                                exact(query)?.let { confirmedPoiCenter = query to it }
                            }
                        }
                        if (!candidate.isRoundTrip && candidate.poiCategory == null) {
                            for (name in candidate.waypoints + listOfNotNull(candidate.destination)) {
                                if (name.all { it.isLetter() || it == ' ' }) exact(name)
                            }
                        }
                        NluMapped(candidate, emptyList())
                    }
                }
            }
            if (mapped == null) {
                _uiState.update { it.copy(voicePhase=AiVoicePhase.ERROR,isGenerating=false,jsonValid=false,
                    errorMessage=clarification ?: "Ripeti la richiesta.",
                    statusMessage="Richiesta da chiarire · nessun percorso avviato",
                    streamedOutput=JSONObject().put("engine","C7").put("transcript",text)
                        .put("clarification",clarification ?: "Ripeti la richiesta.").withStt().toString(2)) }
                return
            }
            val intent=mapped.intent.copy(rawSttTranscript=rawAudio,
                transcript=if(c7) text else mapped.intent.transcript)
            val c7Context = if(c7) C7RouteContext(intent,requiredStop,bareTarget,explicitPreferences,
                confirmedPoiCenter?.let { chosen + it } ?: chosen) else null
            AiPipelineTrace.attach(intent,trace)
            if(intent.noAction) {
                _uiState.update { it.copy(voicePhase=AiVoicePhase.ERROR,isGenerating=false,jsonValid=true,
                    errorMessage="Nessun comando di navigazione riconosciuto.",statusMessage="Nessuna azione") }
                return
            }
            val elapsed=(System.nanoTime()-started)/1_000_000L
            val debug=JSONObject().apply {
                put("engine",if(c7) "C7" else "BERTino V7.2")
                requiredStop?.let { put("required_stop", ContextualRouteCommand.FindStop(it).summary()) }
                put("transcript",text)
                put("destination",intent.destination ?: JSONObject.NULL)
                put("waypoints",JSONArray(intent.waypoints))
                put("is_round_trip",intent.isRoundTrip)
                put("max_duration_min",intent.maxDurationMin ?: JSONObject.NULL)
                put("target_distance_km",intent.targetDistanceKm ?: JSONObject.NULL)
                put("curvy_level",intent.curvyLevel.name)
                put("avoid_highways",intent.avoidHighways)
                put("asphalt_only",intent.asphaltOnly)
                put("prefer_hairpins",intent.preferHairpins)
                put("avoid_bad_weather",intent.avoidBadWeather)
                put("tourist_categories",JSONArray(intent.touristCategories))
                put("poi_category",intent.poiCategory ?: JSONObject.NULL)
                if (c7) put("nearby_named_anchor",intent.nearbyNamedAnchor)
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
            }.withStt().toString(2)
            _uiState.update { it.copy(voicePhase=AiVoicePhase.DNA_SEARCHING,isGenerating=false,jsonValid=true,
                parsedIntent=intent,c7RouteContext=c7Context,inferenceDurationMs=elapsed,nluReview=mapped.review,
                streamedOutput=debug,statusMessage="${if(c7) "C7" else "BERTino"} · $elapsed ms · verifica anteprima") }
            refreshPreviewEnrichmentAsync(intent)
        } catch(e: CancellationException) {
            runCatching { shadow?.cancel() }
            _uiState.update { it.copy(isGenerating=false,voicePhase=AiVoicePhase.IDLE,parsedIntent=null,c7RouteContext=null,c7ProfileChange=null,touristZone=null) }
            throw e
        } catch(t: Throwable) {
            runCatching { shadow?.unavailable() }
            _uiState.update { it.copy(isGenerating=false,voicePhase=AiVoicePhase.ERROR,parsedIntent=null,c7RouteContext=null,c7ProfileChange = null, touristZone = null,jsonValid=false,
                placeOptions=(t as? ChoosePlace)?.choices.orEmpty(), placeQuery=(t as? ChoosePlace)?.query.orEmpty(),
                streamedOutput=if (c7 && isAudio) JSONObject().put("engine","C7").put("transcript",text)
                    .put("error",t.message ?: "Errore NLU").withStt().toString(2) else it.streamedOutput,
                errorMessage=t.message ?: "Errore motore BERTino",statusMessage="Errore NLU: nessun percorso avviato") }
        }
    }

    fun cancelInference() {
        c1062Shadow.invalidate()
        voiceFlowJob?.cancel()
        generationJob?.cancel()
        dnaPreviewJob?.cancel()
        _uiState.update {
            it.copy(
                voicePhase = AiVoicePhase.IDLE,
                isGenerating = false,
                isSelectingDna = false,
                isSearchingPoi = false,
                isComparingRoutes = false,
                placeValidation = AiPlaceValidation.Pending,
                c7RouteContext = null, c7ProfileChange = null, touristZone = null,
                parsedIntent = if (it.c7Enabled) null else it.parsedIntent,
                statusMessage = "Generazione annullata"
            )
        }
    }

    override fun onCleared() {
        nluDisposed = true
        retireOperationalNlu()
        c1062Shadow.close()
        cancelAudioRecording()
        voiceFlowJob?.cancel()
        weatherCheckJob?.cancel()
        dnaPreviewJob?.cancel()
        generationJob?.cancel()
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
