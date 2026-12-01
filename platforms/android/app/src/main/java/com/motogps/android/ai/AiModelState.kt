package com.motogps.android.ai

/** UI state for the bundled, CPU-only NLU engine. */
enum class AiBackend(val label: String) {
    CPU("CPU")
}

sealed interface AiModelState {
    data object NotDownloaded : AiModelState
    data object Idle : AiModelState
    data object Initializing : AiModelState
    data object Ready : AiModelState
    data class Error(val message: String) : AiModelState
}
