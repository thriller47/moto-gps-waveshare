package com.motogps.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Stitch Dark Touring attribution sheet. License texts and outgoing links remain
 * explicit and usable even when the screen is small or in landscape orientation.
 */
@Composable
fun MotoChatInfoDialog(onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    var showBertinoLicense by remember { mutableStateOf(false) }
    val bertinoLicense = remember(context) {
        runCatching {
            context.assets.open("motonlu/LICENSE.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()
    }
    SafeCenteredDialog(onDismiss) {
        val cardWidth = minOf(maxWidth * 0.92f, 760.dp)
        val cardHeight = maxHeight * 0.88f
        Surface(
            modifier = Modifier.width(cardWidth).height(cardHeight),
            shape = RoundedCornerShape(28.dp),
            color = MotoChatColors.Surface,
            border = BorderStroke(1.dp, MotoChatColors.Outline)
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        tint = MotoChatColors.Green
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Moto Chat GPS · Info", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (com.motogps.android.BuildConfig.DEBUG &&
                                com.motogps.android.BuildConfig.VALHALLA_STREET_HINT)
                                "motomap-next · MN08a shadow · C7b.4"
                            else "motomap-next · C7b.4",
                            style = MaterialTheme.typography.bodySmall,
                            color = MotoChatColors.TextMuted
                        )
                        Text(
                            "Versione " + com.motogps.android.BuildConfig.VERSION_NAME,
                            style = MaterialTheme.typography.bodySmall,
                            color = MotoChatColors.TextMuted
                        )
                        Text(
                            "Navigazione libera con tecnologie aperte",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MotoChatColors.TextMuted
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Chiudi informazioni")
                    }
                }

                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                        .padding(top = 24.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Surface(
                        color = MotoChatColors.SurfaceRaised,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MotoChatColors.Outline)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "STACK OPEN SOURCE & PRIVACY",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "100% LIBERO",
                                style = MaterialTheme.typography.labelSmall,
                                color = MotoChatColors.Green
                            )
                        }
                    }

                    @Composable
                    fun LicenseEntry(
                        name: String,
                        tag: String,
                        description: String,
                        linkLabel: String,
                        link: String
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MotoChatColors.TextMuted
                                )
                            }
                            Text(description, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "$linkLabel ↗",
                                modifier = Modifier.clickable {
                                    runCatching { uriHandler.openUri(link) }
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MotoChatColors.Green
                            )
                        }
                    }

                    LicenseEntry(
                        name = "OpenStreetMap",
                        tag = "DATI ODbL",
                        description = "Dati cartografici © collaboratori OpenStreetMap. " +
                            "Dati disponibili secondo la licenza Open Database License (ODbL).",
                        linkLabel = "openstreetmap.org/copyright",
                        link = "https://www.openstreetmap.org/copyright"
                    )
                    HorizontalDivider(color = MotoChatColors.Outline)
                    LicenseEntry(
                        name = "Valhalla",
                        tag = "MIT LICENSE",
                        description = "Motore di calcolo dei percorsi open source. " +
                            "Grazie ai suoi sviluppatori e contributori.",
                        linkLabel = "github.com/valhalla/valhalla",
                        link = "https://github.com/valhalla/valhalla/blob/master/LICENSE"
                    )
                    HorizontalDivider(color = MotoChatColors.Outline)
                    LicenseEntry(
                        name = "Photon",
                        tag = "LICENZA",
                        description = "Motore di ricerca geografica basato su OpenStreetMap. " +
                            "Grazie agli sviluppatori e contributori.",
                        linkLabel = "github.com/komoot/photon",
                        link = "https://github.com/komoot/photon/blob/master/LICENSE"
                    )
                    HorizontalDivider(color = MotoChatColors.Outline)
                    LicenseEntry(
                        name = "BERTino · indigo.ai",
                        tag = "MIT LICENSE",
                        description = "Modello linguistico italiano DistilBERT, adattato per Moto Chat GPS " +
                            "come MotoNLU V7.2 (ONNX INT8). Interpretazione dei comandi in locale. " +
                            "Attribuzione agli autori di BERTino e ai contributori.",
                        linkLabel = "Hugging Face · BERTino",
                        link = "https://huggingface.co/indigo-ai/BERTino/tree/90742427dedadb84c393de607c0d66785b59ef51"
                    )
                    if (bertinoLicense != null) {
                        OutlinedButton(
                            onClick = { showBertinoLicense = !showBertinoLicense },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (showBertinoLicense) "Nascondi licenza MIT" else "Leggi licenza MIT")
                        }
                        if (showBertinoLicense) {
                            Text(bertinoLicense, style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        Text("Testo integrale disponibile nel repository del progetto.",
                            style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
                    }
                    HorizontalDivider(color = MotoChatColors.Outline)
                    LicenseEntry(
                        name = "Space Grotesk · Manrope",
                        tag = "SIL OFL 1.1",
                        description = "Font open source inclusi nell'APK per l'uso anche offline. " +
                            "Le licenze integrali sono nel repository del progetto.",
                        linkLabel = "Google Fonts · licenze",
                        link = "https://github.com/google/fonts/tree/main/ofl"
                    )
                    Text(
                        "Le attribuzioni dei dati e le licenze dei componenti di terze parti " +
                            "rimangono applicabili. Questa schermata non sostituisce i testi " +
                            "di licenza e gli avvisi richiesti nelle distribuzioni.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MotoChatColors.TextMuted
                    )
                }

                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = RoundedCornerShape(28.dp),
                    border = BorderStroke(1.dp, MotoChatColors.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MotoChatColors.Text)
                ) {
                    Text("✓  CHIUDI", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
