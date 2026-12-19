package com.motogps.android.ui

import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
    val fitPoints = remember(reference, alternative, candidates, focusProposal, chosen,
        waypoints, destination, pickedPoint, currentLocation) {
        if (focusProposal && chosen != null) {
            // Focus on the actual POI with a small area around it, not
            // the entire journey when inspecting a local diversion.
            val lat = chosen.place.latitude
            val lon = chosen.place.longitude
            listOf(GeoPoint((lat - 0.004).coerceIn(-85.0, 85.0), (lon - 0.006).coerceIn(-180.0, 180.0)),
                GeoPoint((lat + 0.004).coerceIn(-85.0, 85.0), (lon + 0.006).coerceIn(-180.0, 180.0)))
        } else buildList {
            addAll(reference)
            addAll(alternative)
            candidates.forEach { add(GeoPoint(it.place.latitude, it.place.longitude)) }
            waypoints.forEach { add(GeoPoint(it.latitude, it.longitude)) }
            destination?.let { add(GeoPoint(it.latitude, it.longitude)) }
            pickedPoint?.let { add(GeoPoint(it.first, it.second)) }
            if (reference.size < 2) currentLocation?.let { add(GeoPoint(it.first, it.second)) }
        }
    }
    val mapShape = RoundedCornerShape(16.dp)
    // Compose clipping alone is not sufficient for an embedded AndroidView.
    // Also clip osmdroid's native drawing to its own measured viewport.
    val mapOutline = remember {
        object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width <= 0 || view.height <= 0) {
                    outline.setEmpty()
                } else {
                    val radius = (15f * view.resources.displayMetrics.density)
                        .coerceAtMost(minOf(view.width, view.height) / 2f)
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
        }
    }
    val map: @Composable (Modifier) -> Unit = { modifier ->
        // osmdroid is an AndroidView: constrain and clip its drawing explicitly,
        // not just its Compose measurement. Keep map and list as siblings.
        Surface(
            modifier = modifier.clipToBounds(),
            shape = mapShape,
            color = MotoChatColors.SurfaceRaised,
            border = BorderStroke(1.dp, MotoChatColors.Outline)
        ) {
            Box(Modifier.fillMaxSize().padding(1.dp).clip(mapShape).clipToBounds()) {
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
                        if (smartResult != null && number in 1..candidates.size) {
                            selected = number - 1
                        }
                    },
                    onWaypointLongPress = if (smartResult == null) { lat, lon ->
                        pickedPoint = lat to lon
                    } else null,
                    accessFocusPoints = fitPoints,
                    onMapReady = { view ->
                        if (view.outlineProvider !== mapOutline) {
                            view.outlineProvider = mapOutline
                            view.clipToOutline = true
                            view.invalidateOutline()
                        }
                    },
                    modifier = Modifier.fillMaxSize().clipToBounds()
                )
            }
        }
    }
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        Surface(
            modifier = modifier.clipToBounds(),
            color = MotoChatColors.Surface,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, MotoChatColors.Outline)
        ) {
            Column(Modifier.fillMaxWidth().clipToBounds().padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (smartResult != null) {
                    Text("Verde: riferimento · Ambra: proposta",
                        style = MaterialTheme.typography.labelSmall)
                    // Only this list scrolls. A pin tap updates the fixed
                    // confirmation below, even when its row is off screen.
                    Column(Modifier.weight(1f, fill = false).fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                    }
                    Text(chosen?.let { "${(selected ?: 0) + 1}. ${it.place.name}" }
                        ?: "Tocca una proposta o un segnalino",
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(onClick = { focusProposal = true; fit++ },
                            enabled = chosen != null, contentPadding = PaddingValues(horizontal = 4.dp),
                            modifier = Modifier.weight(1f)) { Text("Inquadra") }
                        Button(onClick = { chosen?.let(onChooseStop) }, enabled = chosen != null,
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            modifier = Modifier.weight(1.3f)) { Text("Aggiungi") }
                    }
                } else {
                    Text("Tieni premuto su un punto stradale.", style = MaterialTheme.typography.bodySmall)
                    Text("Verde: percorso prima delle modifiche.", style = MaterialTheme.typography.bodySmall)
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
            val controlsMaxHeight = maxHeight * 0.48f
            if (maxWidth > maxHeight && maxWidth >= 480.dp) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    map(Modifier.weight(1f).fillMaxHeight())
                    controls(Modifier.widthIn(min = 220.dp, max = 280.dp).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Independent bounded viewports: no map or scrolling
                    // controls may paint into the neighboring region.
                    map(Modifier.weight(1f).fillMaxWidth())
                    if (smartResult != null) {
                        controls(Modifier.fillMaxWidth().height(controlsMaxHeight))
                    } else {
                        controls(Modifier.fillMaxWidth().heightIn(max = controlsMaxHeight))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
