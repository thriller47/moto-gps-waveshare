package com.motogps.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.motogps.android.ai.AiBackend
import com.motogps.android.viewmodel.AiEngineInitState
import com.motogps.android.viewmodel.MotoAiTestUiState

private val PRESET_PROMPTS = listOf(
    "Giro curvo 2h" to "Voglio fare un giro ad anello con tante curve di massimo 2 ore senza autostrada",
    "Passo dello Stelvio" to "Portami al Passo dello Stelvio evitando autostrade, strade molto guidate",
    "Rapido Torino" to "Devo andare a Torino il più velocemente possibile anche con autostrada"
)

/**
 * Full-screen Dark Touring test console for local Gemma 4 E2B inference via LiteRT-LM.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MotoAiTestScreen(
    state: MotoAiTestUiState,
    onSelectBackend: (AiBackend) -> Unit,
    onAllowCpuFallbackChange: (Boolean) -> Unit,
    onInitialize: () -> Unit,
    onResetSession: () -> Unit,
    onPromptChange: (String) -> Unit,
    onSendPrompt: () -> Unit,
    onCancelInference: () -> Unit,
    onOpenOfflineMaps: () -> Unit,
    onRefreshModel: () -> Unit,
    onDismiss: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    val isBusy = state.initState == AiEngineInitState.INITIALIZING || state.isGenerating
    val isReady = state.initState == AiEngineInitState.READY

    LaunchedEffect(Unit) {
        onRefreshModel()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MotoChatColors.Background,
            contentColor = MotoChatColors.Text,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MotoChatColors.Background,
                        titleContentColor = MotoChatColors.Text,
                        navigationIconContentColor = MotoChatColors.Text
                    ),
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Chiudi test AI"
                            )
                        }
                    },
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("AI Locale · Test", style = MaterialTheme.typography.titleLarge)
                            val (pillLabel, pillColor) = when (state.initState) {
                                AiEngineInitState.READY ->
                                    (state.activeBackend?.label ?: "READY") to MotoChatColors.Green
                                AiEngineInitState.INITIALIZING -> "INIT" to MotoChatColors.Warning
                                AiEngineInitState.ERROR -> "ERRORE" to MotoChatColors.Error
                                AiEngineInitState.UNINITIALIZED -> "OFF" to MotoChatColors.TextMuted
                            }
                            Surface(
                                color = MotoChatColors.SurfaceRaised,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, pillColor.copy(alpha = 0.45f))
                            ) {
                                Text(
                                    pillLabel,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = pillColor
                                )
                            }
                        }
                    }
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Model availability card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MotoChatColors.Outline),
                    colors = CardDefaults.cardColors(containerColor = MotoChatColors.SurfaceRaised)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "GEMMA 4 E2B (LITERT-LM)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MotoChatColors.Green
                            )
                            Text(
                                if (state.modelInstalled) "${state.modelSizeMb} MB" else "ASSENTE",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.modelInstalled) MotoChatColors.Green
                                else MotoChatColors.Warning
                            )
                        }
                        if (!state.modelInstalled) {
                            Text(
                                "Modello non installato. Scaricalo prima dalla sezione Mappe offline.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MotoChatColors.TextMuted
                            )
                            OutlinedButton(
                                onClick = onOpenOfflineMaps,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                shape = RoundedCornerShape(28.dp),
                                border = BorderStroke(1.dp, MotoChatColors.Green),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MotoChatColors.Green
                                )
                            ) {
                                Text("Apri Mappe offline", style = MaterialTheme.typography.labelMedium)
                            }
                        } else {
                            Text(
                                state.statusMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MotoChatColors.Text
                            )
                        }
                    }
                }

                // 2. Backend selector & engine lifecycle controls
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MotoChatColors.Outline),
                    colors = CardDefaults.cardColors(containerColor = MotoChatColors.SurfaceRaised)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "BACKEND E SESSIONE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MotoChatColors.TextMuted
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AiBackend.entries.forEach { backend ->
                                val selected = state.selectedBackend == backend
                                FilterChip(
                                    selected = selected,
                                    enabled = !isBusy,
                                    onClick = { onSelectBackend(backend) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    leadingIcon = if (selected) {
                                        {
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null,
                                    label = {
                                        Text(
                                            backend.label,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = MotoChatColors.Surface,
                                        labelColor = MotoChatColors.TextMuted,
                                        selectedContainerColor = MotoChatColors.GreenSoft,
                                        selectedLabelColor = MotoChatColors.Green,
                                        selectedLeadingIconColor = MotoChatColors.Green
                                    )
                                )
                            }
                        }

                        if (state.selectedBackend == AiBackend.GPU) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = state.allowCpuFallback,
                                    enabled = !isBusy,
                                    onCheckedChange = onAllowCpuFallbackChange
                                )
                                Text(
                                    "Fallback automatico su CPU se GPU non supportata",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MotoChatColors.TextMuted
                                )
                            }
                        }

                        if (state.usedCpuFallback) {
                            Text(
                                "Fallback su CPU attivato" +
                                    (state.fallbackReason?.let { ": $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = MotoChatColors.Warning
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onInitialize,
                                enabled = state.modelInstalled && !isBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 50.dp),
                                shape = RoundedCornerShape(28.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MotoChatColors.Green,
                                    contentColor = MotoChatColors.OnGreen
                                )
                            ) {
                                if (state.initState == AiEngineInitState.INITIALIZING) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MotoChatColors.OnGreen
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(
                                    if (isReady) "Reinizializza" else "Inizializza",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1
                                )
                            }

                            OutlinedButton(
                                onClick = onResetSession,
                                enabled = isReady && !isBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 50.dp),
                                shape = RoundedCornerShape(28.dp),
                                border = BorderStroke(1.dp, MotoChatColors.Outline),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = MotoChatColors.Surface,
                                    contentColor = MotoChatColors.Text
                                )
                            ) {
                                Text(
                                    "Reset sessione",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // 3. Prompt input card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MotoChatColors.Outline),
                    colors = CardDefaults.cardColors(containerColor = MotoChatColors.SurfaceRaised)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "PROMPT PERCORSO MOTO",
                            style = MaterialTheme.typography.labelSmall,
                            color = MotoChatColors.TextMuted
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PRESET_PROMPTS.forEach { (title, text) ->
                                FilterChip(
                                    selected = state.promptText == text,
                                    enabled = !state.isGenerating,
                                    onClick = { onPromptChange(text) },
                                    label = { Text(title, maxLines = 1) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = MotoChatColors.Surface,
                                        labelColor = MotoChatColors.TextMuted,
                                        selectedContainerColor = MotoChatColors.GreenSoft,
                                        selectedLabelColor = MotoChatColors.Green
                                    )
                                )
                            }
                        }

                        OutlinedTextField(
                            value = state.promptText,
                            onValueChange = onPromptChange,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !state.isGenerating,
                            minLines = 2,
                            maxLines = 4,
                            shape = RoundedCornerShape(14.dp),
                            placeholder = {
                                Text(
                                    "Es. Giro ad anello di 2 ore con curve evitando autostrade",
                                    color = MotoChatColors.TextMuted
                                )
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MotoChatColors.Surface,
                                unfocusedContainerColor = MotoChatColors.Surface,
                                focusedBorderColor = MotoChatColors.Green,
                                unfocusedBorderColor = MotoChatColors.Outline,
                                focusedTextColor = MotoChatColors.Text,
                                unfocusedTextColor = MotoChatColors.Text
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    focusManager.clearFocus()
                                    if (isReady && !state.isGenerating && state.promptText.isNotBlank()) {
                                        onSendPrompt()
                                    }
                                }
                            )
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    onSendPrompt()
                                },
                                enabled = isReady && !state.isGenerating && state.promptText.isNotBlank(),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 52.dp),
                                shape = RoundedCornerShape(28.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MotoChatColors.Green,
                                    contentColor = MotoChatColors.OnGreen
                                )
                            ) {
                                Text("Invia prompt", style = MaterialTheme.typography.labelLarge)
                            }
                            if (state.isGenerating) {
                                OutlinedButton(
                                    onClick = onCancelInference,
                                    modifier = Modifier.heightIn(min = 52.dp),
                                    shape = RoundedCornerShape(28.dp),
                                    border = BorderStroke(1.dp, MotoChatColors.Error),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MotoChatColors.Error
                                    )
                                ) {
                                    Text("Ferma", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }

                // 4. Streaming JSON output & latency card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MotoChatColors.SurfaceLowest,
                    border = BorderStroke(1.dp, MotoChatColors.Outline)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "OUTPUT JSON STREAMING",
                                style = MaterialTheme.typography.labelSmall,
                                color = MotoChatColors.Green
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                state.jsonValid?.let { valid ->
                                    Text(
                                        if (valid) "JSON OK" else "JSON PARSE ERR",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (valid) MotoChatColors.Green else MotoChatColors.Warning
                                    )
                                }
                                state.inferenceDurationMs?.let { ms ->
                                    Text(
                                        "$ms ms",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MotoChatColors.Text
                                    )
                                }
                            }
                        }

                        if (state.isGenerating) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp),
                                color = MotoChatColors.Green,
                                trackColor = MotoChatColors.SurfaceRaised
                            )
                        }

                        if (!state.errorMessage.isNullOrBlank()) {
                            Text(
                                state.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MotoChatColors.Error
                            )
                        }

                        SelectionContainer {
                            Text(
                                text = state.streamedOutput.ifEmpty {
                                    "Il JSON Valhalla generato dal modello apparirà qui in streaming."
                                },
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = FontFamily.Monospace
                                ),
                                color = if (state.streamedOutput.isNotEmpty()) MotoChatColors.Text
                                else MotoChatColors.TextMuted,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 140.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
