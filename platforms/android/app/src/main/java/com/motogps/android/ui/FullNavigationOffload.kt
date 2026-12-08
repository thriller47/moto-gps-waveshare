package com.motogps.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogps.android.viewmodel.LocalRenderFrame
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

@Composable
fun FullNavigationOffload(
    feed: StateFlow<LocalRenderFrame?>,
    night: Boolean,
    onToggleNight: () -> Unit,
    hasArrived: Boolean,
    onOverview: () -> Unit,
    onStop: () -> Unit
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
    fun distance(m: Long): String = if (m < 1000) "$m m"
        else String.format(Locale.ITALY, "%.1f km", m / 1000.0)

    Column(Modifier.fillMaxSize().background(bg).systemBarsPadding()) {
        Surface(color = panel, contentColor = fg, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                if (hasArrived) {
                    Text("Destinazione raggiunta", fontSize = 25.sp, fontWeight = FontWeight.Bold)
                } else if (!fresh) {
                    Text("Attesa GPS", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                } else if (snapshot != null) {
                    if (snapshot.maneuverName !in setOf("continue", "none", "arrive") &&
                        snapshot.distanceToManeuverM <= 200L) {
                        Text(distance(snapshot.distanceToManeuverM), fontSize = 32.sp,
                            fontWeight = FontWeight.Bold)
                    }
                    Text(snapshot.instructionText.ifBlank { "Segui il percorso" },
                        fontSize = 19.sp, maxLines = 3)
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LiveRenderOffload(feed, Modifier.fillMaxSize(), night, fullScreen = true)
            if (fresh && !hasArrived && snapshot != null) {
                val limit = snapshot.speedLimitKPH
                if (limit > 0) {
                    Box(Modifier.align(Alignment.BottomStart).padding(16.dp)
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
        Surface(color = panel, contentColor = fg, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (snapshot != null && fresh && !hasArrived) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("All’arrivo")
                            Text(distance(snapshot.remainingDistanceM), fontSize = 28.sp,
                                fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Tempo residuo")
                            val minutes = (snapshot.remainingDurationS + 59) / 60
                            Text(if (minutes >= 60) "${minutes/60} h ${minutes%60} min"
                                else "$minutes min", fontSize = 24.sp,
                                fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onOverview, modifier = Modifier.weight(1f)) {
                        Text("Percorso")
                    }
                    OutlinedButton(onClick = onToggleNight, modifier = Modifier.weight(1f)) {
                        Text(if (night) "Giorno" else "Notte")
                    }
                    Button(onClick = { if (hasArrived) onStop() else confirmStop = true },
                        modifier = Modifier.weight(1f)) { Text(if (hasArrived) "Concludi" else "Termina") }
                }
            }
        }
    }
    if (confirmStop) {
        AlertDialog(onDismissRequest = { confirmStop = false },
            title = { Text("Terminare la navigazione?") },
            confirmButton = { TextButton(onClick = { confirmStop = false; onStop() }) { Text("Termina") } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Annulla") } })
    }
}
