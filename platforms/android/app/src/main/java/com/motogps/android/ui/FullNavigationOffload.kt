package com.motogps.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogps.android.viewmodel.LocalRenderFrame
import com.motogps.android.viewmodel.PlaceSearchResult
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

@Composable
fun FullNavigationOffload(
    feed: StateFlow<LocalRenderFrame?>,
    night: Boolean,
    onToggleNight: () -> Unit,
    hasArrived: Boolean,
    onOverview: () -> Unit,
    onStop: () -> Unit,
    freeMode: Boolean = false,
    nextWaypointToSkip: PlaceSearchResult? = null,
    isLoading: Boolean = false,
    onSkipNextWaypoint: () -> Unit = {},
    onEditItinerary: () -> Unit = {},
    itineraryBusy: Boolean = false,
    onDownloadFreeArea: (() -> Unit)? = null,
    freeDownloadBusy: Boolean = false,
    freeDownloadStatus: String? = null,
    freeDownloadProgress: Float = 0f,
    onCancelFreeDownload: () -> Unit = {}
) {
    val view = LocalView.current
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    val frame by feed.collectAsState()
    val snapshot = frame?.snapshot
    val fresh = snapshot?.hasFix == true && !snapshot.gnssStale
    val bg = if (night) Color(0xFF141719) else Color(0xFFF4F3EF)
    val fg = if (night) Color.White else Color(0xFF182020)
    val panel = if (night) Color(0xFF25292C) else Color.White
    var confirmStop by remember { mutableStateOf(false) }
    var confirmSkip by remember(nextWaypointToSkip) { mutableStateOf(false) }
    var perspective by rememberSaveable { mutableStateOf(200) }
    fun distance(m: Long): String = if (m < 1000) "$m m"
        else String.format(Locale.ITALY, "%.1f km", m / 1000.0)

    val guidance: @Composable (Modifier, Boolean) -> Unit = { modifier, compact ->
        Surface(color = panel, contentColor = fg, modifier = modifier) {
            Column(Modifier.padding(if (compact) 10.dp else 16.dp)) {
                if (freeMode) {
                    Text("Navigazione libera", fontSize = if (compact) 20.sp else 25.sp,
                        fontWeight = FontWeight.Bold)
                    if (!fresh) Text("Attesa GPS", fontSize = 14.sp)
                } else if (hasArrived) {
                    Text("Destinazione raggiunta", fontSize = if (compact) 20.sp else 25.sp,
                        fontWeight = FontWeight.Bold)
                } else if (!fresh) {
                    Text("Attesa GPS", fontSize = if (compact) 20.sp else 24.sp,
                        fontWeight = FontWeight.Bold)
                } else {
                    if (snapshot.maneuverName !in setOf("continue", "none", "arrive") &&
                        snapshot.distanceToManeuverM <= 200L) {
                        Text(distance(snapshot.distanceToManeuverM),
                            fontSize = if (compact) 28.sp else 32.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(snapshot.instructionText.ifBlank { "Segui il percorso" },
                        fontSize = if (compact) 16.sp else 19.sp, maxLines = 3,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
        }
    }
    val map: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier) {
            LiveRenderOffload(feed, Modifier.fillMaxSize(), night, fullScreen = true,
                perspectivePercent = perspective)
            Surface(color = panel, contentColor = fg, shape = MaterialTheme.shapes.small,
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)) {
                Row {
                    TextButton(onClick = { perspective = when(perspective) {
                        0 -> 200
                        200 -> 250
                        else -> 0
                    } },contentPadding=PaddingValues(horizontal=6.dp)) {
                        Text(if (perspective == 0) "2D" else "2.5D $perspective%")
                    }
                }
            }
            if (fresh && !hasArrived) {
                val limit = snapshot.speedLimitKPH
                if (limit > 0) {
                    Box(Modifier.align(Alignment.BottomStart).padding(12.dp)
                        .size(64.dp).background(Color.White, CircleShape)
                        .border(5.dp, Color(0xFFD63838), CircleShape),
                        contentAlignment = Alignment.Center) {
                        Text(limit.toString(), color = Color.Black, fontSize = 25.sp,
                            fontWeight = FontWeight.Bold)
                    }
                }
                frame?.speedAlertDistanceM?.let { meters ->
                    Surface(color = Color(0xFFFFC45B), contentColor = Color(0xFF242018),
                        modifier = Modifier.align(Alignment.TopCenter).padding(8.dp)) {
                        Text("Autovelox · ${distance(meters.toLong())}",
                            Modifier.padding(12.dp), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
    val summary: @Composable (Modifier, Boolean) -> Unit = { modifier, compact ->
        Surface(color = panel, contentColor = fg, modifier = modifier) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                if (snapshot != null && fresh && !hasArrived && !freeMode) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text("All’arrivo", fontSize = if (compact) 12.sp else 14.sp)
                            Text(distance(snapshot.remainingDistanceM),
                                fontSize = if (compact) 22.sp else 28.sp,
                                fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Tempo residuo", fontSize = if (compact) 12.sp else 14.sp)
                            val minutes = (snapshot.remainingDurationS + 59) / 60
                            Text(if (minutes >= 60) "${minutes/60} h ${minutes%60} min"
                                else "$minutes min", fontSize = if (compact) 18.sp else 24.sp,
                                fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (!freeMode && !hasArrived) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(onClick = onEditItinerary,
                            enabled = !isLoading && !itineraryBusy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp)) {
                            Text("Tappe")
                        }
                        if (nextWaypointToSkip != null) {
                            OutlinedButton(onClick = { confirmSkip = true },
                                enabled = !isLoading && !itineraryBusy && snapshot?.routeRequestInFlight != true,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp)) {
                                Text("Salta tappa")
                            }
                        }
                    }
                }
                if (freeMode) {
                    // Public tile service: every area download is an explicit,
                    // stationary action; GPS movement never triggers requests.
                    if (onDownloadFreeArea != null) {
                        val areaDownloading = freeDownloadBusy && freeDownloadStatus != null
                        val stopped = fresh && (snapshot?.speedDeciKPH ?: Int.MAX_VALUE) <= 10
                        if (areaDownloading) {
                            LinearProgressIndicator(
                                progress = { freeDownloadProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth())
                            TextButton(onClick = onCancelFreeDownload,
                                modifier = Modifier.fillMaxWidth()) { Text("Annulla download zona") }
                        } else {
                            OutlinedButton(onClick = onDownloadFreeArea,
                                enabled = stopped && !freeDownloadBusy,
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 4.dp)) {
                                Text("Scarica zona")
                            }
                        }
                        val message = if (areaDownloading) freeDownloadStatus
                            else if (fresh && frame?.roads.isNullOrEmpty() &&
                                freeDownloadStatus?.contains("non completato") != true &&
                                freeDownloadStatus?.contains("interrotto") != true)
                                "Strade non in cache: fermati per scaricare la zona"
                            else freeDownloadStatus
                        if (message != null) Text(message, fontSize = 12.sp, maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onToggleNight, modifier = Modifier.weight(1f)) {
                            Text(if (night) "Giorno" else "Notte")
                        }
                        Button(onClick = onStop, modifier = Modifier.weight(1f)) { Text("Termina") }
                    }
                } else if (compact) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(onClick = onOverview, modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Percorso") }
                        OutlinedButton(onClick = onToggleNight, modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 4.dp)) {
                            Text(if (night) "Giorno" else "Notte")
                        }
                    }
                    Button(onClick = { if (hasArrived) onStop() else confirmStop = true },
                        modifier = Modifier.fillMaxWidth()) { Text(if (hasArrived) "Concludi" else "Termina") }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onOverview, modifier = Modifier.weight(1f)) { Text("Percorso") }
                        OutlinedButton(onClick = onToggleNight, modifier = Modifier.weight(1f)) {
                            Text(if (night) "Giorno" else "Notte")
                        }
                        Button(onClick = { if (hasArrived) onStop() else confirmStop = true },
                            modifier = Modifier.weight(1f)) { Text(if (hasArrived) "Concludi" else "Termina") }
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(bg).systemBarsPadding()) {
        // Use the available viewport, not device orientation: split-screen and
        // foldables can have landscape constraints in portrait configuration.
        if (maxWidth > maxHeight && maxWidth >= 480.dp) {
            val sideWidth = (maxWidth * 0.30f).coerceIn(192.dp, 280.dp)
            Row(Modifier.fillMaxSize()) {
                map(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(sideWidth).fillMaxHeight().background(panel)
                    .verticalScroll(rememberScrollState())) {
                    guidance(Modifier.fillMaxWidth(), true)
                    summary(Modifier.fillMaxWidth(), true)
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                guidance(Modifier.fillMaxWidth(), false)
                map(Modifier.weight(1f).fillMaxWidth())
                summary(Modifier.fillMaxWidth(), false)
            }
        }
    }
    if (confirmSkip && !freeMode && !hasArrived && nextWaypointToSkip != null) {
        CenteredSettingsDialog(
            onDismissRequest = { confirmSkip = false },
            title = { Text("Saltare questa tappa?") },
            text = { Text("Saltare \"${nextWaypointToSkip.name}\"? Il percorso verrà ricalcolato verso la tappa successiva o la destinazione. Le altre tappe resteranno invariate.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmSkip = false
                    onSkipNextWaypoint()
                }, enabled = !isLoading && snapshot?.routeRequestInFlight != true) { Text("Salta tappa") }
            },
            dismissButton = { TextButton(onClick = { confirmSkip = false }) { Text("Annulla") } }
        )
    }
    if (confirmStop) {
        AlertDialog(onDismissRequest = { confirmStop = false },
            title = { Text("Terminare la navigazione?") },
            confirmButton = { TextButton(onClick = { confirmStop = false; onStop() }) { Text("Termina") } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Annulla") } })
    }
}
