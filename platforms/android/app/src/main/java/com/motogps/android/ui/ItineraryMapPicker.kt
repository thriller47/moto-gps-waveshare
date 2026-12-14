package com.motogps.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.motogps.android.viewmodel.PlaceSearchResult
import com.motogps.android.viewmodel.SmartStopCandidate
import com.motogps.android.viewmodel.SmartStopResult
import org.osmdroid.util.GeoPoint
import java.util.Locale
import kotlin.math.abs

/** Map first: never put AndroidView inside a scrolling list. Taps select
 * a proposal; only an explicit confirmation modifies the existing draft. */
@Composable
internal fun ItineraryMapPicker(
    routePoints: List<GeoPoint>,
    destination: PlaceSearchResult?,
    waypoints: List<PlaceSearchResult>,
    waypointNumberOffset: Int,
    currentLocation: Pair<Double, Double>?,
    initialNightMode: Boolean,
    replaceDestination: Boolean,
    smartResult: SmartStopResult?,
    onChoosePoint: (Double, Double) -> Unit,
    onChooseStop: (SmartStopCandidate) -> Unit,
    onBack: () -> Unit
) {
    var night by remember(initialNightMode) { mutableStateOf(initialNightMode) }
    var selected by remember(smartResult) { mutableStateOf<Int?>(null) }
    var pickedPoint by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var fit by remember { mutableIntStateOf(0) }
    var focusProposal by remember { mutableStateOf(false) }
    val candidates = smartResult?.candidates.orEmpty()
    val chosen = selected?.let { candidates.getOrNull(it) }
    val reference = remember(smartResult, routePoints) {
        if (smartResult != null && smartResult.baselinePoints.size >= 2)
            smartResult.baselinePoints.map { GeoPoint(it.first, it.second) }
        else routePoints
    }
    val alternative = remember(chosen) {
        chosen?.routePoints.orEmpty().map { GeoPoint(it.first, it.second) }
    }
    val pins = remember(candidates, selected, pickedPoint) {
        if (smartResult != null) candidates.mapIndexed { i, c ->
            ItineraryChoicePin(i + 1, c.place, i == selected)
        } else pickedPoint?.let {
            listOf(ItineraryChoicePin(1, PlaceSearchResult("Punto scelto", "", "Mappa",
                it.first, it.second), true))
        }.orEmpty()
    }
    val fitPoints = remember(reference, alternative, candidates, focusProposal, chosen) {
        if (focusProposal && chosen != null) {
            // Focus on the actual POI with a small area around it, not
            // the entire journey when inspecting a local diversion.
            val lat = chosen.place.latitude
            val lon = chosen.place.longitude
            listOf(GeoPoint(lat - 0.004, lon - 0.006), GeoPoint(lat + 0.004, lon + 0.006))
        } else reference + alternative + candidates.map { GeoPoint(it.place.latitude, it.place.longitude) }
    }
    val map: @Composable (Modifier) -> Unit = { modifier ->
        RouteMapView(
            geoPoints = reference,
            comparisonRoute = alternative,
            routeFitKey = "itinerary-picker:$fit",
            nightMode = night,
            currentLocation = currentLocation,
            destinationLocation = destination?.let { it.latitude to it.longitude },
            waypoints = waypoints,
            waypointNumberOffset = waypointNumberOffset,
            choicePins = pins,
            onChoicePinClick = { number ->
                if (smartResult != null && number in 1..candidates.size) selected = number - 1
            },
            onWaypointLongPress = if (smartResult == null) { lat, lon ->
                pickedPoint = lat to lon
            } else null,
            accessFocusPoints = fitPoints,
            modifier = modifier
        )
    }
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.verticalScroll(rememberScrollState()).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (smartResult != null) {
                Text("Tocca un segnalino o una proposta.", style = MaterialTheme.typography.bodySmall)
                Text("Verde: riferimento offline · Ambra: itinerario proposto",
                    style = MaterialTheme.typography.bodySmall)
                candidates.forEachIndexed { index, candidate ->
                    OutlinedButton(
                        onClick = { selected = index },
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (selected == index) MotoChatColors.GreenSoft
                                else MotoChatColors.SurfaceRaised),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Text("${index + 1}. ${candidate.place.name}", style = MaterialTheme.typography.titleSmall)
                            Text("Fra " + String.format(Locale.ITALY, "%.1f km", candidate.arrivalDistanceM / 1000.0) +
                                " · ${(candidate.arrivalSeconds + 30) / 60} min",
                                style = MaterialTheme.typography.bodySmall)
                            val seconds = candidate.extraSeconds
                            Text("Extra: " + (if (seconds < 0) "-" else "+") +
                                "${abs(seconds) / 60} min ${abs(seconds) % 60} s · " +
                                String.format(Locale.ITALY, "%+.1f km", candidate.extraDistanceM / 1000.0),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (chosen != null) {
                    OutlinedButton(onClick = { focusProposal = true; fit++ },
                        modifier = Modifier.fillMaxWidth()) { Text("Inquadra sosta scelta") }
                }
                Button(onClick = { chosen?.let(onChooseStop) }, enabled = chosen != null,
                    modifier = Modifier.fillMaxWidth()) { Text("Aggiungi alla bozza") }
                Text("La proposta è una stima; Applica modifiche ricalcolerà l'itinerario.",
                    style = MaterialTheme.typography.bodySmall)
            } else {
                Text("Tieni premuto su un punto stradale. La linea verde mostra il percorso prima delle modifiche.",
                    style = MaterialTheme.typography.bodySmall)
                pickedPoint?.let { point ->
                    Text(String.format(Locale.ITALY, "Punto: %.5f, %.5f", point.first, point.second),
                        style = MaterialTheme.typography.bodyMedium)
                }
                Button(onClick = { pickedPoint?.let { onChoosePoint(it.first, it.second) } },
                    enabled = pickedPoint != null, modifier = Modifier.fillMaxWidth()) {
                    Text(if (replaceDestination) "Usa come destinazione" else "Aggiungi tappa")
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().fillMaxHeight(0.88f).padding(horizontal = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onBack) { Text("Indietro") }
            Text(if (smartResult != null) "Soste" else "Tappa sulla mappa",
                style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = { night = !night }) { Text(if (night) "Giorno" else "Notte") }
        }
        OutlinedButton(onClick = { focusProposal = false; fit++ },
            modifier = Modifier.fillMaxWidth()) { Text("Mostra tutto") }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth > maxHeight && maxWidth >= 480.dp) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    map(Modifier.weight(1f).fillMaxHeight())
                    controls(Modifier.widthIn(min = 200.dp, max = 280.dp).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    map(Modifier.weight(1f).fillMaxWidth())
                    controls(Modifier.fillMaxWidth().heightIn(max = maxHeight * 0.43f))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
