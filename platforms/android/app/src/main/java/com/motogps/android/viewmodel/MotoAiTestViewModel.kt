package com.motogps.android.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.motogps.android.ai.AiBackend
import com.motogps.android.ai.AiStreamEvent
import com.motogps.android.ai.MotoAiEngine
import com.motogps.android.ai.MotoAiModelStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    val isGenerating: Boolean = false,
    val streamedOutput: String = "",
    val inferenceDurationMs: Long? = null,
    val jsonValid: Boolean? = null,
    val statusMessage: String = "Modello non inizializzato",
    val errorMessage: String? = null
)

class MotoAiTestViewModel(context: Context) : ViewModel() {
    private val appContext = context.applicationContext
    private var aiEngine: MotoAiEngine? = null
    private var initJob: Job? = null
    private var generationJob: Job? = null

    private val _uiState = MutableStateFlow(MotoAiTestUiState())
    val uiState: StateFlow<MotoAiTestUiState> = _uiState.asStateFlow()

    init {
        refreshModelAvailability()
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
        if (_uiState.value.initState == AiEngineInitState.INITIALIZING || _uiState.value.isGenerating) {
            return
        }
        _uiState.update { it.copy(selectedBackend = backend, errorMessage = null) }
    }

    fun setAllowCpuFallback(enabled: Boolean) {
        if (_uiState.value.initState == AiEngineInitState.INITIALIZING || _uiState.value.isGenerating) {
            return
        }
        _uiState.update { it.copy(allowCpuFallback = enabled) }
    }

    fun updatePrompt(prompt: String) {
        _uiState.update { it.copy(promptText = prompt) }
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
                    statusMessage = "Inizializzazione ${preferred.label} in corso..."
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
                            "Pronto su ${result.activeBackend.label} in ${result.initDurationMs} ms"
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
        if (engine == null || state.initState != AiEngineInitState.READY || state.isGenerating) {
            return
        }
        val prompt = state.promptText.trim()
        if (prompt.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Inserisci un prompt testuale prima di inviare.") }
            return
        }

        generationJob?.cancel()
        val buffer = StringBuilder()

        generationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isGenerating = true,
                    streamedOutput = "",
                    inferenceDurationMs = 0L,
                    jsonValid = null,
                    errorMessage = null,
                    statusMessage = "Generazione in streaming (${state.activeBackend?.label ?: state.selectedBackend.label})..."
                )
            }
            try {
                engine.generateRouteJson(prompt).collect { event ->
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
                            val valid = MotoAiModelStorage.isValidRouteJson(finalOutput)
                            _uiState.update {
                                it.copy(
                                    isGenerating = false,
                                    streamedOutput = finalOutput,
                                    inferenceDurationMs = event.elapsedMs,
                                    jsonValid = valid,
                                    statusMessage = "Completato in ${event.elapsedMs} ms"
                                )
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
                statusMessage = "Modello eliminato"
            )
        }
    }

    override fun onCleared() {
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
