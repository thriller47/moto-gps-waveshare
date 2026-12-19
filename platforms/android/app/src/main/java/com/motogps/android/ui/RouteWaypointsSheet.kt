package com.motogps.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
 import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import com.motogps.android.viewmodel.ActiveItineraryDraft
import com.motogps.android.ai.ContextualNlu
import com.motogps.android.ai.ContextualRouteCommand
import com.motogps.android.jni.GeoPointE6
import org.osmdroid.util.GeoPoint
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.motogps.android.routing.ValhallaRouteLocations
import com.motogps.android.viewmodel.PlaceSearchResult

/**
 * Glove-friendly waypoint sheet from Stitch Dark Touring.
 * Query state, result ordering and all ViewModel callbacks are unchanged.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteWaypointsSheet(
    waypoints: List<PlaceSearchResult>,
    searchResults: List<PlaceSearchResult>,
    searching: Boolean,
    error: String?,
    onSearch: (String) -> Unit,
    onAdd: (PlaceSearchResult) -> Unit,
    onRemove: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDismiss: () -> Unit,
    activeDraft: ActiveItineraryDraft? = null,
    activeBusy: Boolean = false,
    activeError: String? = null,
    onApply: () -> Unit = {},
    onReplaceDestination: (PlaceSearchResult) -> Unit = {},
    routePoints: List<GeoPointE6> = emptyList(),
    currentLocation: Pair<Double, Double>? = null,
    nightMode: Boolean = true,
    planningPoints: List<GeoPoint> = emptyList(),
    planningDestination: PlaceSearchResult? = null,
    lockedStop: com.motogps.android.viewmodel.SmartStopRequest? = null,
    smartStops: com.motogps.android.viewmodel.SmartStopUiState = com.motogps.android.viewmodel.SmartStopUiState(),
    onSmartStopSearch: (com.motogps.android.viewmodel.SmartStopRequest) -> Unit = {},
    onSmartStopSelect: (com.motogps.android.viewmodel.SmartStopCandidate) -> Unit = {},
    onSmartStopCancel: () -> Unit = {},
    onOpenContextVoice: () -> Unit = {},
    voiceCommand: Pair<Long, ContextualRouteCommand>? = null,
    onVoiceCommandConsumed: () -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    var replaceDestination by remember { mutableStateOf(false) }
    var pickMap by remember { mutableStateOf(false) }
    var smartMap by remember { mutableStateOf(false) }
    var showSmartStops by remember { mutableStateOf(lockedStop != null) }
    LaunchedEffect(lockedStop) { if(lockedStop != null) showSmartStops = true }
    var showContextText by remember { mutableStateOf(false) }
    var contextText by remember { mutableStateOf("") }
    var reviewedCommand by remember(waypoints, activeDraft, planningDestination) {
        mutableStateOf<ContextualRouteCommand?>(null)
    }
    var contextError by remember { mutableStateOf<String?>(null) }
    val smartStateHolder = rememberSaveableStateHolder()
    LaunchedEffect(smartStops.result) {
        if (showSmartStops && smartStops.result?.candidates?.isNotEmpty() == true) {
            smartMap = true
            pickMap = false
        } else if (smartStops.result == null) smartMap = false
    }
    val canAdd = activeDraft?.canAdd ?: (waypoints.size < ValhallaRouteLocations.MAX_STOPS)
    fun executeContextual(command: ContextualRouteCommand) {
        try {
            require(!activeBusy) { "Attendi la conclusione del calcolo" }
            require(activeDraft != null || planningDestination != null) { "Nessun itinerario da modificare" }
            val offset = activeDraft?.base?.completed?.size ?: 0
            contextError = null
            when (command) {
                is ContextualRouteCommand.FindStop -> {
                    require(canAdd) { "Non ci sono posti liberi per nuove tappe" }
                    replaceDestination = false
                    pickMap = false
                    smartMap = false
                    showSmartStops = true
                    onSmartStopSearch(command.request)
                }
                is ContextualRouteCommand.FindPlace -> {
                    if (command.replaceDestination) require(activeDraft?.canReplaceDestination == true) {
                        "Cambio destinazione disponibile nell'itinerario attivo, esclusi i tour circolari"
                    } else require(canAdd) { "Non ci sono posti liberi per nuove tappe" }
                    onSmartStopCancel()
                    showSmartStops = false
                    smartMap = false
                    pickMap = false
                    replaceDestination = command.replaceDestination
                    query = command.query
                    // Existing Photon search; rider chooses an exact result.
                    onSearch(command.query)
                }
                is ContextualRouteCommand.Remove -> {
                    val index = ContextualNlu.resolve(command.selector, waypoints, offset)
                    onSmartStopCancel()
                    onRemove(index)
                }
                is ContextualRouteCommand.Move -> {
                    val index = ContextualNlu.resolve(
                        ContextualRouteCommand.StopSelector.Number(command.number), waypoints, offset)
                    require(index + command.direction in waypoints.indices) { "Spostamento tappa non valido" }
                    onSmartStopCancel()
                    onMove(index, command.direction)
                }
            }
            reviewedCommand = null
            showContextText = false
            contextText = ""
        } catch (e: IllegalArgumentException) {
            contextError = e.message ?: "Comando non applicabile"
            showContextText = true
        }
    }
    LaunchedEffect(voiceCommand) {
        voiceCommand?.let { (_, command) ->
            onVoiceCommandConsumed()
            executeContextual(command)
        }
    }
    val choosePlace: (PlaceSearchResult) -> Unit = { place ->
        if (replaceDestination) onReplaceDestination(place) else onAdd(place)
        query = ""
        replaceDestination = false
        pickMap = false
    }
    val busyNow by rememberUpdatedState(activeBusy)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true,
        confirmValueChange = { next -> next != SheetValue.Hidden || !busyNow })
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.let {
        it.screenWidthDp > it.screenHeightDp && it.screenWidthDp >= 480
    }
    ModalBottomSheet(
        sheetMaxWidth = if (landscape) 760.dp else 640.dp,
        // ModalBottomSheet has already handled its hide animation when
        // dismiss is called. Close the editor normally; its explicit Indietro
        // button returns from map mode without dismissing the sheet.
        onDismissRequest = { if (!activeBusy) onDismiss() },
        sheetState = sheetState,
        containerColor = MotoChatColors.Surface,
        contentColor = MotoChatColors.Text,
        scrimColor = Color.Transparent,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = MotoChatColors.Outline)
        }
    ) {
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        val sheetFocus = LocalFocusManager.current
        fun submitSearch() {
            if (query.isBlank() || activeBusy) return
            sheetFocus.clearFocus(force = true)
            keyboard?.hide()
            onSearch(query.trim())
        }
        val result = smartStops.result
        if (!activeBusy && (pickMap || (smartMap && result != null))) {
            val points = remember(routePoints, planningPoints) {
                if (activeDraft != null) routePoints.map { GeoPoint(it.latitudeE6 / 1e6, it.longitudeE6 / 1e6) }
                else planningPoints
            }
            ItineraryMapPicker(
                routePoints = points,
                destination = activeDraft?.destination ?: planningDestination,
                waypoints = waypoints,
                waypointNumberOffset = activeDraft?.base?.completed?.size ?: 0,
                currentLocation = currentLocation,
                initialNightMode = nightMode,
                replaceDestination = replaceDestination,
                smartResult = if (smartMap) result else null,
                onChoosePoint = { lat, lon ->
                    choosePlace(PlaceSearchResult("Punto sulla mappa", "", "Mappa", lat, lon))
                },
                onChooseStop = { candidate ->
                    onSmartStopSelect(candidate)
                    smartMap = false
                },
                onBack = { pickMap = false; smartMap = false }
            )
        } else Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(if (activeDraft == null) "TAPPE INTERMEDIE" else "ITINERARIO IN CORSO",
                style = MaterialTheme.typography.labelSmall, color = MotoChatColors.Green)
            Text(
                if (activeDraft == null) "${waypoints.size}/${ValhallaRouteLocations.MAX_STOPS} tappe"
                else "${waypoints.size} tappe residue · ${activeDraft.base.completed.size} raggiunte",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                if (activeDraft == null) "Le tappe sono visitate nell'ordine scelto."
                else "Modifica da fermo. Il percorso corrente resta attivo fino alla conferma e al calcolo di Valhalla.",
                style = MaterialTheme.typography.bodySmall,
                color = MotoChatColors.TextMuted
            )
            // An explicit editor context prevents a voice command from
            // replacing the current journey with a fresh V7 route.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenContextVoice, enabled = !activeBusy,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text("BERTino · Voce")
                }
                OutlinedButton(onClick = {
                    showContextText = !showContextText
                    reviewedCommand = null
                    contextError = null
                }, enabled = !activeBusy, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text("Comando testo")
                }
            }
            if (showContextText) {
                OutlinedTextField(
                    value = contextText,
                    onValueChange = { contextText = it.take(300); reviewedCommand = null; contextError = null },
                    enabled = !activeBusy,
                    label = { Text("Modifica itinerario con BERTino") },
                    placeholder = { Text("Prendiamo un caffè tra 30 minuti") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3
                )
                OutlinedButton(onClick = {
                    sheetFocus.clearFocus(force = true)
                    keyboard?.hide()
                    try {
                        reviewedCommand = ContextualNlu.parse(contextText)
                        contextError = null
                    } catch (e: IllegalArgumentException) {
                        reviewedCommand = null
                        contextError = e.message
                    }
                }, enabled = !activeBusy && contextText.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text("Interpreta comando")
                }
                reviewedCommand?.let { command ->
                    Text(command.summary(), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { executeContextual(command) }, enabled = !activeBusy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Conferma comando") }
                }
            }
            contextError?.let { Text(it, color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall) }
            if (activeDraft != null && activeDraft.base.completed.isNotEmpty()) {
                Text("Raggiunte: " + activeDraft.base.completed.joinToString(" · ") { it.name },
                    style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
            }

            waypoints.forEachIndexed { index, stop ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MotoChatColors.SurfaceRaised,
                    border = BorderStroke(1.dp, MotoChatColors.Outline)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${index + 1 + (activeDraft?.base?.completed?.size ?: 0)}",
                            color = MotoChatColors.Green,
                            style = MaterialTheme.typography.labelLarge
                        )
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(stop.name, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                            stop.smartStopRequest?.let { request ->
                                Text("Sosta intelligente · max +${request.maxExtraMinutes} min / ${request.maxExtraKm} km",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MotoChatColors.TextMuted)
                            }
                        }
                        IconButton(
                            onClick = { onMove(index, -1) },
                            enabled = !activeBusy && index > 0,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Sposta su")
                        }
                        IconButton(
                            onClick = { onMove(index, 1) },
                            enabled = !activeBusy && index < waypoints.lastIndex,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Sposta giù")
                        }
                        IconButton(
                            onClick = { onRemove(index) },
                            enabled = !activeBusy,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Elimina tappa",
                                tint = MotoChatColors.Error
                            )
                        }
                    }
                }
            }

            if (activeDraft != null) {
                Text("Destinazione: ${activeDraft.destination.name}", style = MaterialTheme.typography.titleSmall)
                if (activeDraft.canReplaceDestination) {
                    OutlinedButton(onClick = { replaceDestination = !replaceDestination; pickMap = false },
                        enabled = !activeBusy, modifier = Modifier.fillMaxWidth()) {
                        Text(if (replaceDestination) "Annulla cambio destinazione" else "Cambia destinazione")
                    }
                } else Text("Il ritorno del tour circolare rimane fisso.",
                    style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
            }
            if (canAdd || replaceDestination) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    label = { Text(if (replaceDestination) "Cerca nuova destinazione" else "Cerca tappa o coordinate") },
                    enabled = !activeBusy,
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    trailingIcon = {
                        IconButton(
                            onClick = {
                                submitSearch()
                            },
                            enabled = !activeBusy && query.isNotBlank()
                        ) {
                            Icon(Icons.Default.Search, contentDescription = "Cerca")
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        submitSearch()
                    })
                )
                if (searching) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (error != null) {
                    Text(
                        error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                searchResults.take(6).forEach { place ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !activeBusy) {
                            sheetFocus.clearFocus(force = true)
                            keyboard?.hide()
                            choosePlace(place)
                        },
                        color = MotoChatColors.SurfaceRaised,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MotoChatColors.Outline)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = if (replaceDestination) "Scegli destinazione" else "Aggiungi tappa",
                                tint = MotoChatColors.Green
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(place.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    listOf(
                                        place.displayArea.ifBlank { place.address },
                                        place.distanceLabel
                                    ).filter { it.isNotBlank() }.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MotoChatColors.TextMuted
                                )
                            }
                        }
                    }
                }
            }
            if (canAdd && (activeDraft != null || planningDestination != null)) {
                OutlinedButton(
                    onClick = {
                        showSmartStops = !showSmartStops
                        if (!showSmartStops) onSmartStopCancel()
                        replaceDestination = false
                        pickMap = false
                        smartMap = false
                    },
                    enabled = !activeBusy, modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (showSmartStops) "Chiudi soste intelligenti" else "Soste intelligenti")
                }
                if (showSmartStops) smartStateHolder.SaveableStateProvider("smart-stop-input") {
                    SmartStopPanel(
                        state = smartStops, enabled = !activeBusy, lockedRequest = lockedStop,
                        onSearch = onSmartStopSearch, onSelect = onSmartStopSelect,
                        onCancel = onSmartStopCancel,
                        onShowMap = { smartMap = true; pickMap = false },
                        planning = activeDraft == null
                    )
                }
            }
            if (activeDraft != null) {
                if (canAdd || replaceDestination) {
                    OutlinedButton(onClick = { pickMap = true; smartMap = false },
                        enabled = !activeBusy, modifier = Modifier.fillMaxWidth()) {
                        Text("Scegli sulla mappa")
                    }
                }
                activeError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (activeBusy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Calcolo nuovo itinerario…", style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = onApply, enabled = activeDraft.changed && !activeBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text("Applica modifiche")
                }
                TextButton(onClick = onDismiss, enabled = !activeBusy, modifier = Modifier.fillMaxWidth()) {
                    Text("Annulla")
                }
            } else {
                if (canAdd) {
                    OutlinedButton(onClick = { pickMap = true; smartMap = false },
                        enabled = !activeBusy, modifier = Modifier.fillMaxWidth()) { Text("Scegli sulla mappa") }
                }
                if (activeBusy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Verifica itinerario…", style = MaterialTheme.typography.bodySmall)
                }
                Text("Puoi scegliere una tappa direttamente sulla mappa, senza oscuramento.",
                    style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
