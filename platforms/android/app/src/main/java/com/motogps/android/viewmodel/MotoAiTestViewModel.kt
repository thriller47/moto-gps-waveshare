package com.motogps.android.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.motogps.android.ai.AiBackend
import com.motogps.android.ai.AiDnaSelection
import com.motogps.android.ai.AiRouteIntent
import com.motogps.android.ai.AiStreamEvent
import com.motogps.android.ai.MotoAiEngine
import com.motogps.android.ai.MotoAiModelStorage
import com.motogps.android.ai.MotoAiRouteMapper
import com.motogps.android.ai.MotoAiRouteParser
import com.motogps.android.ai.MotoAudioRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AiEngineInitState {
    UNINITIALIZED,
    INITIALIZING,
    READY,
    ERROR
}

data class MotoAiTestUiState(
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
    val isRecordingAudio: Boolean = false,
    val recordingSeconds: Int = 0,
    val lastInputWasAudio: Boolean = false,
    val isGenerating: Boolean = false,
    val streamedOutput: String = "",
    val inferenceDurationMs: Long? = null,
    val jsonValid: Boolean? = null,
    val parsedIntent: AiRouteIntent? = null,
    val dnaSelection: AiDnaSelection? = null,
    val parseError: String? = null,
    val statusMessage: String = "Modello non inizializzato",
    val errorMessage: String? = null
)

class MotoAiTestViewModel(context: Context) : ViewModel() {
    private val appContext = context.applicationContext
    private val audioRecorder = MotoAudioRecorder(appContext)
    private var aiEngine: MotoAiEngine? = null
    private var initJob: Job? = null
    private var generationJob: Job? = null
    private var audioRecordingJob: Job? = null
    private var dnaPreviewJob: Job? = null

    @Volatile
    private var currentCenterLocation: Pair<Double, Double>? = null

    private val _uiState = MutableStateFlow(MotoAiTestUiState())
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
        if (previous == null && intent != null && _uiState.value.dnaSelection == null) {
            refreshDnaPreview(intent)
        }
    }

    fun refreshModelAvailability() {
        val installedBytes = MotoAiModelStorage.installedModelSizeBytes(appContext)
        val installed = installedBytes > 0L
        val sizeMb = MotoAiModelStorage.bytesToMb(installedBytes)
        _uiState.update { state ->
            if (!installed && state.initState == AiEngineInitState.READY) {
                state.copy(
                    modelInstalled = false,
                    modelSizeMb = 0L,
                    initState = AiEngineInitState.UNINITIALIZED,
                    activeBackend = null,
                    statusMessage = "Modello non installato"
                )
            } else {
                state.copy(
                    modelInstalled = installed,
                    modelSizeMb = sizeMb
                )
            }
        }
    }

    fun selectBackend(backend: AiBackend) {
        val state = _uiState.value
        if (state.initState == AiEngineInitState.INITIALIZING || state.isGenerating || state.isRecordingAudio) {
            return
        }
        _uiState.update { it.copy(selectedBackend = backend, errorMessage = null) }
    }

    fun setAllowCpuFallback(enabled: Boolean) {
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

    fun initializeModel() {
        refreshModelAvailability()
        val current = _uiState.value
        if (!current.modelInstalled) {
            _uiState.update {
                it.copy(
                    initState = AiEngineInitState.ERROR,
                    errorMessage = "Scarica prima il modello Gemma 4 E2B da Mappe offline."
                )
            }
            return
        }
        if (current.initState == AiEngineInitState.INITIALIZING) return

        cancelAudioRecording()
        dnaPreviewJob?.cancel()
        generationJob?.cancel()
        aiEngine?.cancelGeneration()
        initJob?.cancel()

        val preferred = current.selectedBackend
        val fallback = current.allowCpuFallback

        initJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    initState = AiEngineInitState.INITIALIZING,
                    isGenerating = false,
                    usedCpuFallback = false,
                    fallbackReason = null,
                    errorMessage = null,
                    statusMessage = "Inizializzazione ${preferred.label} + Audio CPU in corso..."
                )
            }
            try {
                val engine = aiEngine ?: MotoAiEngine(appContext).also { aiEngine = it }
                val result = engine.initialize(
                    preferredBackend = preferred,
                    allowCpuFallback = fallback
                )
                _uiState.update {
                    it.copy(
                        initState = AiEngineInitState.READY,
                        selectedBackend = result.activeBackend,
                        activeBackend = result.activeBackend,
                        usedCpuFallback = result.usedCpuFallback,
                        fallbackReason = result.fallbackReason,
                        initDurationMs = result.initDurationMs,
                        errorMessage = null,
                        statusMessage = if (result.usedCpuFallback) {
                            "Pronto su CPU (fallback da GPU) in ${result.initDurationMs} ms"
                        } else {
                            "Pronto su ${result.activeBackend.label} (audio CPU) in ${result.initDurationMs} ms"
                        }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        initState = AiEngineInitState.ERROR,
                        activeBackend = null,
                        errorMessage = t.message ?: t::class.java.simpleName,
                        statusMessage = "Errore inizializzazione"
                    )
                }
            }
        }
    }

    fun resetSession() {
        val engine = aiEngine ?: return
        if (_uiState.value.initState != AiEngineInitState.READY) return

        cancelAudioRecording()
        dnaPreviewJob?.cancel()
        generationJob?.cancel()
        engine.cancelGeneration()

        viewModelScope.launch {
            try {
                engine.resetConversation()
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        streamedOutput = "",
                        inferenceDurationMs = null,
                        jsonValid = null,
                        parsedIntent = null,
                        dnaSelection = null,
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
        val engine = aiEngine
        if (engine == null || state.initState != AiEngineInitState.READY || state.isGenerating || state.isRecordingAudio) {
            return
        }
        val prompt = state.promptText.trim()
        if (prompt.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Inserisci un prompt testuale prima di inviare.") }
            return
        }
        launchRouteStream(engine = engine, isAudio = false) {
            engine.generateRouteJson(prompt)
        }
    }

    fun toggleVoiceRecording() {
        val state = _uiState.value
        val engine = aiEngine
        if (state.isRecordingAudio) {
            audioRecorder.requestStop()
            _uiState.update { it.copy(statusMessage = "Finalizzazione audio e invio al modello...") }
            return
        }
        if (engine == null || state.initState != AiEngineInitState.READY || state.isGenerating) {
            return
        }
        if (!audioRecorder.hasRecordPermission()) {
            onAudioPermissionDenied()
            return
        }

        dnaPreviewJob?.cancel()
        generationJob?.cancel()
        audioRecordingJob?.cancel()
        audioRecordingJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRecordingAudio = true,
                    recordingSeconds = 0,
                    streamedOutput = "",
                    inferenceDurationMs = null,
                    jsonValid = null,
                    parsedIntent = null,
                    dnaSelection = null,
                    parseError = null,
                    errorMessage = null,
                    statusMessage = "In ascolto (max ${MotoAudioRecorder.MAX_DURATION_SECONDS} s)..."
                )
            }
            try {
                val wavBytes = audioRecorder.recordWavUntilStopped { elapsedSec ->
                    _uiState.update { it.copy(recordingSeconds = elapsedSec) }
                }
                _uiState.update {
                    it.copy(isRecordingAudio = false, recordingSeconds = 0)
                }
                val currentEngine = aiEngine
                if (isActive && currentEngine != null && _uiState.value.initState == AiEngineInitState.READY) {
                    launchRouteStream(engine = currentEngine, isAudio = true) {
                        currentEngine.generateRouteJsonFromAudio(wavBytes)
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        isRecordingAudio = false,
                        recordingSeconds = 0,
                        statusMessage = "Registrazione vocale annullata"
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isRecordingAudio = false,
                        recordingSeconds = 0,
                        errorMessage = t.message ?: t::class.java.simpleName,
                        statusMessage = "Errore acquisizione audio"
                    )
                }
            }
        }
    }

    fun cancelAudioRecording() {
        audioRecorder.requestStop()
        audioRecordingJob?.cancel()
        audioRecordingJob = null
        _uiState.update {
            if (it.isRecordingAudio) {
                it.copy(
                    isRecordingAudio = false,
                    recordingSeconds = 0,
                    statusMessage = "Registrazione vocale annullata"
                )
            } else {
                it
            }
        }
    }

    private fun refreshDnaPreview(intent: AiRouteIntent) {
        val center = currentCenterLocation ?: return
        dnaPreviewJob?.cancel()
        dnaPreviewJob = viewModelScope.launch {
            val selection = withContext(Dispatchers.IO) {
                MotoAiRouteMapper.selectDnaStops(appContext, intent, center.first, center.second)
            }
            _uiState.update { state ->
                if (state.parsedIntent == intent) {
                    state.copy(dnaSelection = selection.takeIf { it.hasAny })
                } else {
                    state
                }
            }
        }
    }

    private fun launchRouteStream(
        engine: MotoAiEngine,
        isAudio: Boolean,
        streamFactory: () -> Flow<AiStreamEvent>
    ) {
        val state = _uiState.value
        dnaPreviewJob?.cancel()
        generationJob?.cancel()
        val buffer = StringBuilder()

        generationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isGenerating = true,
                    lastInputWasAudio = isAudio,
                    streamedOutput = "",
                    inferenceDurationMs = 0L,
                    jsonValid = null,
                    parsedIntent = null,
                    dnaSelection = null,
                    parseError = null,
                    errorMessage = null,
                    statusMessage = if (isAudio) {
                        "Analisi vocale in corso (${state.activeBackend?.label ?: state.selectedBackend.label})..."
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
                            val parsed = MotoAiRouteParser.parse(finalOutput)
                            val intent = parsed.getOrNull()
                            _uiState.update {
                                it.copy(
                                    isGenerating = false,
                                    streamedOutput = finalOutput,
                                    inferenceDurationMs = event.elapsedMs,
                                    jsonValid = intent != null,
                                    parsedIntent = intent,
                                    dnaSelection = null,
                                    parseError = parsed.exceptionOrNull()?.message,
                                    statusMessage = "Completato in ${event.elapsedMs} ms"
                                )
                            }
                            if (intent != null) {
                                refreshDnaPreview(intent)
                            }
                        }
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        statusMessage = "Generazione annullata"
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        errorMessage = t.message ?: t::class.java.simpleName,
                        statusMessage = "Errore durante l'inferenza"
                    )
                }
            }
        }
    }

    fun cancelInference() {
        generationJob?.cancel()
        aiEngine?.cancelGeneration()
        _uiState.update {
            it.copy(
                isGenerating = false,
                statusMessage = "Generazione annullata"
            )
        }
    }

    fun releaseForModelDeletion() {
        cancelAudioRecording()
        dnaPreviewJob?.cancel()
        initJob?.cancel()
        generationJob?.cancel()
        aiEngine?.release()
        aiEngine = null
        _uiState.update {
            it.copy(
                modelInstalled = false,
                modelSizeMb = 0L,
                initState = AiEngineInitState.UNINITIALIZED,
                activeBackend = null,
                usedCpuFallback = false,
                fallbackReason = null,
                initDurationMs = null,
                isGenerating = false,
                parsedIntent = null,
                dnaSelection = null,
                parseError = null,
                jsonValid = null,
                statusMessage = "Modello eliminato"
            )
        }
    }

    override fun onCleared() {
        cancelAudioRecording()
        dnaPreviewJob?.cancel()
        initJob?.cancel()
        generationJob?.cancel()
        aiEngine?.release()
        aiEngine = null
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
