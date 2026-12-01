package com.motogps.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.motogps.android.ai.MotoNluEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Model is packaged inside the APK, never downloaded from the maps screen. */
@Composable
internal fun MotoNluBundleCard() {
    val context = LocalContext.current.applicationContext
    var bytes by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(context) {
        bytes = withContext(Dispatchers.IO) {
            if (MotoNluEngine.available(context)) MotoNluEngine.bytes(context) else 0L
        }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("BERTINO V7.2 · AI OFFLINE", style = MaterialTheme.typography.labelSmall)
            Text(when {
                bytes < 0L -> "Verifica bundle..."
                bytes > 0L -> "Incluso nell'APK · " + String.format(java.util.Locale.ITALY, "%.1f MiB", bytes / 1048576.0)
                else -> "Bundle assente dall'APK"
            }, style = MaterialTheme.typography.titleSmall)
            Text(
                if (bytes == 0L) "Installa un APK compilato con gli asset motonlu."
                else "Comandi vocali e testuali tramite ONNX Runtime CPU. Verifica di integrità e parità al primo comando.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
