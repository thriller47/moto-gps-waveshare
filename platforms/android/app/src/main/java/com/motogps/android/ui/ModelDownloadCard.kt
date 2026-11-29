package com.motogps.android.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.motogps.android.ai.ModelDownloadWorker
import com.motogps.android.ai.MotoAiModelStorage
import java.util.Locale

private const val AI_PREFS_NAME = "moto_ai_prefs"
private const val PREF_WIFI_ONLY = "wifi_only"

/**
 * Dark Touring management card for downloading, resuming, cancelling, or
 * deleting the local Gemma 4 E2B LiteRT-LM model.
 */
@Composable
fun ModelDownloadCard(
    onBeforeDeleteModel: () -> Unit = {},
    onModelStateChanged: () -> Unit = {}
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val prefs = remember(appContext) {
        appContext.getSharedPreferences(AI_PREFS_NAME, Context.MODE_PRIVATE)
    }
    val workManager = remember(appContext) { WorkManager.getInstance(appContext) }
    val workInfos by remember(workManager) {
        workManager.getWorkInfosForUniqueWorkFlow(ModelDownloadWorker.UNIQUE_WORK_NAME)
    }.collectAsState(initial = emptyList())

    val workInfo = workInfos.firstOrNull()
    val workState = workInfo?.state
    val isDownloadingOrQueued = workState == WorkInfo.State.RUNNING ||
        workState == WorkInfo.State.ENQUEUED ||
        workState == WorkInfo.State.BLOCKED

    var wifiOnly by remember {
        mutableStateOf(prefs.getBoolean(PREF_WIFI_ONLY, true))
    }
    var refreshTick by remember { mutableIntStateOf(0) }
    var installedBytes by remember {
        mutableLongStateOf(MotoAiModelStorage.installedModelSizeBytes(appContext))
    }
    var tempBytes by remember {
        mutableLongStateOf(MotoAiModelStorage.tempModelSizeBytes(appContext))
    }

    LaunchedEffect(workState, refreshTick) {
        installedBytes = MotoAiModelStorage.installedModelSizeBytes(appContext)
        tempBytes = MotoAiModelStorage.tempModelSizeBytes(appContext)
        onModelStateChanged()
    }

    val isInstalled = installedBytes > 0L
    val progressPct = workInfo?.progress?.getInt(ModelDownloadWorker.KEY_PROGRESS, 0) ?: 0
    val progressDownloadedMb = workInfo?.progress?.getLong(
        ModelDownloadWorker.KEY_DOWNLOADED_MB,
        MotoAiModelStorage.bytesToMb(tempBytes)
    ) ?: MotoAiModelStorage.bytesToMb(tempBytes)
    val progressTotalMb = workInfo?.progress?.getLong(ModelDownloadWorker.KEY_TOTAL_MB, 0L) ?: 0L
    val errorText = if (workInfo != null && workInfo.state == WorkInfo.State.FAILED) {
        workInfo.outputData.getString(ModelDownloadWorker.KEY_ERROR)
    } else {
        null
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MotoChatColors.Outline),
        colors = CardDefaults.cardColors(
            containerColor = MotoChatColors.SurfaceRaised,
            contentColor = MotoChatColors.Text
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "GEMMA 4 E2B · AI OFFLINE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MotoChatColors.Green
                )
                val (badgeLabel, badgeColor) = when {
                    workState == WorkInfo.State.RUNNING -> "IN DOWNLOAD" to MotoChatColors.Green
                    isDownloadingOrQueued -> "IN CODA" to MotoChatColors.Warning
                    isInstalled -> "INSTALLATO" to MotoChatColors.Green
                    else -> "NON INSTALLATO" to MotoChatColors.Warning
                }
                Text(
                    badgeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor
                )
            }

            Text(
                "Motore locale LiteRT-LM per interpretare richieste percorso in linguaggio naturale.",
                style = MaterialTheme.typography.bodySmall,
                color = MotoChatColors.TextMuted
            )

            when {
                isInstalled -> {
                    val installedMb = installedBytes / (1024.0 * 1024.0)
                    Text(
                        String.format(Locale.ITALY, "Modello installato · %.1f MB", installedMb),
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                isDownloadingOrQueued -> {
                    val statusLine = when {
                        workState == WorkInfo.State.ENQUEUED && wifiOnly ->
                            "In attesa di rete Wi-Fi ($progressDownloadedMb MB salvati)..."
                        workState == WorkInfo.State.ENQUEUED || workState == WorkInfo.State.BLOCKED ->
                            "Download in attesa ($progressDownloadedMb MB salvati)..."
                        progressTotalMb > 0L ->
                            "$progressDownloadedMb MB / $progressTotalMb MB ($progressPct%)"
                        progressDownloadedMb > 0L ->
                            "$progressDownloadedMb MB scaricati..."
                        else -> "Avvio download in corso..."
                    }
                    Text(statusLine, style = MaterialTheme.typography.bodyMedium)
                    if (workState == WorkInfo.State.RUNNING && progressTotalMb > 0L) {
                        LinearProgressIndicator(
                            progress = { (progressPct / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp),
                            color = MotoChatColors.Green,
                            trackColor = MotoChatColors.SurfaceHigh
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp),
                            color = MotoChatColors.Green,
                            trackColor = MotoChatColors.SurfaceHigh
                        )
                    }
                }
                tempBytes > 0L -> {
                    val partialMb = tempBytes / (1024.0 * 1024.0)
                    Text(
                        String.format(
                            Locale.ITALY,
                            "Download parziale · %.1f MB salvati (riprendibile)",
                            partialMb
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MotoChatColors.Text
                    )
                }
                else -> {
                    Text(
                        "Non installato · richiesti almeno 3 GB liberi",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MotoChatColors.TextMuted
                    )
                }
            }

            if (!errorText.isNullOrBlank()) {
                Text(
                    errorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MotoChatColors.Error
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isDownloadingOrQueued) {
                        val updated = !wifiOnly
                        wifiOnly = updated
                        prefs.edit().putBoolean(PREF_WIFI_ONLY, updated).apply()
                    },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Solo Wi-Fi", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (wifiOnly) "Usa solo reti non a consumo (UNMETERED)"
                        else "Consenti anche rete dati mobile",
                        style = MaterialTheme.typography.bodySmall,
                        color = MotoChatColors.TextMuted
                    )
                }
                Switch(
                    checked = wifiOnly,
                    enabled = !isDownloadingOrQueued,
                    onCheckedChange = { updated ->
                        wifiOnly = updated
                        prefs.edit().putBoolean(PREF_WIFI_ONLY, updated).apply()
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MotoChatColors.OnGreen,
                        checkedTrackColor = MotoChatColors.Green,
                        uncheckedThumbColor = MotoChatColors.TextMuted,
                        uncheckedTrackColor = MotoChatColors.SurfaceHigh,
                        uncheckedBorderColor = MotoChatColors.Outline
                    )
                )
            }

            if (isDownloadingOrQueued) {
                OutlinedButton(
                    onClick = {
                        workManager.cancelUniqueWork(ModelDownloadWorker.UNIQUE_WORK_NAME)
                        refreshTick++
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(28.dp),
                    border = BorderStroke(1.dp, MotoChatColors.Warning),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MotoChatColors.Warning
                    )
                ) {
                    Text("Annulla (mantiene progresso)", style = MaterialTheme.typography.labelMedium)
                }
            } else if (isInstalled) {
                OutlinedButton(
                    onClick = {
                        onBeforeDeleteModel()
                        MotoAiModelStorage.deleteModelFiles(appContext)
                        refreshTick++
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(28.dp),
                    border = BorderStroke(1.dp, MotoChatColors.Error.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MotoChatColors.Error
                    )
                ) {
                    Text("Elimina modello", style = MaterialTheme.typography.labelMedium)
                }
            } else {
                Button(
                    onClick = {
                        val networkType = if (wifiOnly) {
                            NetworkType.UNMETERED
                        } else {
                            NetworkType.CONNECTED
                        }
                        val constraints = Constraints.Builder()
                            .setRequiredNetworkType(networkType)
                            .build()
                        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                            .setConstraints(constraints)
                            .build()
                        workManager.enqueueUniqueWork(
                            ModelDownloadWorker.UNIQUE_WORK_NAME,
                            ExistingWorkPolicy.KEEP,
                            request
                        )
                        refreshTick++
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                    shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MotoChatColors.Green,
                        contentColor = MotoChatColors.OnGreen
                    )
                ) {
                    Text("Scarica", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
