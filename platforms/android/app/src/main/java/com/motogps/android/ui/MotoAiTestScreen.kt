package com.motogps.android.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.motogps.android.ai.AiBackend
import com.motogps.android.ai.AiDnaSelection
import com.motogps.android.ai.AiRouteIntent
import com.motogps.android.ai.MotoAudioRecorder
import com.motogps.android.viewmodel.AiEngineInitState
import com.motogps.android.viewmodel.MotoAiTestUiState

private val PRESET_PROMPTS = listOf(
    "Giro curvo 2h" to "Voglio fare un giro ad anello con tante curve di massimo 2 ore senza autostrada",
    "Bel tempo" to "Giro ad anello di 2 ore con belle curve dove non piove e senza vento forte",
    "Passo dello Stelvio" to "Portami al Passo dello Stelvio evitando autostrade, strade molto guidate"
)

/**
 * Custom microphone icon rendered on Compose Canvas to stay strictly within `material-icons-core`.
 */
@Composable
private fun MicrophoneGlyph(
    tint: Color,
    modifier: Modifier = Modifier.size(22.dp)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeWidth = w * 0.11f
        val capsuleW = w * 0.34f
        val capsuleH = h * 0.46f
        val capsuleLeft = (w - capsuleW) / 2f
        val capsuleTop = h * 0.08f
        drawRoundRect(
            color = tint,
            topLeft = Offset(capsuleLeft, capsuleTop),
            size = Size(capsuleW, capsuleH),
            cornerRadius = CornerRadius(capsuleW / 2f, capsuleW / 2f)
        )
        val arcLeft = w * 0.22f
        val arcTop = h * 0.26f
        val arcW = w * 0.56f
        val arcH = h * 0.44f
        drawArc(
            color = tint,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(arcLeft, arcTop),
            size = Size(arcW, arcH),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        )
        drawLine(
            color = tint,
            start = Offset(w / 2f, arcTop + arcH),
            end = Offset(w / 2f, h * 0.88f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.32f, h * 0.88f),
            end = Offset(w * 0.68f, h * 0.88f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun IntentSummaryRow(
    label: String,
    value: String,
    valueColor: Color = MotoChatColors.Text
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MotoChatColors.TextMuted
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.titleSmall,
            color = valueColor,
            textAlign = TextAlign.End
        )
    }
}

/**
 * Full-screen Dark Touring console for local Gemma 4 E2B inference (text + native voice),
 * Level 2 Mini-RAG Copilot DNA selection, on-demand Open-Meteo check, and direct Valhalla launch.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MotoAiTestScreen(
    state: MotoAiTestUiState,
    isNavigating: Boolean = false,
    onSelectBackend: (AiBackend) -> Unit,
    onAllowCpuFallbackChange: (Boolean) -> Unit,
    onInitialize: () -> Unit,
    onResetSession: () -> Unit,
    onPromptChange: (String) -> Unit,
    onSendPrompt: () -> Unit,
    onCancelInference: () -> Unit,
    onToggleVoiceRecording: () -> Unit = {},
    onCancelVoiceRecording: () -> Unit = {},
    onAudioPermissionDenied: () -> Unit = {},
    onCheckWeather: () -> Unit = {},
    onApplyRouteIntent: (AiRouteIntent, AiDnaSelection?) -> Unit = { _, _ -> },
    onOpenOfflineMaps: () -> Unit,
    onRefreshModel: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val isBusy = state.initState == AiEngineInitState.INITIALIZING ||
        state.isGenerating || state.isRecordingAudio
    val isReady = state.initState == AiEngineInitState.READY

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onToggleVoiceRecording()
        } else {
            onAudioPermissionDenied()
        }
    }

    LaunchedEffect(Unit) {
        onRefreshModel()
    }

    Dialog(
        onDismissRequest = {
            onCancelVoiceRecording()
            onDismiss()
        },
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
                        IconButton(onClick = {
                            onCancelVoiceRecording()
                            onDismiss()
                        }) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Chiudi assistente AI"
                            )
                        }
                    },
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("AI Routing Locale", style = MaterialTheme.typography.titleLarge)
                            val (pillLabel, pillColor) = when {
                                state.isRecordingAudio -> "VOCE" to MotoChatColors.Error
                                state.initState == AiEngineInitState.READY ->
                                    (state.activeBackend?.label ?: "READY") to MotoChatColors.Green
                                state.initState == AiEngineInitState.INITIALIZING -> "INIT" to MotoChatColors.Warning
                                state.initState == AiEngineInitState.ERROR -> "ERRORE" to MotoChatColors.Error
                                else -> "OFF" to MotoChatColors.TextMuted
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
                                onClick = {
                                    onCancelVoiceRecording()
                                    onOpenOfflineMaps()
                                },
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

                // 3. Native voice + text prompt card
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
                            "COMANDO VOCALE E PROMPT",
                            style = MaterialTheme.typography.labelSmall,
                            color = MotoChatColors.TextMuted
                        )

                        // Large glove-friendly Microphone CTA for direct Gemma 4 E2B audio inference.
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val micEnabled = isReady && !state.isGenerating &&
                                state.initState != AiEngineInitState.INITIALIZING
                            val micBorderColor = when {
                                state.isRecordingAudio -> MotoChatColors.Error
                                micEnabled -> MotoChatColors.Green
                                else -> MotoChatColors.Outline
                            }
                            val micContainer = when {
                                state.isRecordingAudio -> MotoChatColors.Error.copy(alpha = 0.16f)
                                micEnabled -> MotoChatColors.GreenSoft
                                else -> MotoChatColors.Surface
                            }
                            val micContentColor = when {
                                state.isRecordingAudio -> MotoChatColors.Error
                                micEnabled -> MotoChatColors.Green
                                else -> MotoChatColors.TextMuted
                            }
                            OutlinedButton(
                                onClick = {
                                    focusManager.clearFocus()
                                    if (state.isRecordingAudio) {
                                        onToggleVoiceRecording()
                                    } else {
                                        val granted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (granted) {
                                            onToggleVoiceRecording()
                                        } else {
                                            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    }
                                },
                                enabled = micEnabled || state.isRecordingAudio,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 64.dp),
                                shape = RoundedCornerShape(20.dp),
                                border = BorderStroke(if (state.isRecordingAudio) 2.dp else 1.dp, micBorderColor),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = micContainer,
                                    contentColor = micContentColor,
                                    disabledContainerColor = MotoChatColors.Surface,
                                    disabledContentColor = MotoChatColors.TextMuted
                                )
                            ) {
                                MicrophoneGlyph(tint = micContentColor)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = if (state.isRecordingAudio) {
                                        "In ascolto... Tocca per inviare (${state.recordingSeconds}s / ${MotoAudioRecorder.MAX_DURATION_SECONDS}s)"
                                    } else {
                                        "Tocca per parlare (max ${MotoAudioRecorder.MAX_DURATION_SECONDS}s)"
                                    },
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            if (state.isRecordingAudio) {
                                OutlinedButton(
                                    onClick = onCancelVoiceRecording,
                                    modifier = Modifier.heightIn(min = 64.dp),
                                    shape = RoundedCornerShape(20.dp),
                                    border = BorderStroke(1.dp, MotoChatColors.Outline),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MotoChatColors.TextMuted
                                    )
                                ) {
                                    Text("Annulla", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }

                        if (state.isRecordingAudio) {
                            LinearProgressIndicator(
                                progress = {
                                    (state.recordingSeconds.toFloat() / MotoAudioRecorder.MAX_DURATION_SECONDS)
                                        .coerceIn(0f, 1f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                                color = MotoChatColors.Error,
                                trackColor = MotoChatColors.Surface
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PRESET_PROMPTS.forEach { (title, text) ->
                                FilterChip(
                                    selected = state.promptText == text,
                                    enabled = !state.isGenerating && !state.isRecordingAudio,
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
                            enabled = !state.isGenerating && !state.isRecordingAudio,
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
                                    if (isReady && !state.isGenerating && !state.isRecordingAudio &&
                                        state.promptText.isNotBlank()
                                    ) {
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
                                enabled = isReady && !state.isGenerating && !state.isRecordingAudio &&
                                    state.promptText.isNotBlank(),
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

                // 4. Readable Dark Touring summary card + direct Map launch CTA
                val parsedIntent = state.parsedIntent
                if (parsedIntent != null && !state.isGenerating) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.5.dp, MotoChatColors.Green),
                        colors = CardDefaults.cardColors(containerColor = MotoChatColors.SurfaceRaised)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "RIEPILOGO PERCORSO VALHALLA",
                                style = MaterialTheme.typography.labelSmall,
                                color = MotoChatColors.Green
                            )
                            IntentSummaryRow(
                                label = "Destinazione",
                                value = parsedIntent.destination
                                    ?: if (parsedIntent.isRoundTrip) "Partenza GPS (anello)" else "Non specificata"
                            )
                            if (parsedIntent.waypoints.isNotEmpty()) {
                                IntentSummaryRow(
                                    label = "Passando da",
                                    value = parsedIntent.waypoints.joinToString(" → "),
                                    valueColor = MotoChatColors.Text
                                )
                            }
                            IntentSummaryRow(
                                label = "Tipo giro",
                                value = if (parsedIntent.isRoundTrip) "Giro ad anello" else "Destinazione diretta"
                            )
                            IntentSummaryRow(
                                label = "Livello Curve",
                                value = if (parsedIntent.preferHairpins) {
                                    "${parsedIntent.curvyLevel.labelIt} · Tornanti"
                                } else {
                                    parsedIntent.curvyLevel.labelIt
                                },
                                valueColor = MotoChatColors.Green
                            )
                            IntentSummaryRow(
                                label = "Autostrade",
                                value = if (parsedIntent.avoidHighways) "No (evitate)" else "Sì (consentite)",
                                valueColor = if (parsedIntent.avoidHighways) MotoChatColors.Warning else MotoChatColors.Text
                            )
                            IntentSummaryRow(
                                label = "Durata max",
                                value = parsedIntent.maxDurationMin?.let { "$it min" } ?: "Non specificata"
                            )
                            if (parsedIntent.avoidBadWeather) {
                                IntentSummaryRow(
                                    label = "Filtro maltempo",
                                    value = "Attivo (Open-Meteo)",
                                    valueColor = MotoChatColors.Green
                                )
                            }

                            if (state.isCopilotSelecting) {
                                Text(
                                    "Copilota Gemma: selezione tappe DNA in corso...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MotoChatColors.Green
                                )
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp),
                                    color = MotoChatColors.Green,
                                    trackColor = MotoChatColors.Surface
                                )
                            }

                            val dnaSelection = state.dnaSelection
                            if (dnaSelection?.weatherOfflineNotice != null) {
                                Surface(
                                    color = MotoChatColors.Surface,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, MotoChatColors.Warning.copy(alpha = 0.5f))
                                ) {
                                    Text(
                                        dnaSelection.weatherOfflineNotice,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MotoChatColors.Warning
                                    )
                                }
                            }
                            val residualText = dnaSelection?.weatherResidualWarning?.takeIf { it.isNotBlank() }
                            if (residualText != null) {
                                val isCritical = residualText.startsWith("Rischio", ignoreCase = true)
                                val alertColor = if (isCritical) MotoChatColors.Error else MotoChatColors.Warning
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = alertColor.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, alertColor.copy(alpha = 0.6f))
                                ) {
                                    Text(
                                        residualText,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = alertColor
                                    )
                                }
                            }

                            if (dnaSelection != null && dnaSelection.customStops.isNotEmpty()) {
                                dnaSelection.customStops.forEachIndexed { idx, stop ->
                                    val roleLabel = when (stop.displayArea) {
                                        "DNA stradale" -> "Tratto DNA ${idx + 1}"
                                        "DNA turistico" -> "Sosta DNA ${idx + 1}"
                                        else -> "Tappa DNA ${idx + 1}"
                                    }
                                    val detail = stop.address.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                                    IntentSummaryRow(
                                        label = roleLabel,
                                        value = "${stop.name}$detail",
                                        valueColor = if (stop.displayArea == "DNA stradale") {
                                            MotoChatColors.Green
                                        } else {
                                            MotoChatColors.OnGreenSoft
                                        }
                                    )
                                }
                            } else {
                                dnaSelection?.curvySegment?.let { seg ->
                                    IntentSummaryRow(
                                        label = "Tratto DNA",
                                        value = if (parsedIntent.preferHairpins && seg.hairpins > 0) {
                                            "${seg.name} (${seg.hairpins} tornanti)"
                                        } else {
                                            "${seg.name} (${seg.bends} curve)"
                                        },
                                        valueColor = MotoChatColors.Green
                                    )
                                }
                                dnaSelection?.touristPoi?.let { poi ->
                                    IntentSummaryRow(
                                        label = "Sosta DNA",
                                        value = "${poi.name} (${poi.category})",
                                        valueColor = MotoChatColors.OnGreenSoft
                                    )
                                }
                            }

                            val copilotNote = dnaSelection?.copilotNote?.takeIf { it.isNotBlank() }
                            if (copilotNote != null) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = MotoChatColors.GreenSoft,
                                    border = BorderStroke(1.dp, MotoChatColors.Green.copy(alpha = 0.45f))
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            "COPILOTA GEMMA",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MotoChatColors.Green
                                        )
                                        Text(
                                            copilotNote,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MotoChatColors.Text
                                        )
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = onCheckWeather,
                                enabled = !state.isCheckingWeather && !isBusy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                shape = RoundedCornerShape(24.dp),
                                border = BorderStroke(1.dp, MotoChatColors.Outline),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = MotoChatColors.Surface,
                                    contentColor = MotoChatColors.Green
                                )
                            ) {
                                if (state.isCheckingWeather) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MotoChatColors.Green
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(
                                    if (state.isCheckingWeather) "Controllo meteo..." else "Controlla meteo",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }

                            val weatherError = state.weatherError
                            val weatherBriefing = state.weatherBriefing
                            if (!weatherError.isNullOrBlank()) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = MotoChatColors.Surface,
                                    border = BorderStroke(1.dp, MotoChatColors.Warning.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        weatherError,
                                        modifier = Modifier.padding(10.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MotoChatColors.Warning
                                    )
                                }
                            } else if (!weatherBriefing.isNullOrBlank()) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = MotoChatColors.Surface,
                                    border = BorderStroke(1.dp, MotoChatColors.Outline)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            "BRIEFING METEO ON-DEMAND",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MotoChatColors.Green
                                        )
                                        Text(
                                            weatherBriefing,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MotoChatColors.Text
                                        )
                                        state.weatherCompactSummary?.takeIf { it != weatherBriefing }?.let { raw ->
                                            Text(
                                                raw,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MotoChatColors.TextMuted
                                            )
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 2.dp),
                                color = MotoChatColors.Outline
                            )

                            if (isNavigating) {
                                Text(
                                    "Termina prima la navigazione attiva per avviare un nuovo percorso.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MotoChatColors.Warning
                                )
                            }

                            Button(
                                onClick = {
                                    onCancelVoiceRecording()
                                    onApplyRouteIntent(parsedIntent, dnaSelection)
                                },
                                enabled = !isNavigating,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp),
                                shape = RoundedCornerShape(28.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MotoChatColors.Green,
                                    contentColor = MotoChatColors.OnGreen
                                )
                            ) {
                                Icon(Icons.Default.Place, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Calcola percorso sulla mappa",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }

                // 5. Streaming JSON output & latency card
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
                                if (state.lastInputWasAudio) "OUTPUT JSON · VOCE" else "OUTPUT JSON STREAMING",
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

                        val visibleError = state.errorMessage ?: state.parseError
                        if (!visibleError.isNullOrBlank()) {
                            Text(
                                visibleError,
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
                                    .heightIn(min = 120.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
