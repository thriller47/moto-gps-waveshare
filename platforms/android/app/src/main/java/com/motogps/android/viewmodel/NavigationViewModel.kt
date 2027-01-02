package com.motogps.android.viewmodel

import com.motogps.android.diagnostics.AiPipelineTrace

import android.content.Context
import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.CancellationSignal
import com.motogps.android.map.MotomapPackImporter
import android.location.Location
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.motogps.android.ai.AiDnaSelection
import com.motogps.android.ai.AiPoiSelection
import com.motogps.android.ai.AiRouteIntent
import com.motogps.android.ai.CurvyLevel
import com.motogps.android.ai.MappedAiRouteAction
import com.motogps.android.ai.MotoAiRouteMapper
import com.motogps.android.ai.MotoAiRouteParser
import com.motogps.android.ai.RouteComparisonOption
import com.motogps.android.ble.MotoBLEManager
import com.motogps.android.diagnostics.DiagnosticLog
import com.motogps.android.diagnostics.ReplayTraceRecorder
import com.motogps.android.jni.GeoPointE6
import com.motogps.android.jni.MotoBLEMapRoadPolyline
import com.motogps.android.jni.MotoBLEMapScene
import com.motogps.android.jni.MotoBLENavigationSnapshot
import com.motogps.android.jni.MotoBLEDeviceCommand
import com.motogps.android.jni.MotoBLERouteGeometry
import com.motogps.android.jni.MotoBLESpeedAlert
import kotlin.math.roundToInt
import com.motogps.android.map.HybridMapRepository
import com.motogps.android.map.MapRoadSegment
import com.motogps.android.map.RoadContextJunctions
import com.motogps.android.map.OpenFreeMapTileProbe
import com.motogps.android.map.OpenFreeMapRouteCorridor
import com.motogps.android.map.OpenFreeMapRoundaboutGeometry
import com.motogps.android.map.SavedMapInfo
import com.motogps.android.location.LocationFixFilter
import com.motogps.android.location.NavigationFixFreshness
import com.motogps.android.routing.OfflineValhallaRouter
import com.motogps.android.routing.OnlineValhallaRouter
import com.motogps.android.routing.OnlineValhallaElevation
import com.motogps.android.routing.ValhallaGraphImporter
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import com.motogps.android.routing.RoutePreferencesCodec
import com.motogps.android.routing.RoutePreferencesLoadGate
import com.motogps.android.routing.ValhallaTurnGuidance
import com.motogps.android.routing.StreetHintRouting
import com.motogps.android.routing.ValhallaRouteLocations
import com.motogps.android.routing.ValhallaAccessMismatch
import com.motogps.android.routing.CircularTourPlanner
import com.motogps.android.routing.RerouteDepartureDirection
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

data class PlaceSearchResult(
    val name: String,
    val address: String,
    val displayArea: String,
    val latitude: Double,
    val longitude: Double,
    val distanceMeters: Double? = null,
    val requiresRoadAccess: Boolean = false,
    val searchSource: String = "",
    val photonKind: String = "",
    val photonScope: String = "",
    val photonStreetAddress: Boolean = false,
    // Canonical Photon road metadata only; never inferred from the displayed address.
    val photonStreetHint: String? = null,
    // Temporary constraint on a proposed stop; stripped after successful navigation commit.
    val smartStopRequest: SmartStopRequest? = null,
    // Only planner-created hints may advance at a snapped leg endpoint.
    val automaticRouteHint: Boolean = false
) {
    val distanceLabel: String
        get() = distanceMeters?.takeIf { it.isFinite() && it >= 0 }?.let {
            if (it < 1000.0) "${it.toInt()} m"
            else String.format(Locale.ITALY, "%.1f km", it / 1000.0)
        } ?: ""
}

data class RouteOption(
    val id: String,
    val name: String,
    val distanceMeters: Long,
    val durationSeconds: Long,
    val steps: List<String>,
    val rawRouteJson: JSONObject,
    val explorerStops: List<PlaceSearchResult>? = null,
    val explorerMetrics: ExplorerMetrics? = null,
    val aiMaxDurationMin: Int? = null,
    val aiWeatherNotice: String? = null,
    val aiWeatherCaution: Boolean = false
) {
    val exceedsAiDuration: Boolean get() = aiMaxDurationMin?.let { durationSeconds > it * 60L } ?: false
}

class NavigationViewModel(internal val bleManager: MotoBLEManager, private val appContext: Context? = null) : ViewModel() {
    private val _connectionState = MutableStateFlow("Non connesso")
    val connectionState: StateFlow<String> = _connectionState

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _searchResults = MutableStateFlow<List<PlaceSearchResult>>(emptyList())
    val searchResults: StateFlow<List<PlaceSearchResult>> = _searchResults

    private val _voiceRouteError = MutableStateFlow<String?>(null)
    val voiceRouteError: StateFlow<String?> = _voiceRouteError
    fun dismissVoiceRouteError() { _voiceRouteError.value = null }

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage

    private val _routePreview = MutableStateFlow<PlaceSearchResult?>(null)
    val routePreview: StateFlow<PlaceSearchResult?> = _routePreview

    private val _savedCircularTours = MutableStateFlow<List<SavedCircularTour>>(emptyList())
    val savedCircularTours: StateFlow<List<SavedCircularTour>> = _savedCircularTours
    private var circularRequestedKm = 100
    private var circularOrientationDegrees = 0
    private var c7FreeLoopOrientationDegrees = 0
    private var previewOriginOverride: Pair<Double, Double>? = null

    fun loadSavedCircularTours(context: Context) {
        _savedCircularTours.value = SavedCircularTourStore.read(context.applicationContext)
    }

    fun saveCurrentCircularTour(context: Context, title: String) {
        val preview = _routePreview.value
        if (_isNavigating.value || preview?.displayArea != "Tour circolare") {
            _errorMessage.value = "Apri un tour circolare prima di salvarlo"
            return
        }
        if (title.isBlank()) {
            _errorMessage.value = "Inserisci un nome per il tour"
            return
        }
        try {
            val via = _routeWaypoints.value.toList()
            // The preview editor can remove or reorder stops. Save the actual
            // route plan; only surviving user points remain compulsory.
            val mandatory = via.filter { waypoint ->
                !waypoint.automaticRouteHint && _circularMandatoryStops.value.any { chosen ->
                    calculateDistanceMeters(waypoint.latitude, waypoint.longitude,
                        chosen.latitude, chosen.longitude) < 60.0
                }
            }
            val tour = SavedCircularTour(
                java.util.UUID.randomUUID().toString(), title.trim().take(80),
                previewOriginOverride ?: (preview.latitude to preview.longitude),
                circularRequestedKm, circularOrientationDegrees,
                mandatory, via, _routePreferences.value
            )
            _savedCircularTours.value =
                SavedCircularTourStore.save(context.applicationContext, tour)
            DiagnosticLog.event("CIRCULAR_TOUR_SAVED",
                "stops=${tour.via.size} mandatory=${tour.mandatory.size}")
        } catch (e: Exception) {
            _errorMessage.value = "Impossibile salvare il tour: ${e.message}"
        }
    }

    fun removeSavedCircularTour(context: Context, id: String) {
        try {
            _savedCircularTours.value =
                SavedCircularTourStore.remove(context.applicationContext, id)
        } catch (e: Exception) {
            _errorMessage.value = "Impossibile eliminare il tour: ${e.message}"
        }
    }

    fun openSavedCircularTour(tour: SavedCircularTour, fromCurrentPosition: Boolean) {
        if (_isNavigating.value) return
        if (fromCurrentPosition && !hasFirstFix) {
            _errorMessage.value = "Attendi un fix GPS per partire dalla posizione attuale"
            return
        }
        if (c7DefaultBeforeTrip != null || _c7RequiredStop.value != null) clearRoutePreview()
        circularRequestedKm = tour.desiredKm
        circularOrientationDegrees = tour.orientationDegrees
        _circularMandatoryStops.value = tour.mandatory.toList()
        resumeOriginSession = null
        _routeWaypoints.value = tour.via.toList()
        previewDurationBudget.clear()
        setTripPreferences(tour.preferences)
        previewOriginOverride = if (fromCurrentPosition) null else tour.departure
        val destination = if (fromCurrentPosition) currentLocation.value else tour.departure
        DiagnosticLog.event("CIRCULAR_TOUR_LOADED",
            "mandatory=${tour.mandatory.size} stops=${tour.via.size} " +
                "origin=${if (fromCurrentPosition) "current" else "saved"}")
        previewRoute(PlaceSearchResult("Ritorno al punto di partenza", "",
            "Tour circolare", destination.first, destination.second))
    }

    private val _pausedTour = MutableStateFlow<TourSession?>(null)
    val pausedTour: StateFlow<TourSession?> = _pausedTour
    private var lastTourCheckpointMillis = 0L
    private var resumeOriginSession: TourSession? = null

    fun loadTourSession(context: Context) {
        // An active session from a previous process is resumable, but NEVER
        // auto-resume its BLE navigation or overwrite its completed stops.
        _pausedTour.value = TourSessionStore.read(context.applicationContext)
    }

    private fun saveTourCheckpoint(paused: Boolean) {
        val context = appContext ?: navigationMapsContext
            ?: throw IllegalStateException("Contesto Android non disponibile")
        val destination = activeDestination ?: return
        if (destination.displayArea != "Tour circolare") return
        val (lat, lon) = _currentLocation.value
        val checkpoint = TourSession(destination, activeWaypoints.toList(),
            nextWaypointIndex.coerceIn(0, activeWaypoints.size),
            _routePreferences.value, lat, lon,
            System.currentTimeMillis(), paused)
        TourSessionStore.write(context.applicationContext, checkpoint)
        _pausedTour.value = checkpoint
        lastTourCheckpointMillis = SystemClock.elapsedRealtime()
    }

    private fun discardTourCheckpoint() {
        val context = appContext ?: navigationMapsContext
        if (context != null) {
            TourSessionStore.clear(context.applicationContext)
        }
        _pausedTour.value = null
    }

    fun pauseTour() {
        if (!_isNavigating.value || activeDestination?.displayArea != "Tour circolare") return
        try {
            saveTourCheckpoint(paused = true)
        } catch (e: Exception) {
            _errorMessage.value = "Pausa non salvata: ${e.message}"
            return // Never terminate navigation if persistence failed.
        }
        DiagnosticLog.event("TOUR_PAUSED",
            "completed=$nextWaypointIndex total=${activeWaypoints.size}")
        stopNavigationInternal(preserveTourCheckpoint = true)
    }

    fun previewResumeTour() {
        if (_isNavigating.value || _isLoading.value) return
        val checkpoint = _pausedTour.value ?: return
        if (!hasFirstFix) {
            _errorMessage.value = "Attendi un fix GPS valido per riprendere il tour"
            return
        }
        if (c7DefaultBeforeTrip != null || _c7RequiredStop.value != null) clearRoutePreview()
        previewDurationBudget.clear()
        setTripPreferences(checkpoint.preferences)
        resumeOriginSession = checkpoint
        _routeWaypoints.value = checkpoint.pendingStops
        previewOriginOverride = null
        DiagnosticLog.event("TOUR_RESUME_PREVIEW",
            "completed=${checkpoint.completedStops} pending=${checkpoint.pendingStops.size}")
        previewRoute(checkpoint.destination)
        // Do not start navigation without user confirmation.
    }

    fun discardPausedTour() {
        if (_isNavigating.value) return
        try {
            discardTourCheckpoint()
        } catch (e: Exception) {
            _errorMessage.value = "Impossibile eliminare il tour sospeso: ${e.message}"
        }
    }

    private val _c7RequiredStop = MutableStateFlow<SmartStopRequest?>(null)
    val c7RequiredStop: StateFlow<SmartStopRequest?> = _c7RequiredStop
    private val _routeWaypoints = MutableStateFlow<List<PlaceSearchResult>>(emptyList())
    val routeWaypoints: StateFlow<List<PlaceSearchResult>> = _routeWaypoints
    private val _circularMandatoryStops = MutableStateFlow<List<PlaceSearchResult>>(emptyList())
    val circularMandatoryStops: StateFlow<List<PlaceSearchResult>> = _circularMandatoryStops

    fun addCircularMandatoryStop(place: PlaceSearchResult) {
        if (_isNavigating.value || _circularMandatoryStops.value.size >= ValhallaRouteLocations.MAX_STOPS) return
        if (!place.latitude.isFinite() || !place.longitude.isFinite() ||
            place.latitude !in -90.0..90.0 || place.longitude !in -180.0..180.0) {
            _errorMessage.value = "Coordinate tappa non valide"
            return
        }
        val duplicate = _circularMandatoryStops.value.any {
            calculateDistanceMeters(it.latitude, it.longitude,
                place.latitude, place.longitude) < 60.0
        }
        if (duplicate) {
            _errorMessage.value = "Questo luogo è già fra le tappe obbligatorie"
            return
        }
        _circularMandatoryStops.value = _circularMandatoryStops.value + place
        _waypointSearchResults.value = emptyList()
        DiagnosticLog.event("CIRCULAR_POI", "action=add count=${_circularMandatoryStops.value.size}")
    }

    fun removeCircularMandatoryStop(index: Int) {
        if (_isNavigating.value || index !in _circularMandatoryStops.value.indices) return
        _circularMandatoryStops.value =
            _circularMandatoryStops.value.filterIndexed { i, _ -> i != index }
        DiagnosticLog.event("CIRCULAR_POI", "action=remove count=${_circularMandatoryStops.value.size}")
    }

    fun moveCircularMandatoryStop(index: Int, direction: Int) {
        if (_isNavigating.value || direction !in listOf(-1, 1)) return
        val updated = _circularMandatoryStops.value.toMutableList()
        if (index !in updated.indices || index + direction !in updated.indices) return
        java.util.Collections.swap(updated, index, index + direction)
        _circularMandatoryStops.value = updated
    }

    private val _waypointSearchResults = MutableStateFlow<List<PlaceSearchResult>>(emptyList())
    val waypointSearchResults: StateFlow<List<PlaceSearchResult>> = _waypointSearchResults
    private val _waypointSearching = MutableStateFlow(false)
    val waypointSearching: StateFlow<Boolean> = _waypointSearching
    private val _waypointSearchError = MutableStateFlow<String?>(null)
    val waypointSearchError: StateFlow<String?> = _waypointSearchError
    private var waypointSearchJob: Job? = null
    private var activeWaypoints: List<PlaceSearchResult> = emptyList()
    private var activeStreetStops: Map<Int, Pair<Double, Double>> = emptyMap()
    private var activeStreetDestination: Pair<Double, Double>? = null

    // Keep the selected address immutable; only validated route access points
    // replace the GPS reach target and BLE marker for matched hints.
    private fun reachedPoint(index: Int, place: PlaceSearchResult): Pair<Double, Double> =
        activeStreetStops[index] ?: (place.latitude to place.longitude)

    private fun updateStreetTargets(targets: Map<Int, Pair<Double, Double>>) {
        val pendingCount = activeWaypoints.size - nextWaypointIndex
        activeStreetStops = targets.filterKeys { it in 1..pendingCount }
            .mapKeys { nextWaypointIndex + it.key - 1 }
        val destination = targets[pendingCount + 1]
        if (destination != activeStreetDestination) arrivalDetector.reset()
        activeStreetDestination = destination
    }

    private fun markerPlace(place: PlaceSearchResult, point: Pair<Double, Double>?): PlaceSearchResult =
        if (point == null) place else place.copy(latitude = point.first,
            longitude = point.second, photonStreetHint = null)
    private var nextWaypointIndex = 0
    private val _nextWaypointToSkip = MutableStateFlow<PlaceSearchResult?>(null)
    val nextWaypointToSkip: StateFlow<PlaceSearchResult?> = _nextWaypointToSkip

    private fun publishPendingWaypoint() {
        _nextWaypointToSkip.value = activeWaypoints.getOrNull(nextWaypointIndex)
    }

    private val _activeRouteOverview = MutableStateFlow<ActiveRouteOverview?>(null)
    val activeRouteOverview: StateFlow<ActiveRouteOverview?> = _activeRouteOverview

    private fun publishActiveRouteOverview() {
        val route = currentGeometry
        val snapshot = currentSnapshot
        val destination = activeDestination
        if (!_isNavigating.value || route == null || snapshot == null || destination == null ||
            route.routeToken != snapshot.routeToken || route.routeGeneration != snapshot.routeGeneration) {
            _activeRouteOverview.value = null
            return
        }
        val pending = activeWaypoints.drop(nextWaypointIndex).mapIndexed { i, stop ->
            markerPlace(stop, activeStreetStops[nextWaypointIndex + i])
        }
        _activeRouteOverview.value = ActiveRouteOverview(
            route.routeToken, route.routeGeneration, route.points, pending,
            nextWaypointIndex, markerPlace(destination, activeStreetDestination),
            snapshot.totalDistanceM
        )
    }

    private val _activeItineraryDraft = MutableStateFlow<ActiveItineraryDraft?>(null)
    val activeItineraryDraft: StateFlow<ActiveItineraryDraft?> = _activeItineraryDraft
    private val _activeItineraryBusy = MutableStateFlow(false)
    val activeItineraryBusy: StateFlow<Boolean> = _activeItineraryBusy
    private val _activeItineraryError = MutableStateFlow<String?>(null)
    val activeItineraryError: StateFlow<String?> = _activeItineraryError

    private val _smartStops = MutableStateFlow(SmartStopUiState())
    val smartStops: StateFlow<SmartStopUiState> = _smartStops
    private var smartStopJob: Job? = null
    private var smartStopSerial = 0L
    private data class SmartStopCapture(
        val draft: ActiveItineraryDraft?,
        val geometry: MotoBLERouteGeometry?,
        val option: RouteOption?,
        val destination: PlaceSearchResult,
        val pending: List<PlaceSearchResult>,
        val origin: Pair<Double, Double>,
        val originOverride: Pair<Double, Double>?,
        val preferences: RoutePreferences,
        val bearing: Float?,
        val request: SmartStopRequest
    ) {
        val navigating: Boolean get() = draft != null
    }
    private var smartStopCapture: SmartStopCapture? = null

    private fun clearSmartStops() {
        ++smartStopSerial
        smartStopJob?.cancel()
        smartStopJob = null
        smartStopCapture = null
        _smartStops.value = SmartStopUiState()
    }

    private fun smartStopOriginCurrent(origin: Pair<Double, Double>): Boolean {
        val here = currentLocation.value
        return !NavigationFixFreshness.isStaleWithSkewTolerance(hasFirstFix,
            SystemClock.elapsedRealtime() - lastFixElapsedMs) &&
            calculateDistanceMeters(origin.first, origin.second, here.first, here.second) <= 60.0
    }

    private fun smartStopCurrent(c: SmartStopCapture, committingPreview: Boolean = false): Boolean {
        if (_routePreferences.value != c.preferences ||
            (!committingPreview && _isLoading.value) || _isNavigating.value != c.navigating) return false
        val draft = c.draft
        return if (draft != null) {
            _activeItineraryDraft.value == draft && activeItinerary() == draft.base &&
                currentGeometry === c.geometry && !_activeItineraryBusy.value && !rerouteInProgress &&
                smartStopOriginCurrent(c.origin)
        } else {
            _routePreview.value == c.destination && _routeWaypoints.value == c.pending &&
                _routeOptions.value.getOrNull(_selectedRouteIndex.value) === c.option &&
                previewOriginOverride == c.originOverride &&
                (c.originOverride != null || smartStopOriginCurrent(c.origin))
        }
    }

    // Both the reference and the proposal use the same offline actor, origin,
    // departure hint and preferences. Never silently fall back online when
    // accepting a constrained stop.
    private fun offlineSmartRoute(
        context: Context, origin: Pair<Double, Double>, destination: PlaceSearchResult,
        stops: List<PlaceSearchResult>, preferences: RoutePreferences,
        isReroute: Boolean, bearing: Float?
    ): JSONObject {
        fun calculate(strict: Boolean): JSONObject =
            OfflineValhallaRouter.route(context, origin.first, origin.second,
                destination.latitude, destination.longitude, isReroute = isReroute,
                travelBearingDegrees = bearing, preferences = preferences,
                waypoints = stops.map { it.latitude to it.longitude },
                strictBearing = strict,
                streetHints = stops.map { it.photonStreetHint } + destination.photonStreetHint)
                ?: throw IllegalStateException("Percorso offline non disponibile")
        val initial = calculate(false)
        val direction = if (isReroute && bearing != null)
            RerouteDepartureDirection.inspect(initial, origin.first, origin.second, bearing)
            else null
        if (direction?.isOpposite == true && bearing != null) {
            val retry = try { calculate(true) } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            val retryDirection = retry?.let {
                RerouteDepartureDirection.inspect(it, origin.first, origin.second, bearing)
            }
            if (retryDirection != null && RerouteDepartureDirection.preferRetry(direction, retryDirection))
                return requireNotNull(retry)
        }
        return initial
    }

    private fun checkedSmartRoute(
        origin: Pair<Double, Double>, destination: PlaceSearchResult,
        stops: List<PlaceSearchResult>, preferences: RoutePreferences,
        isReroute: Boolean, bearing: Float?
    ): JSONObject {
        val context = appContext ?: navigationMapsContext
            ?: throw IllegalStateException("Contesto Android non disponibile")
        require(OfflineValhallaRouter.hasTiles(context)) { "Serve il grafo Valhalla offline" }
        val checked = try {
            SmartStopBudget.verified(stops,
                calculate = { offlineSmartRoute(context, origin, destination, it, preferences, isReroute, bearing) },
                read = { response, legs -> SmartStopRoute.fromJson(response.getJSONObject("route"), legs) },
                onValidated = { candidate, request ->
                    DiagnosticLog.event("SMART_STOP",
                        "phase=budget_ok index=${candidate.insertAt} extra_m=${candidate.extraDistanceM} " +
                            "extra_s=${candidate.extraSeconds} max_m=${request.maxExtraKm * 1000} " +
                            "max_s=${request.maxExtraMinutes * 60} arrival_m=${candidate.arrivalDistanceM} " +
                            "arrival_s=${candidate.arrivalSeconds}")
                })
        } catch (e: ValhallaAccessMismatch) {
            // Do not substitute an unverified roadside point for a constrained stop.
            throw IllegalStateException("Accesso non verificato per l'itinerario con sosta intelligente: ${e.message}", e)
        }
        DiagnosticLog.event("SMART_STOP", "phase=commit_validated stops=${stops.count { it.smartStopRequest != null }}")
        return checked
    }

    fun cancelSmartStops() = clearSmartStops()

    fun searchSmartStops(request: SmartStopRequest) {
        val required = _c7RequiredStop.value
        if (!com.motogps.android.ai.C7Runtime.satisfied(required,_routeWaypoints.value) && required?.allowsRevision(request) != true) {
            _errorMessage.value = "Rispetta la sosta richiesta da C7 oppure annulla l'anteprima."
            return
        }
        val previous = smartStopCapture?.takeIf {
            it.request.wider() == request && it.request != request && smartStopCurrent(it)
        }?.let { _smartStops.value.result?.candidates?.map { candidate -> candidate.place } }
        clearSmartStops()
        val navigating = _isNavigating.value
        val draft = if (navigating) _activeItineraryDraft.value ?: return else null
        val geometry = if (navigating) currentGeometry ?: return else null
        val option = if (!navigating) _routeOptions.value.getOrNull(_selectedRouteIndex.value) else null
        if (!navigating && option == null) {
            _smartStops.value = SmartStopUiState(error = "Calcola prima un itinerario valido")
            return
        }
        val destination = draft?.destination ?: _routePreview.value ?: return
        val pending = draft?.pending ?: _routeWaypoints.value.toList()
        val originOverride = if (navigating) null else previewOriginOverride
        val context = appContext ?: navigationMapsContext
        if (context == null || !OfflineValhallaRouter.hasTiles(context)) {
            _smartStops.value = SmartStopUiState(error = "Serve il grafo Valhalla offline")
            return
        }
        try {
            request.validate()
            require(draft?.canAdd ?: (pending.size < ValhallaRouteLocations.MAX_STOPS)) {
                "Non ci sono posti liberi per nuove tappe"
            }
            require(draft == null || activeItinerary() == draft.base) { "L'itinerario è cambiato: riapri la modifica" }
            require(!destination.requiresRoadAccess && pending.none { it.requiresRoadAccess }) {
                "Scegli prima accessi stradali validi per tutte le tappe"
            }
        } catch (e: IllegalArgumentException) {
            _smartStops.value = SmartStopUiState(error = e.message)
            return
        }
        val capture = SmartStopCapture(draft, geometry, option, destination, pending,
            originOverride ?: currentLocation.value, originOverride, _routePreferences.value,
            if (navigating && lastGpsSpeedMs >= 3f &&
                SystemClock.elapsedRealtime() - lastReliableGpsBearingMs in 0L..5_000L)
                lastReliableGpsBearing else null, request)
        if (!smartStopCurrent(capture)) {
            _smartStops.value = SmartStopUiState(error = "Attendi un fix GPS valido e la fine del ricalcolo")
            return
        }
        if (required != null && !com.motogps.android.ai.C7Runtime.satisfied(required,_routeWaypoints.value)) _c7RequiredStop.value = request
        val serial = smartStopSerial
        _smartStops.value = SmartStopUiState(loading = true, request = request)
        smartStopJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    SmartStopPlanner.searchAlongRoute(request, destination, pending,
                        previous = previous,
                        corridor = { reference, lo, hi, radius ->
                            StopCorridorSearch.find(context, request.kind, reference, lo, hi, radius)
                        },
                        route = { stops ->
                            val response = offlineSmartRoute(context, capture.origin, destination,
                                stops, capture.preferences, capture.navigating, capture.bearing)
                            SmartStopRoute.fromJson(response.getJSONObject("route"), stops.size + 1)
                        },
                        lookup = { kind, center, radius, reference ->
                            if (kind.tourist.isNotEmpty()) {
                                require(OfflineTouristPlaceSearch.file(context).isFile) {
                                    "Indice Tourist Road DNA non installato"
                                }
                                val points = reference.points.filter {
                                    SmartStopRoute.metres(it, center) <= radius * 1000.0
                                }
                                RoadDnaAnalysis.nearby(context, center.first, center.second, radius,
                                    "smart_stop", kind).mapNotNull { poi ->
                                    TouristStopAccess.resolve(kind, poi, points)
                                }
                            } else {
                                val kinds = when (kind) {
                                    SmartStopKind.FUEL -> listOf("fuel")
                                    SmartStopKind.COFFEE -> listOf("cafe", "bar")
                                    SmartStopKind.FOOD -> listOf("restaurant")
                                    SmartStopKind.HOTEL -> listOf("hotel")
                                    else -> error("Categoria sosta non supportata")
                                }
                                kinds.flatMap { category ->
                                    val found = OfflinePoiCategorySearch.searchExactCategory(context,
                                        category, center.first, center.second,
                                        radiiKm = listOf(radius.toDouble()), limit = 30,
                                        allowedSubtypes = if (kind == SmartStopKind.COFFEE)
                                            setOf("cafe", "bar") else emptySet())
                                    require(found.indexAvailable) { "Indice servizi Photon non installato o non leggibile" }
                                    found.candidates
                                }
                            }
                        })
                }
                if (serial != smartStopSerial) return@launch
                require(smartStopCurrent(capture)) { "Posizione o itinerario cambiati: ripeti la ricerca da fermo" }
                smartStopCapture = capture
                _smartStops.value = SmartStopUiState(result = result, request = request)
                DiagnosticLog.event("SMART_STOP",
                    "phase=ready kind=${request.kind} timing=${request.timing} discovered=${result.discovered} tested=${result.tested} accepted=${result.candidates.size}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (serial == smartStopSerial) {
                    _smartStops.value = SmartStopUiState(error = e.message ?: "Ricerca sosta non riuscita", request = request)
                    DiagnosticLog.event("SMART_STOP", "phase=failed type=${e.javaClass.simpleName}")
                }
            }
        }
    }

    fun selectSmartStop(candidate: SmartStopCandidate) {
        val capture = smartStopCapture ?: return
        val result = _smartStops.value.result ?: return
        val centreOnly = result.centreOnly == candidate
        if (centreOnly) {
            if (capture.navigating || capture.request.anchor == null ||
                _c7RequiredStop.value != capture.request || result.candidates.isNotEmpty()) return
        } else if (candidate !in result.candidates) return
        if (!smartStopCurrent(capture)) {
            clearSmartStops()
            _smartStops.value = SmartStopUiState(error = "La proposta non è più attuale: ripeti la ricerca")
            return
        }
        val place = if (centreOnly) candidate.place else candidate.place.copy(smartStopRequest = capture.request)
        if (capture.navigating) {
            // Keep the request on the draft until its authoritative commit.
            editActiveItinerary { it.add(place, candidate.insertAt) }
            searchWaypoint("")
        } else {
            // Planning accepts the selected proposal only after a new
            // offline check. The previous preview remains visible on failure.
            val pending = capture.pending.toMutableList().apply { add(candidate.insertAt, place) }.toList()
            clearSmartStops()
            val commitSerial = smartStopSerial
            routePreviewJob?.cancel()
            _isLoading.value = true
            routePreviewJob = viewModelScope.launch {
                try {
                    val response = withContext(Dispatchers.IO) {
                        val verified = checkedSmartRoute(capture.origin, capture.destination, pending,
                            capture.preferences, false, null)
                        if (centreOnly) {
                            val checked = SmartStopRoute.fromJson(verified.getJSONObject("route"),pending.size+1)
                            require(SmartStopBudget.centreReached(checked,candidate.insertAt,
                                requireNotNull(capture.request.anchor))) { "Centro non raggiungibile, ripeti la ricerca" }
                        }
                        verified
                    }
                    require(commitSerial == smartStopSerial && smartStopCurrent(capture, committingPreview = true)) {
                        "Posizione o itinerario cambiati: ripeti la ricerca"
                    }
                    require(!centreOnly || _c7RequiredStop.value == capture.request) {
                        "Richiesta di sosta cambiata"
                    }
                    val option = routeOptionFromResponse(capture.destination, response)
                        .copy(aiMaxDurationMin = capture.option?.aiMaxDurationMin)
                    invalidateRoadDna()
                    resetRoutePreviewElevation()
                    _routeAccessIssue.value = null
                    _routePreviewError.value = null
                    _errorMessage.value = null
                    _routeWaypoints.value = pending
                    if (centreOnly) _c7RequiredStop.value = null
                    _routeOptions.value = listOf(option)
                    _selectedRouteIndex.value = 0
                    _routingSource.value = "Valhalla offline"
                    searchWaypoint("")
                    DiagnosticLog.event("SMART_STOP", "phase=planning_applied stops=${pending.size}")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (commitSerial == smartStopSerial)
                        _smartStops.value = SmartStopUiState(error = e.message ?: "Sosta non applicata")
                } finally {
                    // Other preview jobs own their loading state after cancellation.
                    if (commitSerial == smartStopSerial) _isLoading.value = false
                }
            }
        }
    }

    private fun activeItinerary(): ActiveItinerary? {
        if (!_isNavigating.value || _hasArrived.value) return null
        val destination = activeDestination ?: return null
        return ActiveItinerary(navigationSessionId, destination,
            activeWaypoints.take(nextWaypointIndex), activeWaypoints.drop(nextWaypointIndex))
    }

    fun openActiveItinerary() {
        if (_isLoading.value || _activeItineraryBusy.value) return
        val base = activeItinerary() ?: return
        clearSmartStops()
        searchWaypoint("")
        _activeItineraryError.value = null
        _activeItineraryDraft.value = ActiveItineraryDraft(base)
    }

    fun closeActiveItinerary() {
        if (_activeItineraryBusy.value) return
        clearActiveItineraryEditor()
    }

    private fun clearActiveItineraryEditor() {
        clearSmartStops()
        _activeItineraryDraft.value = null
        _activeItineraryBusy.value = false
        _activeItineraryError.value = null
        searchWaypoint("")
    }

    private fun editActiveItinerary(edit: (ActiveItineraryDraft) -> ActiveItineraryDraft) {
        if (_activeItineraryBusy.value) return
        val draft = _activeItineraryDraft.value ?: return
        try {
            require(activeItinerary() == draft.base) { "L'itinerario è cambiato: riapri la modifica" }
            val revised = edit(draft)
            clearSmartStops()
            _activeItineraryDraft.value = revised
            _activeItineraryError.value = null
        } catch (e: IllegalArgumentException) {
            _activeItineraryError.value = e.message
        }
    }

    fun addActiveWaypoint(place: PlaceSearchResult) {
        editActiveItinerary { it.add(place) }
        searchWaypoint("")
    }
    fun removeActiveWaypoint(index: Int) = editActiveItinerary { it.remove(index) }
    fun moveActiveWaypoint(index: Int, direction: Int) = editActiveItinerary { it.move(index, direction) }
    fun replaceActiveDestination(place: PlaceSearchResult) {
        editActiveItinerary { it.replaceDestination(place) }
        searchWaypoint("")
    }

    /** Single routing transaction for manual, future smart-stop and NLU callers.
     *  Never replace the active route on failed/stale calculation. */
    fun applyActiveItinerary() {
        val draft = _activeItineraryDraft.value ?: return
        if (_activeItineraryBusy.value || _isLoading.value || rerouteInProgress) {
            _activeItineraryError.value = "Attendi la conclusione del ricalcolo in corso"
            return
        }
        try {
            draft.validateAgainst(activeItinerary())
            require(!NavigationFixFreshness.isStaleWithSkewTolerance(hasFirstFix,
                SystemClock.elapsedRealtime() - lastFixElapsedMs)) { "Attendi un fix GPS valido" }
        } catch (e: IllegalArgumentException) {
            _activeItineraryError.value = e.message
            return
        }
        clearSmartStops()
        val sessionId = navigationSessionId
        val oldGeometry = currentGeometry
        val preferences = _routePreferences.value
        val requestOrigin = currentLocation.value
        // Keep old route guidance and SpeedPack active while calculating an
        // optional edit. The editor's own busy gate serializes reroutes.
        _activeItineraryBusy.value = true
        _activeItineraryError.value = null
        DiagnosticLog.event("ACTIVE_ITINERARY", "phase=request pending=${draft.pending.size}")
        rerouteJob?.cancel()
        rerouteJob = viewModelScope.launch {
            var committed = false
            try {
                val plan = withContext(Dispatchers.IO) {
                    performRoutingWithGeometry(draft.destination, isReroute = true,
                        pendingOverride = draft.pending, transactionalEdit = true,
                        checkedOrigin = requestOrigin, checkedPreferences = preferences)
                }
                if (sessionId != navigationSessionId) return@launch
                draft.validateAgainst(activeItinerary())
                require(currentGeometry === oldGeometry && _routePreferences.value == preferences) {
                    "Il percorso è cambiato durante il calcolo"
                }
                val (lat, lon) = currentLocation.value
                require(!NavigationFixFreshness.isStaleWithSkewTolerance(hasFirstFix,
                    SystemClock.elapsedRealtime() - lastFixElapsedMs) &&
                    calculateDistanceMeters(requestOrigin.first, requestOrigin.second, lat, lon) <= 60.0) {
                    "Posizione cambiata durante il calcolo: riprova da fermo"
                }
                val geometry = requireNotNull(plan.geometry)
                // Persist the completed prefix and edited future stops before
                // replacing a resumable circular tour. Never convert its return destination.
                if (draft.base.destination.displayArea == "Tour circolare") {
                    val context = appContext ?: navigationMapsContext
                        ?: throw IllegalStateException("Contesto Android non disponibile")
                    val checkpoint = TourSession(draft.destination,
                        draft.revised.map { it.copy(smartStopRequest = null) }, draft.base.completed.size,
                        preferences, lat, lon, System.currentTimeMillis(), paused = false)
                    TourSessionStore.write(context.applicationContext, checkpoint)
                    _pausedTour.value = checkpoint
                    lastTourCheckpointMillis = SystemClock.elapsedRealtime()
                }
                // Main-thread commit, no suspension between authoritative assignments.
                activeDestination = draft.destination
                activeWaypoints = draft.revised.map { it.copy(smartStopRequest = null) }
                nextWaypointIndex = draft.base.completed.size
                _routePreview.value = draft.destination
                _routeWaypoints.value = activeWaypoints
                arrivalDetector.reset()
                updateStreetTargets(plan.streetTargets)
                publishPendingWaypoint()
                waypointNoticeIndex = 0
                waypointNoticeTotal = 0
                waypointNoticeStartedMs = 0L
                currentSnapshot = plan.snapshot
                currentGeometry = geometry
                turnPlan = plan.turnPlan
                lastRoutingProvider = plan.provider
                _routingSource.value = plan.provider
                committed = true
                routeDistanceGuard.reset()
                routeProgressMatcher.reset(geometry.points)
                analyseSpeedPackRoute(geometry)
                routeProgressStallPolicy.onRouteChanged()
                offRouteFixCount = 0
                offRouteFirstFixMs = 0L
                currentSnapshot = updateManeuverAndDistance(lat, lon) ?: plan.snapshot
                rerouteStability.accepted(SystemClock.elapsedRealtime(), lat, lon)
                sendNearbyRouteGeometry(geometry)
                sendNavigationSnapshotWithStops(requireNotNull(currentSnapshot))
                DiagnosticLog.event("ACTIVE_ITINERARY", "phase=success pending=${draft.pending.size}")
                clearActiveItineraryEditor()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (sessionId == navigationSessionId) {
                    if (committed) {
                        clearActiveItineraryEditor()
                        _errorMessage.value = "Itinerario modificato; errore di aggiornamento: ${e.message}"
                    } else {
                        _activeItineraryError.value = e.message ?: "Modifica non riuscita"
                    }
                    DiagnosticLog.event("ACTIVE_ITINERARY",
                        "phase=${if (committed) "publish_error" else "failed"} type=${e.javaClass.simpleName}")
                }
            } finally {
                if (sessionId == navigationSessionId) _activeItineraryBusy.value = false
            }
        }
    }
    // Short-lived display-only notice; does not change route progress or maneuvers.
    private var waypointNoticeIndex = 0
    private var waypointNoticeTotal = 0
    private var waypointNoticeStartedMs = 0L

    fun searchWaypoint(query: String) {
        waypointSearchJob?.cancel()
        _waypointSearchResults.value = emptyList()
        _waypointSearchError.value = null
        if (query.isBlank()) {
            _waypointSearching.value = false
            return
        }
        OfflineCoordinateSearch.parse(query)?.let { place ->
            _waypointSearchResults.value = listOf(place)
            _waypointSearching.value = false
            return
        }
        waypointSearchJob = viewModelScope.launch {
            _waypointSearching.value = true
            try {
                val results = withContext(Dispatchers.IO) {
                    searchPhotonPlaces(query)
                }
                _waypointSearchResults.value = results
                if (results.isEmpty()) _waypointSearchError.value = "Nessun luogo trovato"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _waypointSearchError.value = "Ricerca tappa fallita: ${e.message}"
            } finally {
                _waypointSearching.value = false
            }
        }
    }

    fun addRouteWaypoint(place: PlaceSearchResult) {
        val destination = _routePreview.value ?: return
        if (_isNavigating.value) return
        if (_routeWaypoints.value.size >= ValhallaRouteLocations.MAX_STOPS) {
            _errorMessage.value = "Puoi inserire al massimo 8 tappe"
            return
        }
        fun same(a: PlaceSearchResult, b: PlaceSearchResult): Boolean =
            kotlin.math.abs(a.latitude - b.latitude) < 0.00001 &&
                kotlin.math.abs(a.longitude - b.longitude) < 0.00001
        if (same(destination, place) || _routeWaypoints.value.any { same(it, place) }) {
            _errorMessage.value = "La tappa è già presente nel percorso"
            return
        }
        _routeWaypoints.value = _routeWaypoints.value + place
        DiagnosticLog.event("WAYPOINT_EDIT", "action=add count=${_routeWaypoints.value.size}")
        _waypointSearchResults.value = emptyList()
        _waypointSearchError.value = null
        previewRoute(destination)
    }

    fun removeRouteWaypoint(index: Int) {
        val destination = _routePreview.value ?: return
        if (_isNavigating.value || index !in _routeWaypoints.value.indices) return
        _routeWaypoints.value = _routeWaypoints.value.filterIndexed { i, _ -> i != index }
        DiagnosticLog.event("WAYPOINT_EDIT", "action=remove count=${_routeWaypoints.value.size}")
        previewRoute(destination)
    }

    fun moveRouteWaypoint(index: Int, direction: Int) {
        val destination = _routePreview.value ?: return
        if (_isNavigating.value || direction !in listOf(-1, 1)) return
        val list = _routeWaypoints.value.toMutableList()
        if (index !in list.indices || index + direction !in list.indices) return
        java.util.Collections.swap(list, index, index + direction)
        _routeWaypoints.value = list
        DiagnosticLog.event("WAYPOINT_EDIT", "action=move count=${_routeWaypoints.value.size}")
        previewRoute(destination)
    }


    private val _routePreferences = MutableStateFlow(RoutePreferences())
    private val _defaultRoutePreferences = MutableStateFlow(RoutePreferences())
    val defaultRoutePreferences: StateFlow<RoutePreferences> = _defaultRoutePreferences
    // C7 and saved/resumed tour overrides are in-memory and scoped to the current itinerary.
    private var c7DefaultBeforeTrip: RoutePreferences? = null
    private fun restoreC7Default() {
        c7DefaultBeforeTrip?.let { _routePreferences.value = it }
        c7DefaultBeforeTrip = null
    }
    private fun setTripPreferences(preferences: RoutePreferences) {
        if (c7DefaultBeforeTrip == null) c7DefaultBeforeTrip = _defaultRoutePreferences.value
        _routePreferences.value = preferences
    }
    private fun applyTripPreferences(context: Context, preferences: RoutePreferences, c7: Boolean) {
        if (c7) setTripPreferences(preferences)
        else persistRoutePreferences(context,preferences)
    }
    private val routePreferencesLoadGate = RoutePreferencesLoadGate()
    val routePreferences: StateFlow<RoutePreferences> = _routePreferences
    private var routePreviewJob: Job? = null
    private val previewDurationBudget = PreviewDurationBudget()

    fun loadRoutePreferences(context: Context) = routePreferencesLoadGate.loadOnce {
        val saved = context.applicationContext.getSharedPreferences(
            "moto_route_preferences", Context.MODE_PRIVATE)
        val preferences = RoutePreferencesCodec.readShared(saved)
        _defaultRoutePreferences.value = preferences
        _routePreferences.value = preferences
    }

    fun updateRoutePreferences(context: Context, preferences: RoutePreferences) {
        if (_isNavigating.value || (_isLoading.value && _routePreview.value == null)) return
        if (_routePreview.value == null) restoreC7Default()
        if (_routePreferences.value == preferences &&
            (_routePreview.value != null || _defaultRoutePreferences.value == preferences)) return
        if (c7DefaultBeforeTrip != null) _routePreferences.value = preferences
        else persistRoutePreferences(context, preferences)
        _routePreview.value?.let { previewRoute(it) }
    }

    private fun persistRoutePreferences(context: Context, preferences: RoutePreferences) {
        routePreferencesLoadGate.markInitialized()
        _defaultRoutePreferences.value = preferences
        _routePreferences.value = preferences
        RoutePreferencesCodec.writeShared(context.applicationContext.getSharedPreferences(
            "moto_route_preferences", Context.MODE_PRIVATE), preferences)
    }

    private val _routeOptions = MutableStateFlow<List<RouteOption>>(emptyList())
    val routeOptions: StateFlow<List<RouteOption>> = _routeOptions

    // Elevation is exclusive to the Android planning preview, never navigation.
    private val _routePreviewElevation = MutableStateFlow<RoadDnaElevation?>(null)
    val routePreviewElevation: StateFlow<RoadDnaElevation?> = _routePreviewElevation
    private val _routePreviewElevationLoading = MutableStateFlow(false)
    val routePreviewElevationLoading: StateFlow<Boolean> = _routePreviewElevationLoading
    private var routePreviewElevationJob: Job? = null
    private var routePreviewElevationAttempted: RouteOption? = null

    private fun resetRoutePreviewElevation() {
        routePreviewElevationJob?.cancel()
        routePreviewElevationJob = null
        routePreviewElevationAttempted = null
        _routePreviewElevation.value = null
        _routePreviewElevationLoading.value = false
    }

    /** Only an explicit expansion of the Android preview profile calls /height. */
    fun requestRoutePreviewElevation() {
        if (_isNavigating.value || _isLoading.value || _routePreview.value == null) return
        val option = _routeOptions.value.getOrNull(_selectedRouteIndex.value) ?: return
        val local = RoadDnaTerrainAnalysis.elevation(option.rawRouteJson)
        if (local != null) {
            _routePreviewElevation.value = local
            _routePreviewElevationLoading.value = false
            return
        }
        if (routePreviewElevationAttempted === option) return
        resetRoutePreviewElevation()
        routePreviewElevationAttempted = option
        _routePreviewElevationLoading.value = true
        routePreviewElevationJob = viewModelScope.launch {
            val remote = try {
                withContext(Dispatchers.IO) {
                    OnlineValhallaElevation.fetch(option.rawRouteJson)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("NavigationVM",
                    "Preview /height unavailable: " + e.javaClass.simpleName)
                null
            }
            if (!_isNavigating.value && _routePreview.value != null &&
                routePreviewElevationAttempted === option &&
                _routeOptions.value.getOrNull(_selectedRouteIndex.value) === option) {
                _routePreviewElevation.value = remote
                _routePreviewElevationLoading.value = false
            }
        }
    }
    private val _routePreviewError = MutableStateFlow<String?>(null)
    val routePreviewError: StateFlow<String?> = _routePreviewError
    private val _routeAccessIssue = MutableStateFlow<RouteAccessIssue?>(null)
    val routeAccessIssue: StateFlow<RouteAccessIssue?> = _routeAccessIssue
    private val _routingSource = MutableStateFlow<String?>(null)
    val routingSource: StateFlow<String?> = _routingSource

    private val _selectedRouteIndex = MutableStateFlow(0)
    val selectedRouteIndex: StateFlow<Int> = _selectedRouteIndex
    private val _roadDnaSummary = MutableStateFlow<RoadDnaSummary?>(null)
    val roadDnaSummary: StateFlow<RoadDnaSummary?> = _roadDnaSummary
    private val _roadDnaLoading = MutableStateFlow(false)
    val roadDnaLoading: StateFlow<Boolean> = _roadDnaLoading
    private val _roadDnaError = MutableStateFlow<String?>(null)
    val roadDnaError: StateFlow<String?> = _roadDnaError
    private var roadDnaJob: Job? = null
    private var roadDnaRequestId = 0L
    private var roadDnaCancelSignal: CancellationSignal? = null

    private val _roadDnaOnline = MutableStateFlow<RoadDnaOnlineResult?>(null)
    val roadDnaOnline: StateFlow<RoadDnaOnlineResult?> = _roadDnaOnline
    private val _roadDnaOnlineLoading = MutableStateFlow(false)
    val roadDnaOnlineLoading: StateFlow<Boolean> = _roadDnaOnlineLoading
    private val _roadDnaOnlineError = MutableStateFlow<String?>(null)
    val roadDnaOnlineError: StateFlow<String?> = _roadDnaOnlineError
    /** Center/radius of the last zone request, independent from current GPS. */
    data class RoadDnaZoneFocus(
        val latitude: Double,
        val longitude: Double,
        val radiusKm: Int,
        val categoryId: String
    )
    private val _roadDnaZoneFocus = MutableStateFlow<RoadDnaZoneFocus?>(null)
    val roadDnaZoneFocus: StateFlow<RoadDnaZoneFocus?> = _roadDnaZoneFocus

    private val _roadDnaNearbyCenter = MutableStateFlow<Pair<Double, Double>?>(null)
    val roadDnaNearbyCenter: StateFlow<Pair<Double, Double>?> = _roadDnaNearbyCenter
    private val _roadDnaZoneOffline = MutableStateFlow<List<RoadDnaPoi>>(emptyList())
    val roadDnaZoneOffline: StateFlow<List<RoadDnaPoi>> = _roadDnaZoneOffline
    private val _roadDnaZone = MutableStateFlow<RoadDnaOnlineResult?>(null)
    val roadDnaZone: StateFlow<RoadDnaOnlineResult?> = _roadDnaZone
    private val _roadDnaZoneLoading = MutableStateFlow(false)
    val roadDnaZoneLoading: StateFlow<Boolean> = _roadDnaZoneLoading
    private val _roadDnaZoneError = MutableStateFlow<String?>(null)
    val roadDnaZoneError: StateFlow<String?> = _roadDnaZoneError
    private var roadDnaZoneJob: Job? = null
    private var roadDnaZoneRequest = 0L

    private val _roadDnaAreaAccesses = MutableStateFlow<List<RoadDnaOnlinePoi>>(emptyList())
    val roadDnaAreaAccesses: StateFlow<List<RoadDnaOnlinePoi>> = _roadDnaAreaAccesses
    private val _roadDnaAreaAccessLoading = MutableStateFlow(false)
    val roadDnaAreaAccessLoading: StateFlow<Boolean> = _roadDnaAreaAccessLoading
    private val _roadDnaAreaAccessError = MutableStateFlow<String?>(null)
    val roadDnaAreaAccessError: StateFlow<String?> = _roadDnaAreaAccessError
    private var roadDnaAreaAccessJob: Job? = null
    private var roadDnaAreaAccessRequest = 0L

    private val _roadDnaDetails = MutableStateFlow<String?>(null)
    val roadDnaDetails: StateFlow<String?> = _roadDnaDetails
    private val _roadDnaDetailsLoading = MutableStateFlow(false)
    val roadDnaDetailsLoading: StateFlow<Boolean> = _roadDnaDetailsLoading
    private val _geoapifyConfigured = MutableStateFlow(
        appContext?.let { RoadDnaApiKeys.present(it, "geoapify") } ?: false)
    val geoapifyConfigured: StateFlow<Boolean> = _geoapifyConfigured
    private val _opentripmapConfigured = MutableStateFlow(
        appContext?.let { RoadDnaApiKeys.present(it, "opentripmap") } ?: false)
    val opentripmapConfigured: StateFlow<Boolean> = _opentripmapConfigured
    private val _roadDnaKeyStatus = MutableStateFlow<String?>(null)
    val roadDnaKeyStatus: StateFlow<String?> = _roadDnaKeyStatus
    private val _roadDnaKeyBusy = MutableStateFlow(false)
    val roadDnaKeyBusy: StateFlow<Boolean> = _roadDnaKeyBusy
    private var roadDnaOnlineJob: Job? = null
    private var roadDnaDetailJob: Job? = null
    private var roadDnaKeyJob: Job? = null
    private var roadDnaOnlineRequestId = 0L
    private var roadDnaDetailRequestId = 0L

    private fun refreshKeyStatus(context: Context) {
        _geoapifyConfigured.value = RoadDnaApiKeys.present(context, "geoapify")
        _opentripmapConfigured.value = RoadDnaApiKeys.present(context, "opentripmap")
    }

    fun saveRoadDnaKey(provider: String, value: String) {
        val context = appContext ?: return
        roadDnaKeyJob?.cancel()
        roadDnaKeyJob = viewModelScope.launch {
            _roadDnaKeyBusy.value = true
            _roadDnaKeyStatus.value = null
            try {
                withContext(Dispatchers.IO) { RoadDnaApiKeys.save(context, provider, value) }
                refreshKeyStatus(context)
                _roadDnaKeyStatus.value = "Chiave salvata in modo cifrato sul dispositivo."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _roadDnaKeyStatus.value = "Impossibile salvare la chiave."
            } finally {
                _roadDnaKeyBusy.value = false
            }
        }
    }

    fun deleteRoadDnaKey(provider: String) {
        val context = appContext ?: return
        roadDnaKeyJob?.cancel()
        roadDnaKeyJob = viewModelScope.launch {
            _roadDnaKeyBusy.value = true
            try {
                withContext(Dispatchers.IO) { RoadDnaApiKeys.clear(context, provider) }
                refreshKeyStatus(context)
                _roadDnaKeyStatus.value = "Chiave eliminata."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _roadDnaKeyStatus.value = "Impossibile eliminare la chiave."
            } finally {
                _roadDnaKeyBusy.value = false
            }
        }
    }

    fun testRoadDnaKey(provider: String) {
        val context = appContext ?: return
        roadDnaKeyJob?.cancel()
        roadDnaKeyJob = viewModelScope.launch {
            _roadDnaKeyBusy.value = true
            _roadDnaKeyStatus.value = "Verifica connessione in corso…"
            try {
                withContext(Dispatchers.IO) {
                    val key = RoadDnaApiKeys.read(context, provider)
                        ?: throw IllegalStateException("Chiave assente")
                    RoadDnaOnline.testKey(provider, key)
                }
                _roadDnaKeyStatus.value = "Connessione ${provider} riuscita."
            } catch (e: CancellationException) {
                throw e
            } catch (e: RoadDnaProviderHttpException) {
                // Safe numeric status only: the OpenTripMap URL embeds the key.
                _roadDnaKeyStatus.value = when (e.statusCode) {
                    401, 403 -> "Chiave $provider rifiutata dal servizio (HTTP ${e.statusCode})."
                    429 -> "Limite richieste $provider raggiunto (HTTP 429)."
                    else -> "Servizio $provider: risposta HTTP ${e.statusCode}."
                }
            } catch (_: Exception) {
                // Never surface exception messages or URLs containing API keys.
                _roadDnaKeyStatus.value =
                    "Verifica non riuscita: problema di rete o risposta inattesa del servizio."
            } finally {
                _roadDnaKeyBusy.value = false
            }
        }
    }

    /** Explicit user action: real Valhalla geometry goes online only here. */
    fun searchRoadDnaOnline(categoryId: String = "consigliati") {
        val option = _routeOptions.value.getOrNull(_selectedRouteIndex.value) ?: return
        val context = appContext ?: return
        val geometry = RoadDnaAnalysis.geometry(option.rawRouteJson)
        roadDnaOnlineJob?.cancel()
        roadDnaDetailJob?.cancel()
        roadDnaDetailRequestId++
        val request = ++roadDnaOnlineRequestId
        _roadDnaOnline.value = null
        _roadDnaDetails.value = null
        _roadDnaOnlineError.value = null
        roadDnaOnlineJob = viewModelScope.launch {
            _roadDnaOnlineLoading.value = true
            try {
                val result = withContext(Dispatchers.IO) {
                    RoadDnaOnline.search(context, geometry, categoryId)
                }
                if (request == roadDnaOnlineRequestId &&
                    _routeOptions.value.getOrNull(_selectedRouteIndex.value) === option)
                    _roadDnaOnline.value = result
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (request == roadDnaOnlineRequestId)
                    _roadDnaOnlineError.value =
                        "Ricerca online non riuscita: verifica le chiavi e la connessione."
            } finally {
                if (request == roadDnaOnlineRequestId)
                    _roadDnaOnlineLoading.value = false
            }
        }
    }

    /** Unlike a map-centered search, this uses ONLY a fresh real GPS fix,
     * never the default Rome placeholder or a stale device position.
     */
    fun searchRoadDnaAroundMe(radiusKm: Int, categoryId: String, includeTrip: Boolean = false) {
        val ageMs = SystemClock.elapsedRealtime() - lastFixElapsedMs
        if (!hasFirstFix || lastFixElapsedMs <= 0L || ageMs !in 0L..30000L ||
            !lastFixAccuracyM.isFinite() || lastFixAccuracyM > 100f) {
            _roadDnaNearbyCenter.value = null
            clearRoadDnaZone()
            _roadDnaZoneError.value =
                "Attendi una posizione GPS recente e precisa (entro 30 s, 100 m) " +
                "prima di cercare intorno a te."
            return
        }
        val center = _currentLocation.value
        if (!center.first.isFinite() || !center.second.isFinite() ||
            center.first !in -90.0..90.0 || center.second !in -180.0..180.0) {
            _roadDnaNearbyCenter.value = null
            clearRoadDnaZone()
            _roadDnaZoneError.value = "Coordinate GPS non valide"
            return
        }
        _roadDnaNearbyCenter.value = center
        searchRoadDnaZone(center.first, center.second, radiusKm, categoryId, includeTrip)
    }

    /** Explicit user gesture: search a circle centered on the visible map. */
    fun searchRoadDnaZone(lat: Double, lon: Double, radiusKm: Int,
                          categoryId: String, includeTrip: Boolean = false) {
        val context = appContext ?: return
        if (!lat.isFinite() || !lon.isFinite() ||
            lat !in -90.0..90.0 || lon !in -180.0..180.0 ||
            radiusKm !in 1..20) {
            _roadDnaZoneError.value = "Centro o raggio della zona non validi"
            return
        }
        roadDnaZoneJob?.cancel()
        val request = ++roadDnaZoneRequest
        _roadDnaZoneFocus.value = RoadDnaZoneFocus(lat, lon, radiusKm, categoryId)
        _roadDnaZone.value = null
        _roadDnaZoneOffline.value = emptyList()
        _roadDnaZoneError.value = null
        clearRoadDnaAreaAccesses()
        roadDnaZoneJob = viewModelScope.launch {
            _roadDnaZoneLoading.value = true
            // Offline SQLite is authoritative for MotoPack tourist and service POIs.
            // Publish local results before the optional online request.
            try {
                val nearby = withContext(Dispatchers.IO) {
                    RoadDnaAnalysis.nearby(context, lat, lon, radiusKm, categoryId)
                }
                if (request == roadDnaZoneRequest) _roadDnaZoneOffline.value = nearby
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (request == roadDnaZoneRequest)
                    _roadDnaZoneError.value =
                        if (RoadDnaServiceSearch.categories(categoryId).isNotEmpty())
                            "Indice servizi Photon offline assente o non leggibile."
                        else "Indice turistico offline non leggibile."
            }
            fun noteZoneError(message: String) {
                if (request != roadDnaZoneRequest) return
                _roadDnaZoneError.value = listOfNotNull(_roadDnaZoneError.value, message)
                    .joinToString(" ")
            }
            try {
                // In airplane mode / with mobile data disabled do not wait
                // for Geoapify's connect and read timeouts.
                val internetAvailable = runCatching {
                    val cm = context.getSystemService(ConnectivityManager::class.java)
                    val network = cm?.activeNetwork
                    network != null && cm.getNetworkCapabilities(network)
                        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                }.getOrDefault(true)
                try {
                    if (internetAvailable && RoadDnaCategories.get(categoryId).geo.isNotEmpty() &&
                        RoadDnaApiKeys.present(context, "geoapify")) {
                        val result = withContext(Dispatchers.IO) {
                            RoadDnaOnline.searchZone(context, lat, lon, radiusKm, categoryId)
                        }
                        if (request == roadDnaZoneRequest) {
                            _roadDnaZone.value = if (RoadDnaServiceSearch.categories(categoryId).isNotEmpty())
                                result.copy(places = RoadDnaServiceSearch.additionalOnline(
                                    _roadDnaZoneOffline.value, result.places, lat, lon, radiusKm))
                            else result
                        }
                    } else if (categoryId == "divertimenti") {
                        noteZoneError("Divertimenti: categoria disponibile solo online con Geoapify.")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RoadDnaProviderHttpException) {
                    noteZoneError(when (e.statusCode) {
                        401, 403 -> "Chiave Geoapify non valida o accesso negato"
                        429 -> "Limite richieste Geoapify raggiunto"
                        else -> "Geoapify non disponibile (HTTP ${e.statusCode})"
                    })
                } catch (e: Exception) {
                    noteZoneError("Geoapify non disponibile; eventuali luoghi offline restano visibili.")
                }
                if (internetAvailable && includeTrip && RoadDnaCategories.usesOpenTripMap(categoryId) &&
                    RoadDnaApiKeys.present(context, "opentripmap")) {
                    try {
                        val extra = withContext(Dispatchers.IO) {
                            RoadDnaOnline.tripZone(context, lat, lon, radiusKm, categoryId)
                        }
                        if (request == roadDnaZoneRequest)
                            _roadDnaZone.value = RoadDnaOnline.mergeZone(_roadDnaZone.value, extra, categoryId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        noteZoneError("OpenTripMap indisponibile. Gli altri risultati restano visibili.")
                    }
                }
            } finally {
                if (request == roadDnaZoneRequest)
                    _roadDnaZoneLoading.value = false
            }
        }
    }

    fun clearRoadDnaZone() {
        ++roadDnaZoneRequest
        roadDnaZoneJob?.cancel()
        _roadDnaZoneFocus.value = null
        _roadDnaZone.value = null
        _roadDnaZoneOffline.value = emptyList()
        _roadDnaZoneError.value = null
        _roadDnaZoneLoading.value = false
    }

    fun searchRoadDnaAreaAccesses(poi: RoadDnaPoi) {
        val context = appContext ?: return
        roadDnaAreaAccessJob?.cancel()
        val request = ++roadDnaAreaAccessRequest
        _roadDnaAreaAccesses.value = emptyList()
        _roadDnaAreaAccessError.value = null
        if (poi.exactLocation || !poi.latitude.isFinite() ||
            !poi.longitude.isFinite() || poi.latitude !in -90.0..90.0 ||
            poi.longitude !in -180.0..180.0) {
            _roadDnaAreaAccessError.value = "Posizione area non valida"
            _roadDnaAreaAccessLoading.value = false
            return
        }
        roadDnaAreaAccessJob = viewModelScope.launch {
            _roadDnaAreaAccessLoading.value = true
            try {
                val accesses = withContext(Dispatchers.IO) {
                    RoadDnaOnline.findAreaAccesses(context, poi.latitude, poi.longitude)
                }
                if (request == roadDnaAreaAccessRequest) {
                    _roadDnaAreaAccesses.value = accesses
                    if (accesses.isEmpty()) {
                        _roadDnaAreaAccessError.value =
                            "Nessun parcheggio o punto informazioni trovato nei 2,5 km " +
                            "dal punto rappresentativo dell'area."
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RoadDnaProviderHttpException) {
                if (request == roadDnaAreaAccessRequest) {
                    _roadDnaAreaAccessError.value = when (e.statusCode) {
                        401, 403 -> "Chiave Geoapify non valida o accesso negato"
                        429 -> "Limite richieste Geoapify raggiunto"
                        else -> "Geoapify non disponibile (HTTP ${e.statusCode})"
                    }
                }
            } catch (e: Exception) {
                if (request == roadDnaAreaAccessRequest) {
                    _roadDnaAreaAccessError.value = "Ricerca accessi non disponibile: " +
                        (e.message ?: "problema di rete")
                }
            } finally {
                if (request == roadDnaAreaAccessRequest)
                    _roadDnaAreaAccessLoading.value = false
            }
        }
    }

    fun clearRoadDnaAreaAccesses() {
        roadDnaAreaAccessRequest++
        roadDnaAreaAccessJob?.cancel()
        _roadDnaAreaAccesses.value = emptyList()
        _roadDnaAreaAccessError.value = null
        _roadDnaAreaAccessLoading.value = false
    }

    fun loadRoadDnaDetails(place: RoadDnaOnlinePoi) {
        val context = appContext ?: return
        val request = roadDnaOnlineRequestId
        val selected = ++roadDnaDetailRequestId
        roadDnaDetailJob?.cancel()
        // Clear the previous POI immediately, before the detail dialog composes.
        _roadDnaDetails.value = null
        _roadDnaDetailsLoading.value = true
        roadDnaDetailJob = viewModelScope.launch {
            try {
                val detail = withContext(Dispatchers.IO) {
                    RoadDnaOnline.detailsForPoi(context, place)
                }
                if (request == roadDnaOnlineRequestId && selected == roadDnaDetailRequestId)
                    _roadDnaDetails.value = detail
            } catch (e: CancellationException) {
                throw e
            } catch (e: RoadDnaProviderHttpException) {
                if (request == roadDnaOnlineRequestId && selected == roadDnaDetailRequestId)
                    _roadDnaDetails.value = when (e.statusCode) {
                        401, 403 -> "${place.source} ha rifiutato la richiesta (HTTP ${e.statusCode})."
                        404 -> "Questa scheda ${place.source} non è disponibile (HTTP 404)."
                        429 -> "Limite richieste ${place.source} raggiunto (HTTP 429)."
                        else -> "Dettagli ${place.source} non disponibili (HTTP ${e.statusCode})."
                    }
            } catch (_: Exception) {
                if (request == roadDnaOnlineRequestId && selected == roadDnaDetailRequestId)
                    _roadDnaDetails.value = "Dettagli ${place.source} non disponibili: errore di rete o risposta inattesa."
            } finally {
                if (request == roadDnaOnlineRequestId && selected == roadDnaDetailRequestId)
                    _roadDnaDetailsLoading.value = false
            }
        }
    }

    /** Road DNA is optional and never alters routing, BLE, or ESP32 scene. */
    fun analyzeSelectedRoadDna() {
        val option = _routeOptions.value.getOrNull(_selectedRouteIndex.value) ?: return
        val context = appContext ?: return
        invalidateRoadDna()
        val request = roadDnaRequestId
        val signal = CancellationSignal()
        roadDnaCancelSignal = signal
        roadDnaJob = viewModelScope.launch {
            _roadDnaLoading.value = true
            try {
                val report = withContext(Dispatchers.IO) {
                    RoadDnaAnalysis.analyze(context, option, signal)
                }
                val stillSelected = {
                    roadDnaRequestId == request &&
                        _routeOptions.value.getOrNull(_selectedRouteIndex.value) === option
                }
                if (stillSelected()) {
                    // Tourist places and curvature are independent from the
                    // optional altitude profile in Android's route preview.
                    _roadDnaSummary.value = report
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (roadDnaRequestId == request) {
                    _roadDnaError.value = "Road DNA: " +
                        (e.message ?: "impossibile analizzare l'itinerario")
                }
            } finally {
                if (roadDnaRequestId == request) {
                    _roadDnaLoading.value = false
                    roadDnaCancelSignal = null
                }
            }
        }
    }

    private fun invalidateRoadDna() {
        clearSpeedPackPreview()
        clearRoadDnaZone()
        clearRoadDnaAreaAccesses()
        roadDnaOnlineRequestId++
        roadDnaDetailRequestId++
        roadDnaOnlineJob?.cancel()
        roadDnaDetailJob?.cancel()
        _roadDnaOnline.value = null
        _roadDnaOnlineError.value = null
        _roadDnaOnlineLoading.value = false
        _roadDnaDetails.value = null
        _roadDnaDetailsLoading.value = false
        roadDnaRequestId++
        roadDnaCancelSignal?.cancel()
        roadDnaCancelSignal = null
        roadDnaJob?.cancel()
        _roadDnaSummary.value = null
        _roadDnaError.value = null
        _roadDnaLoading.value = false
    }

    private val _isNavigating = MutableStateFlow(false)
    val isNavigating: StateFlow<Boolean> = _isNavigating

    private val _hasArrived = MutableStateFlow(false)
    val hasArrived: StateFlow<Boolean> = _hasArrived
    private val arrivalDetector = RouteArrivalDetector()

    private val _currentDevicePage = MutableStateFlow(0)
    val currentDevicePage: StateFlow<Int> = _currentDevicePage

    private val _savedMaps = MutableStateFlow<List<SavedMapInfo>>(emptyList())
    val savedMaps: StateFlow<List<SavedMapInfo>> = _savedMaps

    private val _downloadProgress = MutableStateFlow(0f)
    val downloadProgress: StateFlow<Float> = _downloadProgress

    private val _downloadStatus = MutableStateFlow<String?>(null)
    val downloadStatus: StateFlow<String?> = _downloadStatus

    private val mapMutation = MapMutationGate()
    private val _isDownloadingMap = mapMutation.busy
    val isDownloadingMap: StateFlow<Boolean> = _isDownloadingMap
    private val _elevationInstalledBytes = MutableStateFlow(0L)
    val elevationInstalledBytes: StateFlow<Long> = _elevationInstalledBytes
    private val _photonInstalledBytes = MutableStateFlow(0L)
    val photonInstalledBytes: StateFlow<Long> = _photonInstalledBytes
    private val _speedPackDiagnostic = MutableStateFlow(false)
    val speedPackDiagnostic: StateFlow<Boolean> = _speedPackDiagnostic
    private val _speedPackDiagnosticStatus = MutableStateFlow("Analisi disattivata")
    val speedPackDiagnosticStatus: StateFlow<String> = _speedPackDiagnosticStatus
    private var speedPackAnalysisJob: Job? = null
    private var speedPackLocalRoute: SpeedPackLocalRoute? = null
    private var speedPackContextAnchor: Double? = null
    private var speedPackRetryAfterMs = 0L
    private var speedPackAlerts = emptyList<SpeedPackAlertSelection.Alert>()
    private data class DeviceSpeedAlert(val chainage: Double,val point: GeoPointE6)
    private var deviceSpeedAlerts = emptyList<DeviceSpeedAlert>()
    private val _speedPackDeviceEnabled = MutableStateFlow(false)
    val speedPackDeviceEnabled: StateFlow<Boolean> = _speedPackDeviceEnabled
    private var lastSpeedAlertSent: MotoBLESpeedAlert? = null
    private var lastSpeedAlertSession = 0L
    private var lastSpeedAlertSentMs = 0L

    fun setSpeedPackDeviceEnabled(context: Context, enabled: Boolean) {
        _speedPackDeviceEnabled.value = enabled && _speedPackDiagnostic.value
        context.applicationContext.getSharedPreferences("moto_speedpack",Context.MODE_PRIVATE)
            .edit().putBoolean("device_alerts_italy",_speedPackDeviceEnabled.value).apply()
        if (!_speedPackDeviceEnabled.value) clearDeviceSpeedAlert()
    }

    private fun clearDeviceSpeedAlert() {
        val session = bleManager.getCurrentSessionId()
        val clear = MotoBLESpeedAlert(0L,0L)
        if (bleManager.sendSpeedAlert(clear)) {
            lastSpeedAlertSent = clear
            lastSpeedAlertSession = session
            lastSpeedAlertSentMs = SystemClock.elapsedRealtime()
        }
    }

    private fun currentSpeedAlert(snapshot: MotoBLENavigationSnapshot): MotoBLESpeedAlert {
        val route = currentGeometry
        val progress = routeProgressMatcher.matchedProgressMeters()
        val active = if (_speedPackDiagnostic.value && _speedPackDeviceEnabled.value &&
            _isNavigating.value && !_hasArrived.value && !rerouteInProgress &&
            offRouteFixCount == 0 && snapshot.stateName == "navigating" &&
            snapshot.hasFix && !snapshot.gnssStale && !snapshot.offRoute &&
            !snapshot.routeRequestInFlight && route != null &&
            route.routeToken == snapshot.routeToken && route.routeGeneration == snapshot.routeGeneration &&
            progress != null && progress.isFinite())
            deviceSpeedAlerts.firstOrNull { it.chainage-progress in 0.0..550.0 }
        else null
        return if (active == null) MotoBLESpeedAlert(0L,0L) else
            MotoBLESpeedAlert(snapshot.routeToken,snapshot.routeGeneration,
                (active.chainage-requireNotNull(progress)).roundToInt().coerceIn(0,550),active.point)
    }

    private fun sendDeviceSpeedAlert(message: MotoBLESpeedAlert) {
        val session = bleManager.getCurrentSessionId()
        val now = SystemClock.elapsedRealtime()
        val previous = lastSpeedAlertSent
        val changed = previous == null || previous.point != message.point ||
            previous.routeToken != message.routeToken || previous.routeGeneration != message.routeGeneration ||
            session != lastSpeedAlertSession
        if (!changed && (message.point == null || now-lastSpeedAlertSentMs < 750L)) return
        if (bleManager.sendSpeedAlert(message)) {
            lastSpeedAlertSent = message
            lastSpeedAlertSession = session
            lastSpeedAlertSentMs = now
            if (changed) DiagnosticLog.event("SPEEDPACK_SEND",
                "active=${message.point != null} token=${message.routeToken} generation=${message.routeGeneration}")
        }
    }
    private var lastSpeedPackNextKey: String? = null
    private val _speedPackPreview = MutableStateFlow(SpeedPackPreviewState())
    val speedPackPreview: StateFlow<SpeedPackPreviewState> = _speedPackPreview
    private var speedPackPreviewJob: Job? = null
    private var speedPackPreviewSerial = 0L

    private fun clearSpeedPackPreview() {
        ++speedPackPreviewSerial
        speedPackPreviewJob?.cancel()
        speedPackPreviewJob = null
        _speedPackPreview.value = SpeedPackPreviewState()
    }

    fun analyzeSelectedSpeedPack() {
        clearSpeedPackPreview()
        if (!_speedPackDiagnostic.value || _isNavigating.value || _isLoading.value ||
            _isDownloadingMap.value || _valhallaImporting.value || _photonImporting.value) return
        val option = _routeOptions.value.getOrNull(_selectedRouteIndex.value) ?: return
        val app = appContext ?: navigationMapsContext ?: return
        val serial = speedPackPreviewSerial
        val preferences = _routePreferences.value
        val provider = option.rawRouteJson.optString("provider", "")
        _speedPackPreview.value = SpeedPackPreviewState(loading = true)
        speedPackPreviewJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val route = RoadDnaAnalysis.geometry(option.rawRouteJson).map {
                        SpeedPackRouteMatcher.Point(it.first,it.second)
                    }
                    SpeedPackRouteAnalysis.analyze(app,route,provider,preferences, includeRawPreview = true)
                }
                if (serial != speedPackPreviewSerial || !_speedPackDiagnostic.value ||
                    _isNavigating.value || _routeOptions.value.getOrNull(_selectedRouteIndex.value) !== option) return@launch
                val report = result.preview(option.id, provider == "valhalla-local")
                _speedPackPreview.value = SpeedPackPreviewState(report = report)
                DiagnosticLog.event("SPEEDPACK_PREVIEW", "candidate_passages=${report.markers.size} " +
                    "way_confirmed=${report.coincident} way_different=${report.different} " +
                    "way_unverified=${report.unverified} nearby_only=${report.nearbyOnly} " +
                    "raw_scanned=${report.rawScanned} raw_within_500m=${report.rawWithinCorridor} trace_requests=${report.traceRequests} " +
                    "alert_plan=${report.alertCount} merged_pairs=${report.mergedPairs}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (serial == speedPackPreviewSerial) {
                    _speedPackPreview.value = SpeedPackPreviewState(error = "Analisi SpeedPack non disponibile")
                    DiagnosticLog.event("SPEEDPACK_PREVIEW_ERROR", e.javaClass.simpleName)
                }
            } finally {
                if (serial == speedPackPreviewSerial && _speedPackPreview.value.loading)
                    _speedPackPreview.value = SpeedPackPreviewState()
            }
        }
    }
    private var speedPackAnalysisSerial = 0L

    fun loadSpeedPackDiagnostic(context: Context) {
        _speedPackDiagnostic.value = context.applicationContext.getSharedPreferences(
            "moto_speedpack", Context.MODE_PRIVATE).getBoolean("diagnostic", false)
        _speedPackDeviceEnabled.value = _speedPackDiagnostic.value && context.applicationContext.getSharedPreferences(
            "moto_speedpack",Context.MODE_PRIVATE).getBoolean("device_alerts_italy",false)
        _speedPackDiagnosticStatus.value = if (_speedPackDiagnostic.value)
            "In attesa di un percorso" else "Analisi disattivata"
    }

    fun setSpeedPackDiagnostic(context: Context, enabled: Boolean) {
        _speedPackDiagnostic.value = enabled
        if (!enabled) {
            clearSpeedPackPreview()
            setSpeedPackDeviceEnabled(context,false)
        }
        context.applicationContext.getSharedPreferences("moto_speedpack", Context.MODE_PRIVATE)
            .edit().putBoolean("diagnostic", enabled).apply()
        analyseSpeedPackRoute(if (enabled && _isNavigating.value && !_hasArrived.value)
            currentGeometry else null)
    }

    private fun analyseSpeedPackRoute(geometry: MotoBLERouteGeometry?) {
        ++speedPackAnalysisSerial
        speedPackAnalysisJob?.cancel()
        speedPackAnalysisJob = null
        speedPackLocalRoute = null
        speedPackContextAnchor = null
        speedPackRetryAfterMs = 0L
        speedPackAlerts = emptyList()
        deviceSpeedAlerts = emptyList()
        clearDeviceSpeedAlert()
        lastSpeedPackNextKey = null
        _speedPackDiagnosticStatus.value = when {
            !_speedPackDiagnostic.value -> "Analisi disattivata"
            geometry == null || geometry.points.size < 2 -> "In attesa di un percorso"
            lastRoutingProvider != "valhalla-local" -> "Avvisi disponibili solo con Valhalla offline"
            else -> "In attesa del contesto locale"
        }
        DiagnosticLog.event("SPEEDPACK_CONTEXT_RESET",
            "token=${geometry?.routeToken ?: 0L} generation=${geometry?.routeGeneration ?: 0L} provider=${lastRoutingProvider.orEmpty()}")
    }

    /** Called from the existing navigation loop after matching the current fix.
     * No work on the BLE/UI thread except publishing the immutable results. */
    private fun refreshSpeedPackContext(snapshot: MotoBLENavigationSnapshot) {
        if (!_speedPackDiagnostic.value || !_isNavigating.value || _hasArrived.value ||
            lastRoutingProvider != "valhalla-local" || rerouteInProgress || offRouteFixCount != 0 ||
            !snapshot.hasFix || snapshot.gnssStale || snapshot.offRoute ||
            snapshot.routeRequestInFlight || speedPackAnalysisJob?.isActive == true) return
        val geometry = currentGeometry ?: return
        if (geometry.points.size < 2 || geometry.routeToken != snapshot.routeToken ||
            geometry.routeGeneration != snapshot.routeGeneration) return
        val progress = routeProgressMatcher.matchedProgressMeters() ?: return
        if (!progress.isFinite() || progress < 0.0) return
        val now = SystemClock.elapsedRealtime()
        if (now < speedPackRetryAfterMs) return
        val previous = speedPackContextAnchor
        if (previous != null && kotlin.math.abs(progress-previous) < SpeedPackLocalRoute.REFRESH_METERS)
            return
        val app = appContext ?: navigationMapsContext ?: return
        val preferences = _routePreferences.value
        val serial = ++speedPackAnalysisSerial
        val existing = speedPackLocalRoute
        speedPackContextAnchor = progress
        _speedPackDiagnosticStatus.value = "Analisi contesto locale in corso"
        fun current() = serial == speedPackAnalysisSerial && _speedPackDiagnostic.value &&
            _isNavigating.value && !_hasArrived.value && currentGeometry === geometry
        speedPackAnalysisJob = viewModelScope.launch {
            val started = SystemClock.elapsedRealtime()
            try {
                val (local,plan) = withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext()[Job]
                    val check: () -> Unit = { job?.ensureActive() }
                    val route = existing ?: SpeedPackLocalRoute(geometry.points.map {
                        SpeedPackRouteMatcher.Point(it.latitudeE6/1e6,it.longitudeE6/1e6)
                    })
                    val data = SpeedPackIndex.localData(app,check)
                    route to route.prepare(data,progress,check)
                }
                if (!current()) return@launch
                speedPackLocalRoute = local
                suspend fun verify(immediate: Boolean) = withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext()[Job]
                    val check: () -> Unit = { job?.ensureActive() }
                    local.verify(plan,immediate,check) { points ->
                        OfflineValhallaRouter.traceWayAttributes(app,
                            points.map { it.lat to it.lon },preferences)
                    }
                }
                fun publish(result: SpeedPackLocalRoute.Verified, phase: String) {
                    if (!current()) return
                    val projected = result.deviceAlerts.mapNotNull { alert ->
                        SpeedPackRouteMatcher.routePoint(local.points,alert.match)?.let {
                            DeviceSpeedAlert(alert.chainage,GeoPointE6(
                                (it.lat*1e6).roundToInt(),(it.lon*1e6).roundToInt()))
                        }
                    }
                    // Do not discard already verified future alerts on the same
                    // geometry while publishing the imminent partial result.
                    val boundary = plan.anchor+SpeedPackLocalRoute.IMMEDIATE_METERS
                    speedPackAlerts = if (phase == "near")
                        (result.alerts+speedPackAlerts.filter { it.chainage > boundary }).sortedBy { it.chainage }
                    else result.alerts
                    deviceSpeedAlerts = if (phase == "near")
                        (projected+deviceSpeedAlerts.filter { it.chainage > boundary }).sortedBy { it.chainage }
                    else projected
                    _speedPackDiagnosticStatus.value = "${deviceSpeedAlerts.size} avvisi locali con admin IT"
                    DiagnosticLog.event("SPEEDPACK_CONTEXT",
                        "phase=$phase token=${geometry.routeToken} generation=${geometry.routeGeneration} " +
                        "anchor_m=${plan.anchor.toInt()} local_spots=${plan.localSpots} raw_matches=${plan.rawMatches} " +
                        "candidates=${result.candidates} way_confirmed=${result.verification.confirmed} " +
                        "way_unverified=${result.verification.unverified} trace_requests=${result.verification.requests} " +
                        "native_calls=${result.nativeCalls} device_it=${projected.size} elapsed_ms=${SystemClock.elapsedRealtime()-started}")
                }
                val near = verify(true)
                if (!current()) return@launch
                publish(near,"near")
                if (near.candidates < plan.candidates.size) {
                    val full = verify(false)
                    if (!current()) return@launch
                    // Full verification has its own budget. Preserve any
                    // positively verified imminent alerts from the first pass.
                    val boundary = plan.anchor+SpeedPackLocalRoute.IMMEDIATE_METERS
                    publish(full.copy(
                        alerts=(near.alerts+full.alerts.filter { it.chainage > boundary }).sortedBy { it.chainage },
                        deviceAlerts=(near.deviceAlerts+full.deviceAlerts.filter { it.chainage > boundary }).sortedBy { it.chainage }
                    ),"full")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current()) {
                    speedPackContextAnchor = null
                    speedPackRetryAfterMs = SystemClock.elapsedRealtime()+5000L
                    _speedPackDiagnosticStatus.value = "Contesto SpeedPack non disponibile"
                    DiagnosticLog.event("SPEEDPACK_ERROR", e.javaClass.simpleName)
                }
            } finally {
                if (serial == speedPackAnalysisSerial) speedPackAnalysisJob = null
            }
        }
    }

    private val _speedPackBytes = MutableStateFlow(0L)
    val speedPackBytes: StateFlow<Long> = _speedPackBytes
    private val _roadIndexBytes = MutableStateFlow(0L)
    val roadIndexBytes: StateFlow<Long> = _roadIndexBytes
    private val _roadDnaInstalledBytes = MutableStateFlow(0L)
    val roadDnaInstalledBytes: StateFlow<Long> = _roadDnaInstalledBytes
    private val _photonImporting = MutableStateFlow(false)
    val photonImporting: StateFlow<Boolean> = _photonImporting
    private val _photonStatus = MutableStateFlow<String?>(null)
    val photonStatus: StateFlow<String?> = _photonStatus

    private val _valhallaInstalledBytes = MutableStateFlow(0L)
    val valhallaInstalledBytes: StateFlow<Long> = _valhallaInstalledBytes
    private val _valhallaImporting = MutableStateFlow(false)
    val valhallaImporting: StateFlow<Boolean> = _valhallaImporting
    private val _valhallaStatus = MutableStateFlow<String?>(null)
    val valhallaStatus: StateFlow<String?> = _valhallaStatus
    private val valhallaCancel = AtomicBoolean(false)
    private var valhallaJob: Job? = null

    private var currentHeadingCentiDeg: Int = 0
    private var currentSpeedDeciKph: Int = 0
    private var prevLat: Double? = null
    private var prevLon: Double? = null
    private var isCompassSensorActive: Boolean = false
    private var telemetryJob: Job? = null
    @Volatile private var aiBleConfirmationText: String? = null
    @Volatile private var aiBleConfirmationUntilMs: Long = 0L

    private var navigationJob: Job? = null
    private var rerouteJob: Job? = null
    @Volatile private var navigationSessionId: Long = 0L
    @Volatile private var cachedMapRepo: HybridMapRepository? = null

    private fun buildAiPlanningConfirmationSnapshot(confirmationText: String): MotoBLENavigationSnapshot =
        MotoBLENavigationSnapshot(
            stateName = "planning",
            networkName = "online",
            displayPageName = "navigation",
            maneuverName = "none",
            trafficName = "none",
            hasDestination = true,
            hasFix = hasFirstFix,
            gnssStale = false,
            offRoute = false,
            routeRequestInFlight = true,
            trafficRequestInFlight = false,
            routeToken = 0L,
            routeGeneration = 0L,
            maneuverID = 0L,
            distanceToManeuverM = 0L,
            remainingDistanceM = 0L,
            remainingDurationS = 0L,
            routeProgressM = 0L,
            totalDistanceM = 0L,
            speedDeciKPH = currentSpeedDeciKph,
            speedLimitKPH = lastSpeedLimitKph,
            headingCentiDegrees = currentHeadingCentiDeg,
            accuracyDecimeters = 50,
            crossTrackDecimeters = 0,
            roundaboutExit = 0,
            instructionText = confirmationText
        )

    private fun sendAiBriefBleConfirmation(label: String) {
        val clean = label.trim().take(64)
        if (clean.isEmpty()) return
        aiBleConfirmationText = clean
        aiBleConfirmationUntilMs = SystemClock.elapsedRealtime() + 2_500L
        DiagnosticLog.event("AI_BLE_CONFIRM", "text=$clean")
        if (!NavigationReconnectPolicy.isReady(_connectionState.value)) return
        bleManager.sendNavigationSnapshot(buildAiPlanningConfirmationSnapshot(clean))
    }

    // A bit in the existing 16-bit navigation flags tells the device whether
    // any intermediate stop remains. It is independent of the visible BLE
    // geometry window, so the circular >> button is available even kilometres
    // before a stop. Final destination is never skippable.
    private fun sendNavigationSnapshotWithStops(snapshot: MotoBLENavigationSnapshot) {
        val hasPendingStops = _isNavigating.value && !_hasArrived.value &&
            activeWaypoints.size > nextWaypointIndex
        val alert = currentSpeedAlert(snapshot)
        publishLocalRenderFrame(snapshot, alert)
        bleManager.sendNavigationSnapshot(
            snapshot.copy(hasPendingWaypoints = hasPendingStops))
        sendDeviceSpeedAlert(alert)
        bleManager.offerRenderShadow(_localRenderFrame.value,alert)
    }

    // Android scene is independent of the GATT connection and BLE geometry budgets.
    private val _localRenderFrame = MutableStateFlow<LocalRenderFrame?>(null)
    val localRenderFrame: StateFlow<LocalRenderFrame?> = _localRenderFrame
    // A separate local-only feed: legacy idle BLE telemetry must never
    // overwrite a free-map frame or send an unsupported free state to ESP32.
    private val _freeNavigation = MutableStateFlow(false)
    val freeNavigation: StateFlow<Boolean> = _freeNavigation
    private val _freeRenderFrame = MutableStateFlow<LocalRenderFrame?>(null)
    val freeRenderFrame: StateFlow<LocalRenderFrame?> = _freeRenderFrame
    private var freeMapJob: Job? = null
    private var freeCameraJob: Job? = null
    private var freeCameraResult = FreeMapSpeedPack.Result()
    private var freeCameraResultFix = 0L
    private var freeCameraResultOrigin: Pair<Double,Double>? = null
    private var freeCameraResultHeading: Double? = null
    private var freeCameraAttemptMs = 0L
    private var freeCameraMatcher = FreeMapSpeedPack()
    private var freeCameraLogMs = 0L
    private var freeCameraDisplaySignature = ""

    private fun clearFreeCameras() {
        freeCameraJob?.cancel()
        freeCameraJob=null
        freeCameraResult=FreeMapSpeedPack.Result()
        freeCameraResultFix=0L
        freeCameraResultOrigin=null
        freeCameraResultHeading=null
        freeCameraAttemptMs=0L
        freeCameraMatcher=FreeMapSpeedPack()
        freeCameraLogMs=0L
        freeCameraDisplaySignature=""
    }
    private var freeMapForeground = false
    private var freeMapContext: Context? = null

    fun startFreeNavigation(context: Context) {
        if (_freeNavigation.value || componentImportBlocked()) return
        freeMapContext=context.applicationContext
        clearFreeCameras()
        resetAndroidRoadContext()
        _freeNavigation.value=true
        DiagnosticLog.event("ANDROID_FREE_MAP","start")
        resumeFreeMap()
    }

    fun setFreeMapForeground(visible: Boolean) {
        freeMapForeground=visible
        if(visible) resumeFreeMap()
        else {
            freeMapJob?.cancel()
            freeMapJob=null
            if(_freeNavigation.value) {
                clearFreeCameras()
                resetAndroidRoadContext()
                _freeRenderFrame.value=null
            }
        }
    }

    fun stopFreeNavigation() {
        if(!_freeNavigation.value) return
        _freeNavigation.value=false
        freeMapJob?.cancel()
        freeMapJob=null
        freeMapContext=null
        clearFreeCameras()
        resetAndroidRoadContext()
        _freeRenderFrame.value=null
        DiagnosticLog.event("ANDROID_FREE_MAP","stop")
    }

    private fun resumeFreeMap() {
        val context=freeMapContext ?: return
        if(!_freeNavigation.value || !freeMapForeground || freeMapJob?.isActive==true) return
        freeMapJob=viewModelScope.launch {
            var packAvailable = withContext(Dispatchers.IO) { SpeedPackIndex.file(context).isFile }
            var missingPackLogged = false
            var limitFix=-1L
            var limitRoads: List<MapRoadSegment>?=null
            var limit=0
            while(_freeNavigation.value && freeMapForeground) {
                val now=SystemClock.elapsedRealtime()
                val fix=lastFixElapsedMs
                val fresh=!NavigationFixFreshness.isStaleWithSkewTolerance(hasFirstFix,now-fix)
                val (lat,lon)=currentLocation.value
                if(fresh && hasFirstFix) refreshAndroidRoadContext(lat,lon,context)
                val roads=if (androidRoadLimitValid) visibleAndroidRoadContext(lat, lon)?.roads.orEmpty() else emptyList()
                if(fresh && hasFirstFix && (fix!=limitFix || roads!==limitRoads)) {
                    // Same local road evidence as guided mode, but do not
                    // inherit a speed limit from a completed itinerary.
                    limit=withContext(Dispatchers.Default) {
                        var nearest=50.0
                        var result=0
                        for(road in roads) for(i in 0 until road.points.lastIndex) {
                            val distance=distanceToSegmentMeters(lat,lon,road.points[i],road.points[i+1])
                            if(distance<nearest) {
                                nearest=distance
                                result=road.maxSpeedKph
                            }
                        }
                        result
                    }
                    limitFix=fix
                    limitRoads=roads
                }
                if (_speedPackDiagnostic.value && !packAvailable && !missingPackLogged) {
                    missingPackLogged = true
                    DiagnosticLog.event("FREE_SPEEDPACK_UNAVAILABLE", "reason=pack_missing")
                }
                if(fresh && hasFirstFix && _speedPackDiagnostic.value && packAvailable &&
                    now-freeCameraAttemptMs>=1000L && freeCameraJob?.isActive!=true) {
                    freeCameraAttemptMs=now
                    val matcher=freeCameraMatcher
                    val course=androidRenderCourse?.takeIf { now-it.elapsedMs in 0L..2500L }?.headingDeg
                    val speed=lastGpsSpeedMs.toDouble()
                    val accuracy=lastFixAccuracyM.toDouble()
                    val enabled=_speedPackDeviceEnabled.value
                    val preferences=_routePreferences.value
                    freeCameraJob=viewModelScope.launch {
                        try {
                            val result=withContext(Dispatchers.IO) {
                                val job=currentCoroutineContext()[Job]
                                val check: ()->Unit = { job?.ensureActive() }
                                val data=SpeedPackIndex.localData(context,check)
                                fun verify(points: List<SpeedPackRouteMatcher.Point>,snap: Boolean): JSONObject? {
                                    check()
                                    return try {
                                        OfflineValhallaRouter.traceWayAttributes(context,
                                            points.map { it.lat to it.lon },preferences,allowLoad=true,mapSnap=snap)
                                    } catch(e: CancellationException) { throw e }
                                      catch(_: Exception) { null }
                                }
                                matcher.evaluate(data,SpeedPackRouteMatcher.Point(lat,lon),
                                    roads,course,speed,accuracy,fix,enabled,check,
                                    snapTrace={ points -> verify(points,true) }) { points -> verify(points,false) }
                            }
                            if(_freeNavigation.value && freeMapForeground && matcher===freeCameraMatcher) {
                                freeCameraResult=result
                                freeCameraResultFix=fix
                                freeCameraResultOrigin=lat to lon
                                freeCameraResultHeading=course
                                val logNow=SystemClock.elapsedRealtime()
                                if(logNow-freeCameraLogMs>=3000L) {
                                    freeCameraLogMs=logNow
                                    DiagnosticLog.event("FREE_SPEEDPACK",result.diagnostic+
                                        " age_ms=${logNow-fix}")
                                    if(result.corridorDiagnostic.isNotEmpty())
                                        DiagnosticLog.event("FREE_SPEEDPACK_CORRIDOR",result.corridorDiagnostic)
                                    result.spotDiagnostics.forEach { DiagnosticLog.event("FREE_SPEEDPACK_SPOT",it) }
                                }
                            }
                        } catch(e: CancellationException) { throw e }
                          catch(e: Exception) {
                            if(matcher===freeCameraMatcher) {
                                // A pack removed externally during the session is also
                                // absence, not an error to retry at one hertz.
                                packAvailable = withContext(Dispatchers.IO) { SpeedPackIndex.file(context).isFile }
                                if (packAvailable)
                                    DiagnosticLog.event("FREE_SPEEDPACK_ERROR","type=${e.javaClass.simpleName}")
                                freeCameraResult=FreeMapSpeedPack.Result()
                                freeCameraResultFix=0L
                            }
                        }
                    }
                }
                val cameraMove=freeCameraResultOrigin?.let {
                    calculateDistanceMeters(lat,lon,it.first,it.second)
                } ?: Double.POSITIVE_INFINITY
                val cameraResult=if(fresh && _speedPackDiagnostic.value && packAvailable &&
                    now-freeCameraResultFix in 0L..10000L && cameraMove<=250.0)
                    freeCameraResult else FreeMapSpeedPack.Result()
                val displayCourse=androidRenderCourse
                val cameraGate=when {
                    !fresh || !_speedPackDiagnostic.value || !_speedPackDeviceEnabled.value -> "disabled_or_stale"
                    currentSpeedDeciKph<108 -> "slow"
                    now-freeCameraResultFix !in 0L..3000L -> "result_age"
                    cameraMove>50.0 -> "move"
                    displayCourse==null || now-displayCourse.elapsedMs !in 0L..2500L -> "course"
                    freeCameraResultHeading?.let {
                        kotlin.math.abs(((displayCourse.headingDeg-it+540.0)%360.0)-180.0)<=25.0
                    }!=true -> "heading"
                    else -> "ok"
                }
                val displayed=if(cameraGate=="ok" && displayCourse!=null)
                    freeCameraMatcher.displayAt(cameraResult,SpeedPackRouteMatcher.Point(lat,lon),
                        displayCourse.headingDeg,lastFixAccuracyM.toDouble())
                    else cameraResult.copy(markers=cameraResult.markers.map {
                        if(it.kind==LocalMarkerKind.CAMERA_ACTIVE) it.copy(kind=LocalMarkerKind.CAMERA_CONTEXT)
                        else it
                    },distanceM=null,alerts=emptyList())
                val cameraMarkers=displayed.markers
                // Do not publish mixed positions/timestamps if a newer fix
                // arrived while the speed-limit worker was running.
                if(fix==lastFixElapsedMs && _freeNavigation.value && freeMapForeground) {
                    val activeIds=displayed.alerts.joinToString(",") { it.label }
                    val displayReason=if(displayed.alerts.isNotEmpty()) "active"
                        else if(cameraResult.alerts.isEmpty()) "no_match"
                        else if(cameraGate!="ok") cameraGate else "projection_or_passed"
                    val signature="$displayReason:$activeIds"
                    if(signature!=freeCameraDisplaySignature) {
                        freeCameraDisplaySignature=signature
                        DiagnosticLog.event("FREE_SPEEDPACK_HUD","state=$displayReason ids=$activeIds " +
                            "d_m=${displayed.distanceM ?: -1} age_ms=${now-freeCameraResultFix}")
                    }
                    val snapshot=MotoBLENavigationSnapshot(
                        stateName="free",networkName="online",displayPageName="navigation",
                        maneuverName="none",trafficName="none",hasDestination=false,
                        hasFix=hasFirstFix,gnssStale=!fresh,offRoute=false,
                        routeRequestInFlight=false,trafficRequestInFlight=false,
                        routeToken=0L,routeGeneration=0L,maneuverID=0L,
                        distanceToManeuverM=0L,remainingDistanceM=0L,remainingDurationS=0L,
                        routeProgressM=0L,totalDistanceM=0L,
                        speedDeciKPH=if(fresh) currentSpeedDeciKph else 0,
                        speedLimitKPH=if(fresh) limit else 0,
                        headingCentiDegrees=currentHeadingCentiDeg,
                        accuracyDecimeters=50,crossTrackDecimeters=0,roundaboutExit=0,
                        instructionText="")
                    _freeRenderFrame.value=LocalRenderFrame(snapshot,
                        GeoPointE6((lat*1e6).roundToInt(),(lon*1e6).roundToInt()),
                        emptyList(),roads,speedAlertDistanceM=displayed.distanceM,
                        courseFix=androidRenderCourse,positionFixElapsedMs=fix,markers=cameraMarkers)
                }
                delay(200L)
            }
        }
    }

    private fun androidCameraActive(): Boolean =
        _isNavigating.value || (_freeNavigation.value && freeMapForeground)
    @Volatile private var androidZoomWindow: MotoBLERouteGeometry? = null
    private data class AndroidRoadContext(val center: GeoPointE6,
        val roads: List<MapRoadSegment>)
    @Volatile private var androidRoadContext: AndroidRoadContext? = null
    private var androidRoadJob: Job? = null
    private var androidRoadAttemptMs = 0L
    private var androidRoadSuccessMs = 0L
    private var androidRoadLimitValid = false

    private fun visibleAndroidRoadContext(lat: Double, lon: Double): AndroidRoadContext? =
        androidRoadContext?.takeIf {
            AndroidRoadContextPolicy.visible(
                com.motogps.android.map.next.Mn08Shadow.contextInvalidated,
                calculateDistanceMeters(lat, lon, it.center.latitudeE6 / 1e6,
                    it.center.longitudeE6 / 1e6))
        }

    private fun resetAndroidRoadContext() {
        androidZoomWindow = null
        androidMarkerRoute=null
        androidWaypointMarkers=emptyList()
        androidMarkerPending=emptyList()
        androidMarkerDestination=null
        androidRoadJob?.cancel()
        androidRoadJob = null
        androidRoadContext = null
        androidRoadAttemptMs = 0L
        androidRoadSuccessMs = 0L
        androidRoadLimitValid = false
    }

    private fun refreshAndroidRoadContext(lat: Double, lon: Double, context: Context) {
        if (com.motogps.android.map.next.Mn08Shadow.contextInvalidated) {
            androidRoadContext = null
            androidRoadLimitValid = false
            return
        }
        if (!androidCameraActive() || androidRoadJob?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        val previous = androidRoadContext
        if (now - androidRoadAttemptMs < 3_000L && androidRoadAttemptMs != 0L) return
        if (androidRoadLimitValid && previous != null && now - androidRoadSuccessMs < 25_000L &&
            calculateDistanceMeters(lat, lon, previous.center.latitudeE6 / 1e6,
                previous.center.longitudeE6 / 1e6) < 180.0) return
        androidRoadAttemptMs = now
        val session = navigationSessionId
        val free = _freeNavigation.value
        androidRoadJob = viewModelScope.launch {
            try {
                val center = GeoPointE6((lat * 1e6).roundToInt(), (lon * 1e6).roundToInt())
                // Independent geographic cache: 1.5 km in each direction,
                // using original road vertices (no BLE simplification).
                val latDelta = (1500.0 / 111195.0 * 1e6).roundToInt()
                val lonDelta = (latDelta / kotlin.math.cos(Math.toRadians(lat))
                    .coerceAtLeast(0.05)).roundToInt()
                val roads = withContext(Dispatchers.IO) {
                    getOrCreateRepo(context).loadFromRegionalFiles(
                        queryMinLatE6 = (center.latitudeE6 - latDelta).coerceAtLeast(-90000000),
                        queryMinLonE6 = (center.longitudeE6 - lonDelta).coerceAtLeast(-180000000),
                        queryMaxLatE6 = (center.latitudeE6 + latDelta).coerceAtMost(90000000),
                        queryMaxLonE6 = (center.longitudeE6 + lonDelta).coerceAtMost(180000000),
                        shadowSource = "android"
                    ).filter { it.roadClass in 0..3 && it.points.size >= 2 }
                }
                if (session != navigationSessionId || !androidCameraActive() ||
                    free != _freeNavigation.value) return@launch
                androidRoadLimitValid = roads.isNotEmpty() && !com.motogps.android.map.next.Mn08Shadow.contextInvalidated
                if (com.motogps.android.map.next.Mn08Shadow.contextInvalidated) {
                    androidRoadContext = null
                } else if (roads.isNotEmpty()) {
                    androidRoadContext = AndroidRoadContext(center, roads)
                    androidRoadSuccessMs = SystemClock.elapsedRealtime()
                    DiagnosticLog.event("ANDROID_ROAD_SCENE",
                        "roads=${roads.size} points=${roads.sumOf { it.points.size }} radius_m=1500")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (session == navigationSessionId && androidCameraActive() && free == _freeNavigation.value)
                    androidRoadLimitValid = false
                Log.w("NavigationVM", "Android road context: ${e.message}")
            }
        }
    }

    private var androidMarkerRoute: MotoBLERouteGeometry? = null
    private var androidMarkerPending: List<PlaceSearchResult> = emptyList()
    private var androidMarkerDestination: PlaceSearchResult? = null
    private var androidMarkerOffset = -1
    private var androidWaypointMarkers: List<LocalMapMarker> = emptyList()

    private fun localWaypointMarkers(full: MotoBLERouteGeometry): List<LocalMapMarker> {
        val pending=activeWaypoints.drop(nextWaypointIndex).mapIndexed { i,stop ->
            markerPlace(stop,activeStreetStops[nextWaypointIndex+i])
        }
        val destination=activeDestination?.let { markerPlace(it,activeStreetDestination) }
        if(androidMarkerRoute!==full || androidMarkerPending!=pending ||
            androidMarkerDestination!=destination || androidMarkerOffset!=nextWaypointIndex) {
            androidMarkerRoute=full
            androidMarkerPending=pending
            androidMarkerDestination=destination
            androidMarkerOffset=nextWaypointIndex
            androidWaypointMarkers=WaypointMarkerWindow.visible(full,pending,destination).map {
                LocalMapMarker(it.point,if(it.index==0) LocalMarkerKind.ARRIVAL else LocalMarkerKind.WAYPOINT,
                    if(it.index==0) "A" else (it.index+nextWaypointIndex).toString())
            }
        }
        return androidWaypointMarkers
    }

    private fun publishLocalRenderFrame(snapshot: MotoBLENavigationSnapshot, alert: MotoBLESpeedAlert) {
        val full = currentGeometry
        if (!_isNavigating.value || full == null ||
            full.routeToken != snapshot.routeToken || full.routeGeneration != snapshot.routeGeneration) {
            _localRenderFrame.value = null
            return
        }
        val (lat, lon) = currentLocation.value
        val origin = GeoPointE6((lat * 1e6).roundToInt(), (lon * 1e6).roundToInt())
        // Reject distant cached context after a GPS jump, but retain the route.
        val context = visibleAndroidRoadContext(lat, lon)
        val zoomWindow = androidZoomWindow?.takeIf {
            it.routeToken == snapshot.routeToken && it.routeGeneration == snapshot.routeGeneration &&
                calculateDistanceMeters(lat, lon, it.viewOrigin.latitudeE6 / 1e6,
                    it.viewOrigin.longitudeE6 / 1e6) <= 100.0
        }
        val markers=if(snapshot.stateName=="navigating" && snapshot.hasFix && !snapshot.gnssStale)
            localWaypointMarkers(full)+listOfNotNull(alert.point?.let { LocalMapMarker(it,LocalMarkerKind.CAMERA_ACTIVE) })
            else emptyList()
        _localRenderFrame.value = LocalRenderFrame(snapshot, origin, full.points,
            context?.roads.orEmpty(), alert.takeIf { it.point != null }?.distanceM,
            zoomWindow?.points.orEmpty(), androidRenderCourse, lastFixElapsedMs,
            routeProgressMatcher.matchedProgressMeters(),markers)
    }

    @Volatile private var currentSnapshot: MotoBLENavigationSnapshot? = null
    @Volatile private var currentGeometry: MotoBLERouteGeometry? = null
    private var lastWindowGapDiagnosticMs = 0L

    private fun sendNearbyRouteGeometry(route: MotoBLERouteGeometry) {
        // This is the complete committed geometry, NOT the 24-point BLE window.
        // StateFlow coalesces equal overview values during routine window refresh.
        publishActiveRouteOverview()
        val (lat, lon) = currentLocation.value
        val window = RouteGeometryWindow.around(
            route, lat, lon, routeProgressMatcher.matchedProgressMeters())
        androidZoomWindow = window
        val first = window.points.firstOrNull()
        if (first != null) {
            val gapMeters = calculateDistanceMeters(
                lat, lon, first.latitudeE6 / 1e6, first.longitudeE6 / 1e6)
            val nowMs = SystemClock.elapsedRealtime()
            if (gapMeters >= 35.0 && nowMs - lastWindowGapDiagnosticMs >= 5_000L) {
                lastWindowGapDiagnosticMs = nowMs
                DiagnosticLog.event("ROUTE_VIEW_GAP",
                    "start_gap_m=${gapMeters.toInt()} points=${window.points.size} " +
                        "route_token=${route.routeToken}")
            }
        }
        // Emit the full private route only once per recorded navigation;
        // the BLE payload remains the same 24-point moving window.
        ReplayTraceRecorder.fullRoute(route, turnPlan)
        ReplayTraceRecorder.route(window)
        // The arrival is marker index 0 (blue); intermediate stops are 1..8
        // (yellow). Both use the same snapped green route window; only the
        // former can appear even on an itinerary without intermediate stops.
        val markers = WaypointMarkerWindow.visible(
            window, activeWaypoints.drop(nextWaypointIndex).mapIndexed { i, stop ->
                markerPlace(stop, activeStreetStops[nextWaypointIndex + i])
            }, activeDestination?.let { markerPlace(it, activeStreetDestination) })
        bleManager.sendRouteGeometry(window.copy(waypointMarkers = markers))
        val endpoint = route.points.lastOrNull()
        val endMeters = endpoint?.let {
            calculateDistanceMeters(lat, lon, it.latitudeE6 / 1e6, it.longitudeE6 / 1e6).toInt()
        } ?: -1
        Log.i("NavigationVM", "Route BLE window: ${window.points.size}/${route.points.size} points origin=$lat,$lon destinationPointDistance=${endMeters}m")
    }
    @Volatile private var turnPlan = ValhallaTurnGuidance.Plan(0.0, emptyList())
    @Volatile private var lastSpeedLimitKph = 0

    private val locationFixFilter = LocationFixFilter()
    private val routeDistanceGuard = RouteDistanceGuard()
    private val routeProgressMatcher = RouteProgressMatcher()
    private val routeProgressStallPolicy = RouteProgressStallPolicy()
    private val rerouteStability = RerouteStabilityPolicy()
    @Volatile private var lastLocationElapsedMs: Long = 0L
    @Volatile private var lastFixElapsedMs: Long = 0L
    @Volatile private var lastFixAccuracyM: Float = Float.POSITIVE_INFINITY
    private var lastFixCourseDeg: Float? = null
    private var lastDiagnosticFixMs: Long = 0L
    private var lastDiagnosticLatencyMs: Long = 0L
    private var lastAcceptedFixArrivalMs: Long = 0L
    private var lastDiagnosticHeadingMs: Long = 0L
    private var lastMapSceneSendTimeMs: Long = 0L
    private var lastMapSceneLat: Double = 0.0
    private var lastMapSceneLon: Double = 0.0
    private var mapSceneUpdateJob: Job? = null
    private var lastMapSceneRevision: Long = 0L
    private var navigationMapsContext: Context? = null

    fun handleDeviceCommand(cmd: MotoBLEDeviceCommand) {
        when (cmd.kind) {
            0 -> _currentDevicePage.value = cmd.page // PageSelected
            21 -> { // Confirmed waypoint-marker request from ESP32
                DiagnosticLog.event("WAYPOINT_SKIP", "phase=device_command")
                skipNextWaypoint()
            }
        }
    }

    init {
        bleManager.onDeviceCommandReceived = { cmd -> handleDeviceCommand(cmd) }
    }

    /** Category words are NOT place-name queries: offline and online both use
     * OSM classification + GPS proximity. Never fall back to text "trattoria".
     * Unqualified addresses and actual business names keep normal Photon FTS.
     */
    private fun searchPhotonPlaces(query: String,
                                   signal: CancellationSignal? = null,
                                   biasLocation: Pair<Double, Double>? = null): List<PlaceSearchResult> {
        val gps = biasLocation ?: if (hasFirstFix) currentLocation.value else null
        val context = appContext
        val categories = OfflinePoiCategorySearch.categories(query)
        if (categories.isNotEmpty()) {
            if (gps == null) {
                Log.i("MotoGPS_Photon", "Categoria POI: attendo fix GPS")
                return emptyList()
            }
            if (context != null && OfflinePoiCategorySearch.available(context)) {
                try {
                    val local = OfflinePoiCategorySearch.search(context, query, gps)
                    if (local.isNotEmpty()) return OfflinePhotonPlaceSearch.withDistances(local, gps)
                } catch (e: Exception) {
                    Log.w("MotoGPS_Photon", "OSM POI offline index unavailable", e)
                }
            }
            return try {
                OfflinePhotonPlaceSearch.withDistances(PhotonPlaceSearch.searchCategories(categories, gps), gps)
            } catch (e: Exception) {
                // A failed category filter must NOT quietly turn into a textual
                // search and return distant businesses whose name matches.
                Log.w("MotoGPS_Photon", "Online OSM POI category search failed", e)
                emptyList()
            }
        }
        return OfflinePhotonPlaceSearch.searchHybridPlaces(
            context = context,
            query = query,
            gps = gps,
            signal = signal
        ) { localCount, onlineCount, decision ->
            val details = if (onlineCount > 0) {
                "local=$localCount online=$onlineCount decision=$decision"
            } else {
                "local=$localCount decision=$decision"
            }
            DiagnosticLog.event("PHOTON_HYBRID", details)
        }
    }

    private var textSearchTrace: AiPipelineTrace.Request? = null
    private var destinationSearchJob: Job? = null
    private var activeSearchSignal: CancellationSignal? = null

    fun searchDestination(query: String) {
        if (query.isNotBlank() && (_c7RequiredStop.value != null || c7DefaultBeforeTrip != null)) clearRoutePreview()
        if (query.isNotBlank() && _routePreview.value == null && !_isNavigating.value) _routePreferences.value = _defaultRoutePreferences.value
        clearSmartStops()
        _routeAccessIssue.value = null
        clearRoadDnaAreaAccesses()
        destinationSearchJob?.cancel()
        activeSearchSignal?.cancel()
        activeSearchSignal = null
        _isLoading.value = false
        textSearchTrace=null
        if (query.isBlank()) return
        val trace=AiPipelineTrace.newRequest("text")
        textSearchTrace=trace

        // Coordinates typed as "lat, lon" bypass Photon entirely.
        OfflineCoordinateSearch.parse(query)?.let { destination ->
            _searchResults.value = listOf(destination)
            _errorMessage.value = null
            previewDurationBudget.clear()
            _routePreview.value = null
            _routeOptions.value = emptyList()
            _routePreviewError.value = null
            return
        }

        val signal = CancellationSignal()
        activeSearchSignal = signal
        destinationSearchJob = viewModelScope.launch(AiPipelineTrace.context(trace,"search")) {
            _isLoading.value = true
            _errorMessage.value = null
            previewDurationBudget.clear()
            _routePreview.value = null

            try {
                val results = withContext(Dispatchers.IO) {
                    AiPipelineTrace.measure("AI_TEXT_SEARCH") { searchPhotonPlaces(query, signal) }
                }
                if (activeSearchSignal !== signal) return@launch
                _searchResults.value = results
                AiPipelineTrace.event("AI_TEXT_RESULT","count=${results.size}")
                if (results.isEmpty()) {
                    _errorMessage.value = "Nessun risultato trovato per '$query'"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (activeSearchSignal === signal) {
                    _errorMessage.value = "Errore durante la ricerca: " +
                        (e.message ?: "query non disponibile")
                }
            } finally {
                if (activeSearchSignal === signal) {
                    _isLoading.value = false
                    activeSearchSignal = null
                }
            }
        }
    }

    /** Plan a circular tour while preserving all user-selected obligatory POIs.
     * Valhalla still calculates the real road route and can reject impossible legs.
     */
    fun previewCircularTour(distanceKm: Int, orientationDegrees: Int = 0) {
        if (!_isNavigating.value && !_isLoading.value && (_c7RequiredStop.value != null || c7DefaultBeforeTrip != null)) clearRoutePreview()
        previewCircularTourInternal(distanceKm, orientationDegrees, null)
    }

    private fun previewCircularTourInternal(distanceKm: Int, orientationDegrees: Int, maxDurationMin: Int?) {
        if (_isNavigating.value || _isLoading.value) return
        if (!hasFirstFix) {
            _errorMessage.value = "Attendi un fix GPS valido per creare il tour circolare"
            return
        }
        try {
            previewOriginOverride = null
            circularRequestedKm = distanceKm
            circularOrientationDegrees = orientationDegrees
            val (lat, lon) = currentLocation.value
            val mandatory = _circularMandatoryStops.value.toList()
            val coordinates = mandatory.map { it.latitude to it.longitude }
            val lowerBoundKm = CircularTourPlanner.straightLineMinimumKm(lat, lon, coordinates)
            // If even straight-line travel exceeds the requested budget, don't
            // silently generate a much longer loop. The user can raise the target.
            if (lowerBoundKm > distanceKm) {
                _errorMessage.value = "Le tappe obbligatorie richiedono almeno " +
                    "${kotlin.math.ceil(lowerBoundKm).toInt()} km in linea d'aria " +
                    "(su strada saranno di più). Aumenta la distanza del tour."
                return
            }
            val stops = CircularTourPlanner.planStops(
                lat, lon, distanceKm, orientationDegrees, coordinates)
            _routeWaypoints.value = stops.mapIndexed { index, point ->
                mandatory.getOrNull(index) ?: PlaceSearchResult(
                    "Tappa automatica ${index + 1}", "", "Tour automatico",
                    point.first, point.second, automaticRouteHint = true)
            }
            val start = PlaceSearchResult("Ritorno al punto di partenza", "",
                "Tour circolare", lat, lon)
            if (_routePreferences.value.style == RouteStyle.FASTEST) {
                _routePreferences.value = _routePreferences.value.copy(
                    style = RouteStyle.PANORAMIC)
            }
            DiagnosticLog.event("CIRCULAR_TOUR",
                "requested_km=$distanceKm orientation=$orientationDegrees " +
                    "mandatory=${mandatory.size} automatic=${stops.size - mandatory.size}")
            val alternatives = CircularTourPlanner.singleStopAlternatives(
                lat, lon, distanceKm, orientationDegrees, coordinates).map { points ->
                points.mapIndexed { index, point ->
                    mandatory.getOrNull(index) ?: PlaceSearchResult(
                        "Tappa automatica ${index + 1}", "", "Tour automatico", point.first, point.second,
                        automaticRouteHint = true)
                }
            }
            previewRouteInternal(start, maxDurationMin, alternatives)
        } catch (e: IllegalArgumentException) {
            _errorMessage.value = "Tour circolare non valido: ${e.message}"
        }
    }

    /** Bounded, offline-only multi-loop search. Ordinary routing is unchanged. */
    fun previewRoadDnaExplorer(distanceKm: Int, orientationDegrees: Int, profile: ExplorerProfile, useRoadIndex: Boolean = false) {
        if (!_isNavigating.value && !_isLoading.value && (_c7RequiredStop.value != null || c7DefaultBeforeTrip != null)) clearRoutePreview()
        previewRoadDnaExplorerInternal(distanceKm, orientationDegrees, profile, useRoadIndex, null)
    }

    private fun previewRoadDnaExplorerInternal(distanceKm: Int, orientationDegrees: Int, profile: ExplorerProfile,
                                               useRoadIndex: Boolean, maxDurationMin: Int?,
                                               voicePreferences: RoutePreferences? = null,
                                               weatherRequested: Boolean = false,
                                               wideDirections: Boolean = false) {
        if (_isNavigating.value || _isLoading.value || _isDownloadingMap.value) return
        val context = appContext ?: navigationMapsContext
        if (context == null || !OfflineValhallaRouter.hasTiles(context)) {
            _errorMessage.value = "Explorer richiede Valhalla offline. Installa il MotoPack."
            return
        }
        if (!hasFirstFix) {
            _errorMessage.value = "Attendi un fix GPS valido per Explorer"
            return
        }
        val (lat, lon) = currentLocation.value
        val mandatory = _circularMandatoryStops.value.toList()
        if (CircularTourPlanner.straightLineMinimumKm(lat, lon,
                mandatory.map { it.latitude to it.longitude }) > distanceKm) {
            _errorMessage.value = "Le tappe obbligatorie superano la distanza richiesta già in linea d'aria."
            return
        }
        val plans = try {
            RoadDnaExplorer.stopPlans(lat, lon, distanceKm, orientationDegrees, mandatory, wideDirections)
        } catch (e: IllegalArgumentException) {
            _errorMessage.value = "Parametri Explorer non validi: ${e.message}"
            return
        }
        val start = PlaceSearchResult("Ritorno al punto di partenza", "", "Tour circolare", lat, lon)
        // A voice request already has an explicit/default preference snapshot.
        // Explorer ranks candidates; it must not silently overwrite that snapshot.
        val preferences = ExplorerRoutingPreferences.resolve(_routePreferences.value, profile, voicePreferences)
        _routeAccessIssue.value = null
        invalidateRoadDna()
        resetRoutePreviewElevation()
        routePreviewJob?.cancel()
        resumeOriginSession = null
        previewOriginOverride = lat to lon
        circularRequestedKm = distanceKm
        circularOrientationDegrees = orientationDegrees
        _routePreferences.value = preferences
        _routeWaypoints.value = plans.firstOrNull().orEmpty()
        previewDurationBudget.begin(maxDurationMin)
        _routePreview.value = start
        _routeOptions.value = emptyList()
        _selectedRouteIndex.value = 0
        _routingSource.value = null
        _routePreviewError.value = null
        _errorMessage.value = null
        _isLoading.value = true
        routePreviewJob = viewModelScope.launch(AiPipelineTrace.inherited("route")) {
            try {
                val options = withContext(Dispatchers.IO) {
                    val candidates = mutableListOf<Pair<RouteOption, RoadDnaExplorer.Footprint>>()
                    val targeted = if (useRoadIndex && mandatory.isEmpty()) try {
                        val jobContext = currentCoroutineContext()
                        RoadDnaRoadIndex.targeted(context, lat to lon, distanceKm, profile, plans,
                            checkCancelled = { jobContext.ensureActive() },
                            diagnostic = { DiagnosticLog.event("ROAD_DNA_EXPLORER_INDEX",it) })
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("NavigationVM", "Road DNA road index unavailable; baseline retained", e)
                        emptyList()
                    } else emptyList()
                    for ((index, stops) in (plans + targeted).withIndex()) {
                        currentCoroutineContext().ensureActive()
                        val option = try {
                            val response = OfflineValhallaRouter.route(context, lat, lon, lat, lon,
                                preferences = preferences, waypoints = stops.map { it.latitude to it.longitude },
                                streetHints = stops.map { it.photonStreetHint } + listOf(null))
                                ?: continue
                            val route = response.getJSONObject("route")
                            AutomaticRouteHints.targets(route, stops)
                            val distance = route.getLong("total_distance_m")
                            val duration = route.getLong("estimated_duration_s")
                            if (distance <= 0 || duration <= 0) continue
                            val maneuvers = route.optJSONArray("maneuvers")
                            val steps = (0 until (maneuvers?.length() ?: 0)).mapNotNull {
                                maneuvers?.optJSONObject(it)?.optString("instruction")?.takeIf { s -> s.isNotBlank() }
                            }
                            RouteOption("explorer-$index", "Explorer", distance, duration, steps, route, stops)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w("NavigationVM", "Explorer candidate $index unavailable", e)
                            continue
                        }
                        val shape = RoadDnaAnalysis.geometry(option.rawRouteJson)
                        if (shape.size < 2 || !RoadDnaRoadIndex.anchorsReached(stops, shape)) {
                            DiagnosticLog.event("ROAD_DNA_EXPLORER_CANDIDATE","index=$index rejected=geometry_or_anchors")
                            continue
                        }
                        val footprint = RoadDnaExplorer.footprint(shape, lat to lon)
                        val metrics = RoadDnaExplorer.metrics(option, distanceKm, profile, footprint)
                        candidates.add(option.copy(explorerMetrics = metrics) to footprint)
                        DiagnosticLog.event("ROAD_DNA_EXPLORER_CANDIDATE",
                            "index=$index targeted=${index>=plans.size} distance_m=${option.distanceMeters} score=${metrics.score} curves=${metrics.curves} repeated=${metrics.repeatedPercent}")
                    }
                    val shortlist = mutableListOf<Pair<RouteOption, RoadDnaExplorer.Footprint>>()
                    val near = candidates.filter {
                        kotlin.math.abs(it.first.distanceMeters / 1000.0 - distanceKm) <= distanceKm * 0.25
                    }.ifEmpty { candidates }
                    val byScore = near.sortedByDescending { it.first.explorerMetrics?.score ?: 0 }
                    if (maxDurationMin != null) {
                        // Prefer a distance-fitting candidate, but preserve a
                        // feasible seed even when the distance filter excluded it.
                        val feasible = ExplorerDurationPolicy.within(byScore, maxDurationMin) { it.first.durationSeconds }
                            .ifEmpty { ExplorerDurationPolicy.within(
                                candidates.sortedByDescending { it.first.explorerMetrics?.score ?: 0 },
                                maxDurationMin) { it.first.durationSeconds } }
                        feasible.firstOrNull()?.let { shortlist.add(it) }
                    }
                    // Keep a representative of each available cardinal sector before filling
                    // the shortlist by MotoScore. The first four base plans are cardinal.
                    if (wideDirections) for (sector in 0..3) {
                        val candidate = byScore.firstOrNull {
                            val index = it.first.id.removePrefix("explorer-").toIntOrNull()
                            index != null && index < plans.size && index % 4 == sector
                        } ?: continue
                        if (shortlist.none { RoadDnaExplorer.similarity(it.second, candidate.second) >= RoadDnaExplorer.MAX_SIMILARITY })
                            shortlist.add(candidate)
                    }
                    for (candidate in byScore) {
                        if (shortlist.none { RoadDnaExplorer.similarity(it.second, candidate.second) >= RoadDnaExplorer.MAX_SIMILARITY })
                            shortlist.add(candidate)
                        if (shortlist.size >= RoadDnaExplorer.FINALISTS) break
                    }
                    val ranked = shortlist.map { (option, footprint) ->
                        currentCoroutineContext().ensureActive()
                        val tourism = try {
                            RoadDnaExplorer.touristCount(RoadDnaAnalysis.analyze(context, option), profile)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w("NavigationVM", "Explorer tourist index unavailable", e)
                            null
                        }
                        val metrics = RoadDnaExplorer.metrics(option, distanceKm, profile, footprint, tourism)
                        DiagnosticLog.event("ROAD_DNA_EXPLORER_FINALIST",
                            "id=${option.id} score=${metrics.score} tourism=$tourism repeated=${metrics.repeatedPercent}")
                        option.copy(explorerMetrics = metrics)
                    }.sortedByDescending { it.explorerMetrics?.score ?: 0 }
                    val weatherRanked = if (weatherRequested && ranked.isNotEmpty()) {
                        try {
                            currentCoroutineContext().ensureActive()
                            val weatherPlans = ranked.map { option ->
                                ExplorerWeather.Plan(option.name, ExplorerWeather.sample(
                                    RoadDnaAnalysis.geometry(option.rawRouteJson), option.durationSeconds,
                                    minIntervals = 4))
                            }
                            val results = ExplorerWeather.rankLoopWeather(weatherPlans, lat to lon,
                                System.currentTimeMillis() / 1000L) { points, epochs ->
                                ExplorerWeather.fetchQuickReadings(points, epochs, timeoutMs = 3_000)
                            }
                            currentCoroutineContext().ensureActive()
                            DiagnosticLog.event("ROAD_DNA_EXPLORER_WEATHER",
                                "finalists=${ranked.size} known=${results.count { it.risk.riskLevel != ExplorerWeather.RiskLevel.UNKNOWN }} best=${results.firstOrNull()?.risk?.riskLevel ?: ExplorerWeather.RiskLevel.UNKNOWN}")
                            results.map { result ->
                                ranked[result.index].copy(aiWeatherNotice = result.notice,
                                    aiWeatherCaution = result.risk.riskLevel != ExplorerWeather.RiskLevel.NONE)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            DiagnosticLog.event("ROAD_DNA_EXPLORER_WEATHER", "finalists=${ranked.size} known=0 outcome=unavailable")
                            ranked.map { it.copy(aiWeatherNotice = "Meteo non verificato: previsioni non disponibili",
                                aiWeatherCaution = true) }
                        }
                    } else ranked
                    ExplorerDurationPolicy.takeKeepingFeasible(weatherRanked, 3, maxDurationMin) { it.durationSeconds }
                        .mapIndexed { index, option -> option.copy(name = "Explorer ${profile.label} · ${index + 1}" +
                            if (option.explorerStops.orEmpty().any { it.displayArea == "DNA stradale" }) " · Mirato" else "") }
                }
                if (options.isEmpty()) throw IllegalStateException("Nessun anello trovato nel grafo locale")
                _routeWaypoints.value = options.first().explorerStops.orEmpty()
                _routeOptions.value = options.map { it.copy(aiMaxDurationMin = maxDurationMin) }
                _routingSource.value = "Explorer offline"
                DiagnosticLog.event("ROAD_DNA_EXPLORER", "plans=${plans.size} results=${options.size}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _routePreviewError.value = "Explorer: ${e.message ?: "calcolo non riuscito"}"
                _errorMessage.value = _routePreviewError.value
            } finally {
                if (isActive) _isLoading.value = false
            }
        }
    }

    /** Compute a bounded reference route, choose a real offline service near the
     * desired chainage, then retain reference stops in their original order.
     * Road access and final geometry are resolved again by the normal preview. */
    private fun insertAiServiceAlongRoute(
        context: Context,
        origin: Pair<Double, Double>,
        destination: PlaceSearchResult,
        stops: List<PlaceSearchResult>,
        category: String
    ): List<PlaceSearchResult> {
        require(stops.size < ValhallaRouteLocations.MAX_STOPS) { "Troppe tappe per aggiungere una sosta." }
        val route = resolveRoute(origin.first, origin.second, destination, waypoints = stops)
            .getJSONObject("route")
        val samples = ExplorerWeather.sample(RoadDnaAnalysis.geometry(route), route.getLong("estimated_duration_s"), minIntervals = 20)
        val anchors = MotoAiRouteMapper.serviceSamples(samples, category)
        require(anchors.isNotEmpty()) { "Percorso di riferimento non disponibile per cercare la sosta." }
        val totalKm = samples.last().km
        val target = MotoAiRouteMapper.serviceFraction(category)
        var picked: Pair<PlaceSearchResult, ExplorerWeather.Sample>? = null
        for (anchor in anchors) {
            val result = OfflinePoiCategorySearch.searchExactCategory(
                context, category, anchor.lat, anchor.lon, radiiKm = listOf(3.0, 7.0), limit = 8)
            val candidate = result.candidates.firstOrNull {
                val distanceFromOrigin = calculateDistanceMeters(origin.first, origin.second, it.latitude, it.longitude)
                (category == "fuel" || category == "hotel" || distanceFromOrigin >= minOf(2000.0, totalKm * 100.0)) &&
                    calculateDistanceMeters(anchor.lat, anchor.lon, it.latitude, it.longitude) <= 7000.0
            }
            if (candidate != null) {
                picked = candidate to anchor
                break
            }
        }
        val (poi, anchor) = picked ?: throw IllegalStateException(
            "Nessun ${MotoAiRouteParser.poiCategoryDisplayLabel(category).lowercase()} trovato vicino alla parte prevista del percorso.")
        // Map each original stop to a non-decreasing reference chainage; never
        // reorder explicit stops, including on self-intersecting loops.
        var lower = 0
        var insertAt = stops.size
        for ((index, stop) in stops.withIndex()) {
            val nearest = (lower until samples.size).minByOrNull { i ->
                calculateDistanceMeters(samples[i].lat, samples[i].lon, stop.latitude, stop.longitude)
            } ?: break
            lower = nearest
            if (samples[nearest].km >= anchor.km) {
                insertAt = index
                break
            }
        }
        DiagnosticLog.event("AI_SERVICE_ROUTE", "category=$category target=$target km=${anchor.km.toInt()} total=${totalKm.toInt()}")
        return stops.toMutableList().apply { add(insertAt, poi) }
    }

    private fun mergeMandatoryStops(
        baseStops: List<PlaceSearchResult>,
        servicePoi: PlaceSearchResult?
    ): List<PlaceSearchResult> {
        if (servicePoi == null) return baseStops.take(ValhallaRouteLocations.MAX_STOPS)
        val merged = baseStops.toMutableList()
        val alreadyPresent = merged.any {
            calculateDistanceMeters(it.latitude, it.longitude, servicePoi.latitude, servicePoi.longitude) < 50.0
        }
        if (!alreadyPresent) merged.add(servicePoi)
        return merged.take(ValhallaRouteLocations.MAX_STOPS)
    }

    /**
     * Connects a validated BERTino route intent directly to circular-tour generation
     * (supporting 0, 1, or more mandatory waypoints via [CircularTourPlanner] and mid-loop
     * `poi_places` service stops), direct or intermediate-stop `poi_places` service POI routing,
     * or ordered sequential waypoint + destination resolution + Valhalla preview routing and
     * brief ESP32 BLE confirmation.
     */
    fun applyAiRouteIntent(
        context: Context,
        intent: AiRouteIntent,
        preselectedDna: AiDnaSelection? = null,
        selectedServicePoi: PlaceSearchResult? = null,
        selectedComparisonOption: RouteComparisonOption? = null,
        c7: com.motogps.android.ai.C7RouteContext? = null
    ) {
        val failureChannel = if (c7 == null) _errorMessage else _voiceRouteError
        failureChannel.value = null
        val trace=AiPipelineTrace.forIntent(intent) ?: AiPipelineTrace.newRequest("ai_apply")
        AiPipelineTrace.scoped(trace,"apply") {
        AiPipelineTrace.event("AI_CONFIRM","stops=${intent.waypoints.size}")
        if (_isNavigating.value) {
            failureChannel.value = "Termina prima la navigazione attiva per avviare un percorso AI"
            return
        }
        val effectiveIntent = selectedComparisonOption?.takeIf { c7 == null }?.let {
            intent.copy(avoidHighways = it.avoidHighways)
        } ?: intent
        val base = if (c7 != null) _defaultRoutePreferences.value else c7DefaultBeforeTrip ?: _routePreferences.value
        val mappedAction = MotoAiRouteMapper.map(effectiveIntent, base).getOrElse { error ->
            failureChannel.value = error.message ?: "Parametri percorso AI non validi"
            return
        }
        val action = if (c7 != null) {
            val preferences = com.motogps.android.ai.C7ProfilePolicy.forRoute(base,effectiveIntent,c7.explicitPreferences)
            when (mappedAction) {
                is MappedAiRouteAction.DestinationRoutePlan -> mappedAction.copy(preferences=preferences)
                is MappedAiRouteAction.ServicePoiDestinationPlan -> mappedAction.copy(preferences=preferences)
                is MappedAiRouteAction.CircularTourPlan -> mappedAction.copy(preferences=preferences)
            }
        } else if (selectedComparisonOption != null &&
            mappedAction is MappedAiRouteAction.DestinationRoutePlan
        ) {
            mappedAction.copy(
                preferences = MotoAiRouteMapper.comparisonRoutePreferences(
                    intent = effectiveIntent,
                    avoidHighways = selectedComparisonOption.avoidHighways,
                    basePreferences = _routePreferences.value
                )
            )
        } else {
            mappedAction
        }

        if (c7 != null && (c7.intent != intent ||
                (c7.requiredStop != null && (action !is MappedAiRouteAction.DestinationRoutePlan ||
                    !OfflineValhallaRouter.hasTiles(context.applicationContext))))) {
            failureChannel.value = "Proposta C7 non valida o grafo Valhalla offline assente"
            return
        }
        destinationSearchJob?.cancel()
        activeSearchSignal?.cancel()
        activeSearchSignal = null
        routePreviewJob?.cancel()
        _isLoading.value = false

        if (_c7RequiredStop.value != null || c7DefaultBeforeTrip != null) clearRoutePreview()
        when (action) {
            is MappedAiRouteAction.CircularTourPlan -> {
                _searchResults.value = emptyList()
                val offlineReady = OfflineValhallaRouter.hasTiles(context.applicationContext)
                // Free C7 loops go through the existing bounded multi-candidate
                // Explorer. Explicit stops and tourism/hairpin constraints continue
                // through the existing mandatory-stop pipeline. Free weather loops
                // compare forecast samples along actual candidate geometry instead.
                val weatherExplorer = c7 != null && MotoAiRouteMapper.isWeatherExplorerRequest(intent)
                if (c7 != null && (MotoAiRouteMapper.isFreeExplorerRequest(intent) || weatherExplorer)) {
                    if (weatherExplorer && !offlineReady) {
                        failureChannel.value = "Il confronto meteo degli anelli richiede Valhalla offline. Installa il MotoPack."
                        return
                    }
                    if (!hasFirstFix) {
                        failureChannel.value = "Attendi un fix GPS valido per creare il tour circolare"
                        return
                    }
                    clearRoutePreview()
                    val preferences = if (action.preferences.style == RouteStyle.FASTEST)
                        action.preferences.copy(style=RouteStyle.PANORAMIC) else action.preferences
                    applyTripPreferences(context,preferences,true)
                    _circularMandatoryStops.value = emptyList()
                    // Rotate the centre of the candidate set for successive requests,
                    // while Explorer still compares geometry, distance and repetition.
                    val explicitOrientation = intent.roundTripOrientationDegrees
                    val orientation = explicitOrientation ?: c7FreeLoopOrientationDegrees
                    if (explicitOrientation == null) c7FreeLoopOrientationDegrees = (orientation + 90) % 360
                    DiagnosticLog.event("AI_ROUTE_INTENT",
                        "type=round_trip stops=0 km=${action.distanceKm} explorer=$offlineReady orientation=$orientation explicit_orientation=${explicitOrientation != null} weather=$weatherExplorer")
                    sendAiBriefBleConfirmation("Giro ad anello ${action.distanceKm} km")
                    if (offlineReady) {
                        previewRoadDnaExplorerInternal(action.distanceKm,orientation,action.explorerProfile,
                            useRoadIndex = _roadIndexBytes.value > 0L,
                            maxDurationMin = intent.maxDurationMin, voicePreferences = preferences,
                            weatherRequested = weatherExplorer,
                            wideDirections = weatherExplorer && explicitOrientation == null)
                    } else {
                        previewCircularTourInternal(action.distanceKm,orientation,intent.maxDurationMin)
                    }
                    if (_routePreview.value == null) restoreC7Default()
                    return
                }
                val needsDna = preselectedDna != null ||
                    intent.preferHairpins ||
                    intent.avoidBadWeather ||
                    intent.touristCategories.isNotEmpty() ||
                    action.curvyLevel != CurvyLevel.LOW
                val needsPoi = intent.poiCategory != null || selectedServicePoi != null
                if (action.waypointQueries.isEmpty() && !needsDna && !needsPoi) {
                    applyTripPreferences(context,action.preferences,c7 != null)
                    _circularMandatoryStops.value = emptyList()
                    DiagnosticLog.event(
                        "AI_ROUTE_INTENT",
                        "type=round_trip stops=0 km=${action.distanceKm} curvy=${action.curvyLevel} avoid_hw=${action.preferences.avoidHighways}"
                    )
                    sendAiBriefBleConfirmation("Giro ad anello ${action.distanceKm} km")
                    previewCircularTourInternal(
                        distanceKm = action.distanceKm,
                        orientationDegrees = action.orientationDegrees,
                        maxDurationMin = intent.maxDurationMin
                    )
                    if (c7 != null && _routePreview.value == null) restoreC7Default()
                    return
                }

                if (!hasFirstFix) {
                    failureChannel.value = "Attendi un fix GPS valido per creare il tour circolare"
                    return
                }
                clearRoutePreview()
                applyTripPreferences(context,action.preferences,c7 != null)
                DiagnosticLog.event(
                    "AI_ROUTE_INTENT",
                    "type=round_trip stops=${action.waypointQueries.size} km=${action.distanceKm} curvy=${action.curvyLevel} avoid_hw=${action.preferences.avoidHighways} dna=$needsDna poi=${intent.poiCategory ?: "none"}"
                )
                val initialBias = currentLocation.value
                val signal = CancellationSignal()
                activeSearchSignal = signal
                destinationSearchJob = viewModelScope.launch(AiPipelineTrace.inherited()) {
                    _isLoading.value = true
                    failureChannel.value = null
                    try {
                        val (resolvedResult, serviceBundle) = withContext(Dispatchers.IO) {
                            val stopQuery = MotoAiRouteMapper.effectivePoiStopLocation(intent)
                            val waypointQueriesForLoop = if (selectedServicePoi != null &&
                                !stopQuery.isNullOrBlank() &&
                                !stopQuery.equals("MIDPOINT", ignoreCase = true)
                            ) {
                                action.waypointQueries.filterNot {
                                    MotoAiRouteMapper.matchesStopLocationQuery(it, stopQuery)
                                }
                            } else {
                                action.waypointQueries
                            }
                            val waypointsResult = if (waypointQueriesForLoop.isNotEmpty()) {
                                MotoAiRouteMapper.resolveWaypointsInOrder(
                                    waypointQueries = waypointQueriesForLoop,
                                    initialBias = AiPipelineTrace.confirmationBias(initialBias)
                                ) { query, bias ->
                                    searchPhotonPlaces(query, signal, bias)
                                }
                            } else {
                                Result.success(emptyList())
                            }
                            val dna = when {
                                preselectedDna != null -> preselectedDna
                                needsDna -> MotoAiRouteMapper.selectDnaStopsAsync(
                                    context = context.applicationContext,
                                    intent = intent,
                                    centerLat = initialBias.first,
                                    centerLon = initialBias.second
                                )
                                else -> null
                            }
                            val resolvedStopsOrNull = waypointsResult.getOrNull()
                            var chosenPoi = selectedServicePoi
                            val serviceStops = if (resolvedStopsOrNull != null && needsPoi) {
                                val mandatory = (resolvedStopsOrNull + dna?.toMandatoryPlaces().orEmpty())
                                    .take(ValhallaRouteLocations.MAX_STOPS)
                                val km = MotoAiRouteMapper.effectiveCircularDistanceKm(
                                    action.distanceKm, initialBias, mandatory, intent.maxDurationMin != null,
                                    intent.targetDistanceKm != null)
                                require(CircularTourPlanner.straightLineMinimumKm(initialBias.first, initialBias.second,
                                    mandatory.map { it.latitude to it.longitude }) <= km) {
                                    "Le tappe obbligatorie superano la distanza indicativa del giro già in linea d'aria."
                                }
                                val referenceStops = MotoAiRouteMapper.buildCircularBaseStops(
                                    origin = initialBias,
                                    distanceKm = km,
                                    orientationDegrees = action.orientationDegrees,
                                    mandatoryStops = mandatory
                                )
                                val explicitPoi = chosenPoi
                                if (explicitPoi != null) {
                                    MotoAiRouteMapper.insertPoiIntoCircularWaypoints(
                                        waypoints = referenceStops,
                                        origin = initialBias,
                                        selectedPoi = explicitPoi,
                                        stopLocationQuery = stopQuery
                                    )
                                } else if (intent.poiCategory != null) {
                                    val poiLookup = MotoAiRouteMapper.resolveServicePoiSelection(
                                        context = context.applicationContext,
                                        intent = intent,
                                        gpsCenter = initialBias,
                                        roundTripMandatoryStops = mandatory,
                                        roundTripOrientationDegrees = action.orientationDegrees
                                    ) { query, bias ->
                                        searchPhotonPlaces(query, signal, bias)
                                    }
                                    val picked = poiLookup?.selectedPlace
                                    if (picked != null) {
                                        chosenPoi = picked
                                        MotoAiRouteMapper.insertPoiIntoCircularWaypoints(
                                            waypoints = referenceStops,
                                            origin = initialBias,
                                            selectedPoi = picked,
                                            stopLocationQuery = stopQuery
                                        )
                                    } else {
                                        // An explicitly named service stop must not be replaced
                                        // by an unrelated automatic POI when its lookup fails.
                                        if (!stopQuery.isNullOrBlank() && !stopQuery.equals("MIDPOINT", ignoreCase = true)) {
                                            throw IllegalStateException(poiLookup?.errorMessage
                                                ?: "Nessuna sosta valida trovata a '$stopQuery'.")
                                        }
                                        val destination = PlaceSearchResult("Ritorno al punto di partenza", "", "Tour circolare",
                                            initialBias.first, initialBias.second)
                                        insertAiServiceAlongRoute(context.applicationContext, initialBias, destination,
                                            referenceStops, intent.poiCategory)
                                    }
                                } else null
                            } else null
                            waypointsResult to Triple(dna, serviceStops, chosenPoi)
                        }
                        if (activeSearchSignal !== signal) return@launch
                        activeSearchSignal = null
                        _isLoading.value = false
                        val resolvedStops = resolvedResult.getOrElse { error ->
                            _circularMandatoryStops.value = emptyList()
                            failureChannel.value = error.message
                                ?: "Errore durante la risoluzione delle tappe del tour"
                            return@launch
                        }
                        val (dnaStops, serviceStops, resolvedLoopPoi) = serviceBundle
                        val combinedStops = serviceStops ?: mergeMandatoryStops(
                            baseStops = resolvedStops + dnaStops?.toMandatoryPlaces().orEmpty(),
                            servicePoi = resolvedLoopPoi
                        )
                        _circularMandatoryStops.value = combinedStops
                        val effectiveKm = MotoAiRouteMapper.effectiveCircularDistanceKm(
                            requestedDistanceKm = action.distanceKm,
                            origin = currentLocation.value,
                            mandatoryStops = combinedStops,
                            hasExplicitDuration = intent.maxDurationMin != null,
                            hasExplicitDistance = intent.targetDistanceKm != null
                        )
                        val bleLabel = resolvedLoopPoi?.let {
                            "Anello ${effectiveKm} km · ${it.name}".take(42)
                        } ?: "Giro ad anello ${effectiveKm} km"
                        sendAiBriefBleConfirmation(bleLabel)
                        if (serviceStops != null) {
                            // The reference loop already exists; don't ask the circular planner
                            // to reject or regenerate its synthetic anchors after inserting a POI.
                            previewOriginOverride = initialBias
                            circularRequestedKm = effectiveKm
                            circularOrientationDegrees = action.orientationDegrees
                            _routeWaypoints.value = serviceStops
                            previewRouteInternal(PlaceSearchResult("Ritorno al punto di partenza", "",
                                "Tour circolare", initialBias.first, initialBias.second), intent.maxDurationMin)
                        } else if (offlineReady && action.curvyLevel != CurvyLevel.LOW) {
                            previewRoadDnaExplorerInternal(
                                distanceKm = effectiveKm,
                                orientationDegrees = action.orientationDegrees,
                                profile = action.explorerProfile,
                                useRoadIndex = _roadIndexBytes.value > 0L,
                                maxDurationMin = intent.maxDurationMin,
                                voicePreferences = action.preferences.takeIf { c7 != null }
                            )
                        } else {
                            previewCircularTourInternal(
                                distanceKm = effectiveKm,
                                orientationDegrees = action.orientationDegrees,
                                maxDurationMin = intent.maxDurationMin
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (activeSearchSignal === signal) {
                            failureChannel.value = "Errore durante la ricerca delle tappe: " +
                                (e.message ?: "query non disponibile")
                        }
                    } finally {
                        if (activeSearchSignal === signal) {
                            if (c7 != null && _routePreview.value == null) restoreC7Default()
                            _isLoading.value = false
                            activeSearchSignal = null
                        }
                    }
                }
            }

            is MappedAiRouteAction.DestinationRoutePlan -> {
                clearRoutePreview()
                applyTripPreferences(context,action.preferences,c7 != null)
                _c7RequiredStop.value = c7?.requiredStop
                val stopQuery = MotoAiRouteMapper.effectivePoiStopLocation(effectiveIntent)
                val intermediatePoiStop = effectiveIntent.isIntermediatePoiStop
                DiagnosticLog.event(
                    "AI_ROUTE_INTENT",
                    "type=destination stops=${action.waypointQueries.size} curvy=${action.preferences.curveLevel} avoid_hw=${action.preferences.avoidHighways} poi=${effectiveIntent.poiCategory ?: "none"} stop=${stopQuery ?: "none"}"
                )
                val initialBias = if (hasFirstFix) currentLocation.value else null
                val signal = CancellationSignal()
                activeSearchSignal = signal
                destinationSearchJob = viewModelScope.launch(AiPipelineTrace.inherited()) {
                    _isLoading.value = true
                    failureChannel.value = null
                    try {
                        val (resolvedResult, dnaStops, poiLookupError) = withContext(Dispatchers.IO) {
                            val planForResolution = if (intermediatePoiStop &&
                                selectedServicePoi != null &&
                                stopQuery != null &&
                                !stopQuery.equals("MIDPOINT", ignoreCase = true)
                            ) {
                                action.copy(
                                    waypointQueries = action.waypointQueries.filterNot {
                                        MotoAiRouteMapper.matchesStopLocationQuery(it, stopQuery)
                                    }
                                )
                            } else {
                                action
                            }
                            val planResult = MotoAiRouteMapper.resolveDestinationPlan(
                                plan = planForResolution,
                                initialBias = AiPipelineTrace.confirmationBias(initialBias)
                            ) { query, bias ->
                                val pinned = c7?.selectedPlaces?.get(query) ?: c7?.bareTarget?.takeIf { query == intent.destination }
                                if (pinned != null) listOf(pinned)
                                else searchPhotonPlaces(query, signal, bias)
                            }
                            val resolvedDest = planResult.getOrNull()?.destination
                            val dna = resolvedDest?.let { dest ->
                                when {
                                    preselectedDna != null -> preselectedDna
                                    effectiveIntent.touristCategories.isNotEmpty() || effectiveIntent.preferHairpins || effectiveIntent.avoidBadWeather -> {
                                        MotoAiRouteMapper.selectDnaStopsAsync(
                                            context = context.applicationContext,
                                            intent = effectiveIntent,
                                            centerLat = dest.latitude,
                                            centerLon = dest.longitude
                                        )
                                    }
                                    else -> null
                                }
                            }
                            var poiSelectionError: String? = null
                            val resolvedPoi = when {
                                selectedServicePoi != null -> selectedServicePoi
                                effectiveIntent.poiCategory != null && resolvedDest != null -> {
                                    val poiLookup = MotoAiRouteMapper.resolveServicePoiSelection(
                                        context = context.applicationContext,
                                        intent = effectiveIntent,
                                        gpsCenter = initialBias
                                    ) { query, bias ->
                                        val pinned = c7?.selectedPlaces?.get(query) ?: c7?.bareTarget?.takeIf { query == intent.destination }
                                        if (pinned != null) listOf(pinned)
                                        else searchPhotonPlaces(query, signal, bias)
                                    }
                                    poiLookup?.selectedPlace.also { hit ->
                                        if (hit == null) {
                                            poiSelectionError = poiLookup?.errorMessage
                                                ?: MotoAiRouteParser.poiCategoryNotFoundMessage(effectiveIntent.poiCategory)
                                        }
                                    }
                                }
                                else -> null
                            }
                            Triple(planResult, Triple(dna, resolvedPoi, planForResolution.waypointQueries), poiSelectionError)
                        }
                        if (activeSearchSignal !== signal) return@launch
                        activeSearchSignal = null
                        _isLoading.value = false
                        val resolved = resolvedResult.getOrElse { error ->
                            _routeWaypoints.value = emptyList()
                            failureChannel.value = error.message
                                ?: "Errore durante la risoluzione di tappe o destinazione"
                            return@launch
                        }
                        val chosenServicePoi = dnaStops.second
                        if (effectiveIntent.poiCategory != null && chosenServicePoi == null) {
                            _routeWaypoints.value = emptyList()
                            failureChannel.value = poiLookupError
                                ?: MotoAiRouteParser.poiCategoryNotFoundMessage(effectiveIntent.poiCategory)
                            return@launch
                        }
                        val baseDna = dnaStops.first
                        val (routeWaypoints, finalTarget) = MotoAiRouteMapper.resolveDestinationRouteTargets(
                            intent = effectiveIntent,
                            waypoints = resolved.waypoints,
                            waypointQueries = dnaStops.third,
                            dnaStops = baseDna?.toMandatoryPlaces().orEmpty(),
                            destination = resolved.destination,
                            selectedServicePoi = chosenServicePoi
                        )
                        _routeWaypoints.value = routeWaypoints
                        _searchResults.value = if (!intermediatePoiStop && chosenServicePoi != null) {
                            listOf(chosenServicePoi)
                        } else {
                            resolved.destinationCandidates
                        }
                        val confirmationLabel = when {
                            selectedComparisonOption != null -> {
                                val hwLabel = if (selectedComparisonOption.avoidHighways) {
                                    "No autostr."
                                } else {
                                    "Autostr."
                                }
                                "${finalTarget.name} · $hwLabel ${selectedComparisonOption.durationMinutes} min".take(42)
                            }
                            intermediatePoiStop && chosenServicePoi != null ->
                                "${chosenServicePoi.name} → ${finalTarget.name}"
                            else -> finalTarget.name
                        }
                        sendAiBriefBleConfirmation(confirmationLabel)
                        previewRouteInternal(finalTarget, effectiveIntent.maxDurationMin)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (activeSearchSignal === signal) {
                            failureChannel.value = "Errore durante la ricerca: " +
                                (e.message ?: "query non disponibile")
                        }
                    } finally {
                        if (activeSearchSignal === signal) {
                            if (c7 != null && _routePreview.value == null) restoreC7Default()
                            _isLoading.value = false
                            activeSearchSignal = null
                        }
                    }
                }
            }

            is MappedAiRouteAction.ServicePoiDestinationPlan -> {
                if (!hasFirstFix) {
                    failureChannel.value = "Attendi un fix GPS valido per cercare nelle vicinanze"
                    return
                }
                clearRoutePreview()
                applyTripPreferences(context,action.preferences,c7 != null)
                DiagnosticLog.event(
                    "AI_ROUTE_INTENT",
                    "type=poi_destination category=${action.poiCategory} stops=${action.waypointQueries.size} curvy=${action.preferences.curveLevel} avoid_hw=${action.preferences.avoidHighways}"
                )
                val initialBias = currentLocation.value
                val signal = CancellationSignal()
                activeSearchSignal = signal
                destinationSearchJob = viewModelScope.launch(AiPipelineTrace.inherited()) {
                    _isLoading.value = true
                    failureChannel.value = null
                    try {
                        val (waypointsResult, poiLookup, dnaStops) = withContext(Dispatchers.IO) {
                            val resolvedWaypointsResult = if (action.waypointQueries.isNotEmpty()) {
                                MotoAiRouteMapper.resolveWaypointsInOrder(
                                    waypointQueries = action.waypointQueries,
                                    initialBias = AiPipelineTrace.confirmationBias(initialBias)
                                ) { query, bias ->
                                    searchPhotonPlaces(query, signal, bias)
                                }
                            } else {
                                Result.success(emptyList())
                            }
                            val resolvedPoiLookup = if (selectedServicePoi == null) {
                                MotoAiRouteMapper.resolveServicePoiSelection(
                                    context = context.applicationContext,
                                    intent = intent,
                                    gpsCenter = initialBias
                                ) { query, bias ->
                                    searchPhotonPlaces(query, signal, bias)
                                }
                            } else {
                                null
                            }
                            val targetPoi = selectedServicePoi ?: resolvedPoiLookup?.selectedPlace
                            val dna = if (targetPoi != null) {
                                when {
                                    preselectedDna != null -> preselectedDna
                                    intent.touristCategories.isNotEmpty() || intent.preferHairpins || intent.avoidBadWeather -> {
                                        MotoAiRouteMapper.selectDnaStopsAsync(
                                            context = context.applicationContext,
                                            intent = intent,
                                            centerLat = targetPoi.latitude,
                                            centerLon = targetPoi.longitude
                                        )
                                    }
                                    else -> null
                                }
                            } else {
                                null
                            }
                            Triple(resolvedWaypointsResult, resolvedPoiLookup, dna)
                        }
                        if (activeSearchSignal !== signal) return@launch
                        activeSearchSignal = null
                        _isLoading.value = false
                        val resolvedWaypoints = waypointsResult.getOrElse { error ->
                            _routeWaypoints.value = emptyList()
                            failureChannel.value = error.message
                                ?: "Errore durante la risoluzione delle tappe"
                            return@launch
                        }
                        val targetPoi = selectedServicePoi ?: poiLookup?.selectedPlace
                        if (targetPoi == null) {
                            _routeWaypoints.value = emptyList()
                            failureChannel.value = poiLookup?.errorMessage
                                ?: MotoAiRouteParser.poiCategoryNotFoundMessage(action.poiCategory)
                            return@launch
                        }
                        _routeWaypoints.value = (resolvedWaypoints + dnaStops?.toMandatoryPlaces().orEmpty())
                            .take(ValhallaRouteLocations.MAX_STOPS)
                        _searchResults.value = poiLookup?.candidates?.takeIf { it.isNotEmpty() } ?: listOf(targetPoi)
                        sendAiBriefBleConfirmation(targetPoi.name)
                        previewRouteInternal(targetPoi, intent.maxDurationMin)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (activeSearchSignal === signal) {
                            failureChannel.value = "Errore durante la ricerca POI: " +
                                (e.message ?: "query non disponibile")
                        }
                    } finally {
                        if (activeSearchSignal === signal) {
                            if (c7 != null && _routePreview.value == null) restoreC7Default()
                            _isLoading.value = false
                            activeSearchSignal = null
                        }
                    }
                }
            }
        }
        }
    }

    fun previewRoute(place: PlaceSearchResult) {
        val trace=textSearchTrace?.takeIf { place in _searchResults.value }
            ?: AiPipelineTrace.newRequest("manual_route")
        AiPipelineTrace.scoped(trace,"route") {
            AiPipelineTrace.event("AI_CONFIRM")
            previewRouteInternal(place,
                previewDurationBudget.forReplan(_routePreview.value == place))
        }
    }

    private fun publishRouteAccessIssue(
        target: PlaceSearchResult, index: Int?, distance: Double?,
        point: Pair<Double, Double>?, maxDurationMin: Int?
    ) {
        _routeAccessIssue.value = RouteAccessIssue(
            target, index, distance?.let { kotlin.math.round(it).toInt() },
            if (point != null && distance != null) RoadDnaAreaAccess.pointCandidate(point, distance) else null,
            maxDurationMin
        )
        _routeOptions.value = emptyList()
        _routingSource.value = null
        _routePreviewError.value = "Accesso stradale non verificato: ${target.name}" +
            (distance?.let { " · scarto ${kotlin.math.round(it).toInt()} m" } ?: "")
    }

    fun searchRouteAccesses() {
        val issue = _routeAccessIssue.value ?: return
        searchRoadDnaAreaAccesses(RoadDnaPoi(issue.target.name, "accesso stradale",
            true, 0, issue.target.latitude, issue.target.longitude))
    }

    fun confirmRouteAccess(roadside: Boolean, onlineAccess: RoadDnaOnlinePoi? = null) {
        val issue = _routeAccessIssue.value ?: return
        val destination = _routePreview.value ?: return
        if (_isNavigating.value || _isLoading.value) return
        val replacement = if (roadside) {
            issue.roadCandidate?.let { RoadDnaAreaAccess.roadPlace(issue.target.name, it) }
        } else {
            onlineAccess?.takeIf { it in _roadDnaAreaAccesses.value }
                ?.let { RoadDnaAreaAccess.onlinePlace(it) }
        } ?: return
        val index = issue.waypointIndex
        if (index == null) {
            if (destination != issue.target) return
            previewRouteInternal(replacement, issue.maxDurationMin)
        } else {
            val stops = _routeWaypoints.value.toMutableList()
            if (stops.getOrNull(index) != issue.target) return
            stops[index] = replacement
            _routeWaypoints.value = stops
            // Preserve a circular mandatory stop if this was a loop preview.
            _circularMandatoryStops.value = _circularMandatoryStops.value.map {
                if (it == issue.target) replacement else it
            }
            previewRouteInternal(destination, issue.maxDurationMin)
        }
    }

    private fun previewRouteInternal(place: PlaceSearchResult, maxDurationMin: Int?,
                                     circularAlternatives: List<List<PlaceSearchResult>> = emptyList()) {
        clearSmartStops()
        invalidateRoadDna()
        _routeAccessIssue.value = null
        resetRoutePreviewElevation()
        routePreviewJob?.cancel()
        DiagnosticLog.event("ROUTE_PREVIEW", "begin stops=${_routeWaypoints.value.size}")
        previewDurationBudget.begin(maxDurationMin)
        _routePreview.value = place
        _routeOptions.value = emptyList()
        _selectedRouteIndex.value = 0
        _routingSource.value = null
        _routePreviewError.value = null
        _errorMessage.value = null

        // Existing RoadDNA indicative points use the same access recovery as
        // Photon locations rejected by Valhalla. Do not route to a centroid.
        val requestedStops = _routeWaypoints.value.toList()
        val unresolvedIndex = requestedStops.indexOfFirst { it.requiresRoadAccess }
        if (unresolvedIndex >= 0 || place.requiresRoadAccess) {
            val index = unresolvedIndex.takeIf { it >= 0 }
            publishRouteAccessIssue(index?.let { requestedStops[it] } ?: place,
                index, null, null, maxDurationMin)
            _isLoading.value = false
            return
        }

        val required = _c7RequiredStop.value
        routePreviewJob = viewModelScope.launch(AiPipelineTrace.inherited("route")) {
            _isLoading.value = true
            try {
                val (options, acceptedStops) = withContext(Dispatchers.IO) {
                    AiPipelineTrace.measure("AI_ROUTE_PREVIEW") {
                        val plans = listOf(requestedStops) + circularAlternatives
                        val origin = previewOriginOverride ?: currentLocation.value
                        val context = appContext ?: navigationMapsContext
                        val retryOffline = circularAlternatives.isNotEmpty() &&
                            context != null && OfflineValhallaRouter.hasTiles(context)
                        var accepted: Pair<List<RouteOption>, List<PlaceSearchResult>>? = null
                        for ((attempt, stops) in plans.withIndex()) {
                            currentCoroutineContext().ensureActive()
                            try {
                                accepted = fetchRouteOptions(place, stops, origin,
                                    offlineOnly = attempt > 0 && retryOffline) to stops
                                if (attempt > 0) DiagnosticLog.event("CIRCULAR_TOUR_RETRY",
                                    "attempt=$attempt outcome=accepted")
                                break
                            } catch (e: ValhallaAccessMismatch) {
                                if (circularAlternatives.isEmpty() ||
                                    !CircularTourPlanner.isAutomaticAccessFailure(
                                        stops.map { it.latitude to it.longitude }, 1,
                                        e.locationIndex, e.requested)) throw e
                                DiagnosticLog.event("CIRCULAR_TOUR_RETRY",
                                    "attempt=$attempt outcome=automatic_access_mismatch")
                                if (attempt == plans.lastIndex) throw IllegalStateException(
                                    "Nessuna tappa automatica raggiungibile per questo anello", e)
                            }
                        }
                        checkNotNull(accepted)
                    }
                }
                // Update only after the actual route has passed endpoint checks.
                if (acceptedStops != requestedStops) _routeWaypoints.value = acceptedStops
                AiPipelineTrace.event("AI_ROUTE_READY","options=${options.size}")
                _routeOptions.value = options.map { it.copy(aiMaxDurationMin = maxDurationMin) }
                DiagnosticLog.event("ROUTE_PREVIEW",
                    "ready stops=${_routeWaypoints.value.size} options=${options.size}")
                _routingSource.value = when(options.firstOrNull()?.rawRouteJson?.optString("provider")) {
                    "valhalla-local" -> "Valhalla offline"
                    "valhalla-online" -> "Valhalla online"
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ValhallaAccessMismatch) {
                val index = e.locationIndex - 1
                val target = (requestedStops + place).getOrNull(index)
                if (target != null && (target.latitude to target.longitude) == e.requested) {
                    publishRouteAccessIssue(target, index.takeIf { it < requestedStops.size },
                        e.distanceMeters, e.roadPoint, maxDurationMin)
                } else {
                    _routePreviewError.value = e.message
                }
            } catch (e: Exception) {
                _routePreviewError.value = e.message ?: "Impossibile calcolare il percorso Valhalla"
                DiagnosticLog.event("ROUTE_PREVIEW_ERROR",
                    "stops=${_routeWaypoints.value.size} exception=${e.javaClass.simpleName}")
                _errorMessage.value = "Impossibile recuperare opzioni percorso: ${e.message}"
            } finally {
                _isLoading.value = false
            }
            if (required != null && required == _c7RequiredStop.value &&
                _routePreview.value == place && _routeOptions.value.isNotEmpty() &&
                !com.motogps.android.ai.C7Runtime.satisfied(required,_routeWaypoints.value)) {
                searchSmartStops(required)
            }
        }
    }

    fun selectRouteOption(index: Int) {
        if (index in _routeOptions.value.indices && index != _selectedRouteIndex.value) {
            invalidateRoadDna()
            resetRoutePreviewElevation()
            if (_isLoading.value || _isNavigating.value || _isDownloadingMap.value) return
            clearSmartStops()
            _routeOptions.value[index].explorerStops?.let { _routeWaypoints.value = it.toList() }
            _selectedRouteIndex.value = index
        }
    }

    fun clearRoutePreview() {
        if (c7DefaultBeforeTrip != null || _c7RequiredStop.value != null) {
            destinationSearchJob?.cancel()
            activeSearchSignal?.cancel()
            destinationSearchJob = null
            activeSearchSignal = null
            _isLoading.value = false
        }
        restoreC7Default()
        _c7RequiredStop.value = null
        clearSmartStops()
        invalidateRoadDna()
        _routeAccessIssue.value = null
        resetRoutePreviewElevation()
        resumeOriginSession = null
        _hasArrived.value = false
        arrivalDetector.reset()
        if (routePreviewJob?.isActive == true) _isLoading.value = false
        routePreviewJob?.cancel()
        waypointSearchJob?.cancel()
        previewOriginOverride = null
        _routeWaypoints.value = emptyList()
        _waypointSearchResults.value = emptyList()
        _waypointSearching.value = false
        _waypointSearchError.value = null
        routePreviewJob = null
        previewDurationBudget.clear()
        _routePreview.value = null
        _routeOptions.value = emptyList()
        _selectedRouteIndex.value = 0
        _routingSource.value = null
        _routePreviewError.value = null
    }

    private data class PlannedNavigation(
        val snapshot: MotoBLENavigationSnapshot,
        val geometry: MotoBLERouteGeometry?,
        val turnPlan: ValhallaTurnGuidance.Plan,
        val streetTargets: Map<Int, Pair<Double, Double>>,
        val provider: String
    )

    fun startNavigation(place: PlaceSearchResult) {
        if (mapMutation.kind()?.let { it != MapMutationGate.Kind.DOWNLOAD } == true ||
            _photonImporting.value || _valhallaImporting.value) {
            _errorMessage.value = "Attendi la fine dell’importazione o della pulizia cache"
            return
        }
        if (!com.motogps.android.ai.C7Runtime.satisfied(_c7RequiredStop.value,_routeWaypoints.value)) {
            _errorMessage.value = "Seleziona prima una sosta C7 verificata oppure annulla l'anteprima."
            return
        }
        if (!hasFirstFix) {
            _errorMessage.value = "Attendi un segnale GPS valido prima di navigare"
            return
        }
        if (_routeOptions.value.isEmpty()) {
            _errorMessage.value = "Nessun percorso stradale calcolato. Installa un grafo Valhalla o verifica la connessione."
            return
        }
        if (_isLoading.value || _isNavigating.value) return
        clearSmartStops()
        val requestedStops = _routeWaypoints.value.toList()
        val checkedStart = requestedStops.any { it.smartStopRequest != null }
        val requestedOrigin = currentLocation.value
        val requestedPreferences = _routePreferences.value
        if (checkedStart && !smartStopOriginCurrent(requestedOrigin)) {
            _errorMessage.value = "Attendi un fix GPS valido per verificare le soste"
            return
        }
        stopFreeNavigation()

        aiBleConfirmationText = null
        aiBleConfirmationUntilMs = 0L
        clearSpeedPackPreview()
        resetRoutePreviewElevation()
        _routePreviewError.value = null
        _hasArrived.value = false
        arrivalDetector.reset()
        rerouteStability.reset()
        routeProgressStallPolicy.reset()
        lastRecalculationTime = 0L
        offRouteFixCount = 0
        offRouteFirstFixMs = 0L

        navigationJob?.cancel()
        rerouteJob?.cancel()
        rerouteJob = null
        rerouteInProgress = false
        val sessionId = ++navigationSessionId
        resetAndroidRoadContext()
        _localRenderFrame.value = null
        DiagnosticLog.event("ROUTE_START", "begin stops=${_routeWaypoints.value.size}")
        navigationJob = viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null

            try {
                val (snapshot, geometry, guidance, streetTargets) = withContext(Dispatchers.IO) {
                    if (checkedStart) performRoutingWithGeometry(place,
                        pendingOverride = requestedStops, transactionalEdit = true,
                        checkedOrigin = requestedOrigin, checkedPreferences = requestedPreferences)
                    else performRoutingWithGeometry(place)
                }
                if (sessionId != navigationSessionId) return@launch
                if (checkedStart) {
                    require(_routePreview.value == place && _routeWaypoints.value == requestedStops &&
                        _routePreferences.value == requestedPreferences && smartStopOriginCurrent(requestedOrigin)) {
                        "Posizione o itinerario cambiati: ripeti la verifica da fermo"
                    }
                    lastRoutingProvider = "valhalla-local"
                }

                activeDestination = place
                val resumed = resumeOriginSession
                val committedStops = if (checkedStart) requestedStops.map { it.copy(smartStopRequest = null) }
                    else _routeWaypoints.value.toList()
                activeWaypoints = if (resumed != null &&
                    resumed.destination.latitude == place.latitude &&
                    resumed.destination.longitude == place.longitude) {
                    resumed.stops.take(resumed.completedStops) + committedStops
                } else committedStops
                nextWaypointIndex = if (resumed != null &&
                    resumed.destination.latitude == place.latitude &&
                    resumed.destination.longitude == place.longitude)
                    resumed.completedStops else 0
                resumeOriginSession = null
                updateStreetTargets(streetTargets)
                publishPendingWaypoint()
                if (place.displayArea == "Tour circolare") {
                    // Persist before the first BLE frame, so a sudden app
                    // termination still leaves a complete resumable itinerary.
                    saveTourCheckpoint(paused = false)
                } else if (_pausedTour.value != null) {
                    // Ordinary navigation must not silently erase a paused tour.
                    DiagnosticLog.event("TOUR_CHECKPOINT", "preserved_during_other_route")
                }
                if (checkedStart) _routeWaypoints.value = committedStops
                _c7RequiredStop.value = null
                waypointNoticeIndex = 0
                waypointNoticeTotal = 0
                waypointNoticeStartedMs = 0L
                _isNavigating.value = true
                _currentDevicePage.value = 0 // Reset to navigation page on start
                currentSnapshot = snapshot
                currentGeometry = geometry
                turnPlan = guidance
                DiagnosticLog.event("ROUTE_START",
                    "ready stops=${activeWaypoints.size} route_m=${snapshot.totalDistanceM} " +
                        "points=${geometry?.points?.size ?: 0} provider=${lastRoutingProvider.orEmpty()}")
                routeDistanceGuard.reset()
                routeProgressMatcher.reset(geometry?.points.orEmpty())
                analyseSpeedPackRoute(geometry)
                routeProgressStallPolicy.onRouteChanged()
                val (startLat, startLon) = currentLocation.value
                currentSnapshot = updateManeuverAndDistance(startLat, startLon)
                    ?: snapshot
                // Keep the source of the ACTUAL navigation route visible.
                _routingSource.value = lastRoutingProvider
                // Road context is loaded locally from MotoMap/previously downloaded
                // OpenFreeMap tiles; no implicit network requests are made.
                if (geometry != null) {
                    sendNearbyRouteGeometry(geometry)
                }
                sendNavigationSnapshotWithStops(requireNotNull(currentSnapshot))

                _isLoading.value = false

                var loopCount = 0
                var lastGeometryTransmissionMs = SystemClock.elapsedRealtime()
                while (_isNavigating.value) {
                    // A small navigation snapshot is replaceable in the BLE queue.
                    // Request 5 Hz near a turn, 3.3 Hz on open roads to avoid
                    // flooding GATT with fragmented route/map geometry.
                    val turnImminent = currentSnapshot?.let {
                        it.maneuverName !in setOf("continue", "none", "arrive") &&
                            it.distanceToManeuverM <= 100L
                    } ?: false
                    delay(if (turnImminent) 200L else 250L)
                    if (!_isNavigating.value) break
                    loopCount++

                    if (SystemClock.elapsedRealtime() - lastLocationElapsedMs > 3000L) {
                        currentSpeedDeciKph = 0
                    }

                    val pageName = "navigation"

                    val (lat, lon) = currentLocation.value
                    val ageMs = SystemClock.elapsedRealtime() - lastFixElapsedMs
                    val gnssStale = NavigationFixFreshness.isStaleWithSkewTolerance(hasFirstFix, ageMs)
                    // GPS accepted by LocationFixFilter is authoritative for
                    // route progress, distances, maneuvers and recorded replay.
                    // Position prediction belongs only to display cameras (ESP32/Android).
                    val updatedSnap = if (_hasArrived.value)
                        (currentSnapshot?.copy() ?: snapshot.copy())
                    else updateManeuverAndDistance(lat, lon)
                        ?: currentSnapshot?.copy() ?: snapshot.copy()

                    val activeSnap = updatedSnap.copy(
                        stateName = if (_hasArrived.value) "arrived" else "navigating",
                        maneuverName = if (_hasArrived.value) "arrive" else updatedSnap.maneuverName,
                        distanceToManeuverM = if (_hasArrived.value) 0L else updatedSnap.distanceToManeuverM,
                        remainingDistanceM = if (_hasArrived.value) 0L else updatedSnap.remainingDistanceM,
                        remainingDurationS = if (_hasArrived.value) 0L else updatedSnap.remainingDurationS,
                        routeProgressM = if (_hasArrived.value) updatedSnap.totalDistanceM else updatedSnap.routeProgressM,
                        instructionText = if (_hasArrived.value) "Destinazione raggiunta"
                            else WaypointReachedNotice.message(
                                waypointNoticeIndex, waypointNoticeTotal,
                                waypointNoticeStartedMs, SystemClock.elapsedRealtime())
                                ?: updatedSnap.instructionText,
                        displayPageName = pageName,
                        speedLimitKPH = lastSpeedLimitKph,
                        speedDeciKPH = currentSpeedDeciKph,
                        headingCentiDegrees = currentHeadingCentiDeg,
                        hasFix = hasFirstFix,
                        gnssStale = gnssStale
                    )
                    currentSnapshot = activeSnap
                    refreshSpeedPackContext(activeSnap)
                    if (activeDestination?.displayArea == "Tour circolare" &&
                        SystemClock.elapsedRealtime() - lastTourCheckpointMillis >= 30_000L) {
                        try { saveTourCheckpoint(paused = false) } catch (e: Exception) {
                            DiagnosticLog.event("TOUR_CHECKPOINT_ERROR", e.javaClass.simpleName)
                        }
                    }
                    if (loopCount == 1 || loopCount % 4 == 0) {
                        DiagnosticLog.event("NAV_SNAPSHOT",
                            "maneuver=${activeSnap.maneuverName} id=${activeSnap.maneuverID} " +
                            "turn_m=${activeSnap.distanceToManeuverM} remain_m=${activeSnap.remainingDistanceM} " +
                            "speed_dkph=${activeSnap.speedDeciKPH} heading_cdeg=${activeSnap.headingCentiDegrees} " +
                            "fix_age_ms=$ageMs received_ago_ms=${SystemClock.elapsedRealtime() - lastAcceptedFixArrivalMs} " +
                            "gnss_stale=$gnssStale position=accepted_gps")
                    }
                    // A completed RouteGeometry must precede the snapshot that
                    // presents it. Queue the due window first, just as on route
                    // start/reconnect; do not make ESP wait another snapshot tick.
                    // Route windows are much larger than navigation snapshots.
                    // Update their GPS origin once per second around junctions;
                    // keep the former sparse cadence elsewhere for BLE headroom.
                    if (!_hasArrived.value) {
                        val activeGeom = currentGeometry ?: geometry
                        val now = SystemClock.elapsedRealtime()
                        val elapsed = now - lastGeometryTransmissionMs
                        if (activeGeom != null && elapsed >= 900L) {
                            val nearTurn = activeSnap.maneuverName == "roundabout" ||
                                (activeSnap.maneuverName !in
                                    setOf("continue", "none", "arrive") &&
                                    activeSnap.distanceToManeuverM <= 100L)
                            if (nearTurn || elapsed >= 1_500L) {
                                sendNearbyRouteGeometry(activeGeom)
                                lastGeometryTransmissionMs = now
                            } else if (elapsed >= 1_400L) {
                                val candidateWindow = RouteGeometryWindow.around(
                                    activeGeom, lat, lon, routeProgressMatcher.matchedProgressMeters())
                                if (RouteGeometryWindow.isWinding(candidateWindow)) {
                                    sendNearbyRouteGeometry(activeGeom)
                                    lastGeometryTransmissionMs = now
                                }
                            }
                        }
                    }
                    ReplayTraceRecorder.snapshot(activeSnap, lat, lon)
                    sendNavigationSnapshotWithStops(activeSnap)
                    // Log changes of the next verified local candidate.
                    val nextAlert = if (_speedPackDiagnostic.value && hasFirstFix && !gnssStale &&
                        !_hasArrived.value && !rerouteInProgress)
                        SpeedPackAlertSelection.next(speedPackAlerts,routeProgressMatcher.matchedProgressMeters())
                    else null
                    val nextKey = nextAlert?.let {
                        "${it.match.evidence.source}:${it.match.evidence.id}:${it.chainage.toLong()}"
                    }
                    if (nextKey != lastSpeedPackNextKey) {
                        lastSpeedPackNextKey = nextKey
                        DiagnosticLog.event("SPEEDPACK_NEXT", nextAlert?.let {
                            val progress = routeProgressMatcher.matchedProgressMeters() ?: it.chainage
                            "potential_distance_m=${(it.chainage-progress).toInt()} sources=${it.sources.size}"
                        } ?: "none")
                    }

                    // A stationary GPS provider may stop emitting fixes. Keep
                    // offline map lookup / online tile retry alive independently
                    // of location callbacks during an active route.
                    val nowMapMs = SystemClock.elapsedRealtime()
                    if (loopCount == 1 || nowMapMs - lastMapSceneSendTimeMs >= 20_000L) {
                        val mapContext = appContext ?: navigationMapsContext
                        if (mapContext != null) {
                            lastMapSceneSendTimeMs = nowMapMs
                            lastMapSceneLat = lat
                            lastMapSceneLon = lon
                            updateSpeedLimitAndMapScene(lat, lon, mapContext)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keep the previous checkpoint when route calculation fails;
                // an interrupted multi-day tour must remain recoverable.
                DiagnosticLog.event("ROUTE_START_ERROR",
                    "stops=${activeWaypoints.size} exception=${e.javaClass.simpleName}")
                _isNavigating.value = false
                _hasArrived.value = false
                arrivalDetector.reset()
                activeDestination = null
                _activeRouteOverview.value = null
                _routePreviewError.value = e.message ?: "Navigazione Valhalla non disponibile"
                _errorMessage.value = "Errore durante la navigazione: ${e.message}"
            } finally {
                if (sessionId == navigationSessionId) _isLoading.value = false
            }
        }
    }

    /**
     * Skip ONLY the next intermediate stop. The return destination is never
     * skippable. Do not mutate the itinerary or checkpoint until Valhalla
     * produces a valid replacement geometry.
     */
    fun skipNextWaypoint() {
        if (!_isNavigating.value || _hasArrived.value ||
            _isLoading.value || rerouteInProgress || _activeItineraryBusy.value) return
        val destination = activeDestination ?: return
        val index = nextWaypointIndex
        val skip = WaypointSkipPlan.create(activeWaypoints, index) ?: return
        val skipped = skip.skipped
        val remaining = skip.pending
        rerouteInProgress = true
        _isLoading.value = true
        val sessionId = navigationSessionId
        clearSmartStops()
        DiagnosticLog.event("WAYPOINT_SKIP", "phase=request remaining=${remaining.size}")
        rerouteJob?.cancel()
        rerouteJob = viewModelScope.launch {
            try {
                val (snapshot, geometry, guidance, streetTargets) = withContext(Dispatchers.IO) {
                    performRoutingWithGeometry(destination, isReroute = true,
                        pendingOverride = remaining)
                }
                // If the rider reached the stop while Valhalla was working,
                // or the tour was stopped, the result is stale: discard it.
                if (sessionId != navigationSessionId || !_isNavigating.value || _hasArrived.value ||
                    activeDestination != destination ||
                    nextWaypointIndex != index ||
                    activeWaypoints.getOrNull(index) != skipped) {
                    DiagnosticLog.event("WAYPOINT_SKIP", "phase=stale")
                    return@launch
                }
                val revised = skip.revised
                // Commit the new checkpoint before changing the active plan,
                // so a storage failure never loses the abandoned waypoint.
                if (destination.displayArea == "Tour circolare") {
                    val context = appContext ?: navigationMapsContext
                        ?: throw IllegalStateException("Contesto Android non disponibile")
                    val (lat, lon) = currentLocation.value
                    val checkpoint = TourSession(destination, revised, index,
                        _routePreferences.value, lat, lon,
                        System.currentTimeMillis(), paused = false)
                    TourSessionStore.write(context.applicationContext, checkpoint)
                    _pausedTour.value = checkpoint
                    lastTourCheckpointMillis = SystemClock.elapsedRealtime()
                }
                activeWaypoints = revised
                updateStreetTargets(streetTargets)
                publishPendingWaypoint()
                currentSnapshot = snapshot
                currentGeometry = geometry
                turnPlan = guidance
                routeDistanceGuard.reset()
                routeProgressMatcher.reset(geometry?.points.orEmpty())
                analyseSpeedPackRoute(geometry)
                routeProgressStallPolicy.onRouteChanged()
                offRouteFixCount = 0
                offRouteFirstFixMs = 0L
                val (lat, lon) = currentLocation.value
                currentSnapshot = updateManeuverAndDistance(lat, lon) ?: snapshot
                rerouteStability.accepted(SystemClock.elapsedRealtime(), lat, lon)
                _routingSource.value = lastRoutingProvider
                if (geometry != null) sendNearbyRouteGeometry(geometry)
                sendNavigationSnapshotWithStops(requireNotNull(currentSnapshot))
                DiagnosticLog.event("WAYPOINT_SKIP",
                    "phase=success remaining=${activeWaypoints.size - nextWaypointIndex}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _errorMessage.value = "Tappa non saltata: ${e.message}"
                DiagnosticLog.event("WAYPOINT_SKIP",
                    "phase=failed type=${e.javaClass.simpleName}")
            } finally {
                if (sessionId == navigationSessionId) {
                    rerouteInProgress = false
                    _isLoading.value = false
                }
            }
        }
    }

    fun stopNavigation() = stopNavigationInternal(preserveTourCheckpoint = false)

    private fun stopNavigationInternal(preserveTourCheckpoint: Boolean) {
        if (!preserveTourCheckpoint && activeDestination?.displayArea == "Tour circolare") {
            try { discardTourCheckpoint() } catch (e: Exception) {
                _errorMessage.value = "Impossibile cancellare lo stato del tour: ${e.message}"
            }
        }
        _hasArrived.value = false
        arrivalDetector.reset()
        navigationSessionId++
        clearActiveItineraryEditor()
        _isLoading.value = false
        _isNavigating.value = false
        navigationJob?.cancel()
        navigationJob = null
        rerouteJob?.cancel()
        rerouteJob = null
        rerouteInProgress = false
        activeDestination = null
        activeWaypoints = emptyList()
        activeStreetStops = emptyMap()
        activeStreetDestination = null
        nextWaypointIndex = 0
        publishPendingWaypoint()
        waypointNoticeIndex = 0
        waypointNoticeTotal = 0
        waypointNoticeStartedMs = 0L
        _routeWaypoints.value = emptyList()
        _routingSource.value = null
        currentSnapshot = null
        currentGeometry = null
        _activeRouteOverview.value = null
        resetAndroidRoadContext()
        _localRenderFrame.value = null
        analyseSpeedPackRoute(null)
        turnPlan = ValhallaTurnGuidance.Plan(0.0, emptyList())
        routeDistanceGuard.reset()
        routeProgressMatcher.reset()
        routeProgressStallPolicy.reset()
        rerouteStability.reset()
        lastRecalculationTime = 0L
        offRouteFixCount = 0
        offRouteFirstFixMs = 0L

        val stopSnapshot = MotoBLENavigationSnapshot(
            stateName = "idle",
            networkName = "online",
            displayPageName = "idle",
            maneuverName = "none",
            trafficName = "none",
            hasDestination = false,
            hasFix = hasFirstFix,
            gnssStale = false,
            offRoute = false,
            routeRequestInFlight = false,
            trafficRequestInFlight = false,
            routeToken = 0L,
            routeGeneration = 0L,
            maneuverID = 0L,
            distanceToManeuverM = 0L,
            remainingDistanceM = 0L,
            remainingDurationS = 0L,
            routeProgressM = 0L,
            totalDistanceM = 0L,
            speedDeciKPH = currentSpeedDeciKph,
            speedLimitKPH = 0,
            headingCentiDegrees = currentHeadingCentiDeg,
            accuracyDecimeters = 0,
            crossTrackDecimeters = 0,
            roundaboutExit = 0,
            instructionText = ""
        )
        sendNavigationSnapshotWithStops(stopSnapshot)

        restoreC7Default()
        previewDurationBudget.clear()
        _routePreview.value = null
        _routeOptions.value = emptyList()
        _selectedRouteIndex.value = 0
    }

    // The map's initial camera position is not a geocoding bias.
    private val _voiceLocation = MutableStateFlow<Pair<Double, Double>?>(null)
    val voiceLocation: StateFlow<Pair<Double, Double>?> = _voiceLocation
    private val _currentLocation = MutableStateFlow<Pair<Double, Double>>(Pair(41.9028, 12.4964))
    val currentLocation: StateFlow<Pair<Double, Double>> = _currentLocation

    private var hasFirstFix = false
    private var activeDestination: PlaceSearchResult? = null
    @Volatile private var lastRoutingProvider: String? = null
    private var lastRecalculationTime: Long = 0
    private var offRouteFixCount = 0
    private var offRouteFirstFixMs = 0L
    private var lastOffRouteFixMs = 0L
    @Volatile private var androidRenderCourse: RenderCourseFix? = null
    private var lastGpsSpeedMs = 0f
    private var lastReliableGpsBearing: Float? = null
    private var lastReliableGpsBearingMs = 0L
    private var rerouteInProgress = false

    fun updateDeviceHeading(headingDeg: Float) {
        isCompassSensorActive = true
        // A phone lying on a car seat is not aligned with the direction of
        // travel. After the first accepted GPS fix, never let its magnetic
        // azimuth overwrite the course used to rotate the ESP32 route.
        val applySensor = NavigationHeadingPolicy.usePhoneSensor(
            hasFirstFix = hasFirstFix, isNavigating = _isNavigating.value)
        val normalized = NavigationHeadingPolicy.normalized(headingDeg)
        if (applySensor && normalized != null) {
            currentHeadingCentiDeg = (normalized * 100f).toInt().coerceIn(0, 35999)
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastDiagnosticHeadingMs >= 3000L) {
            DiagnosticLog.event(
                if (applySensor) "PHONE_SENSOR_HEADING" else "PHONE_SENSOR_IGNORED",
                "sensor_cdeg=${normalized?.times(100f)?.toInt() ?: -1} " +
                    "selected_cdeg=$currentHeadingCentiDeg"
            )
            lastDiagnosticHeadingMs = now
        }
    }

    /**
     * Sole entry point for GPS/network provider updates. A rejected fix must
     * not move the rider, request OSM tiles or trigger an off-route recalculation.
     * Keeping the previous accepted origin also preserves the ESP32 route
     * window when Android reports a one-off network location kilometres away.
     */
    fun updateDeviceLocation(location: Location, context: Context? = null) {
        val fix = LocationFixFilter.Fix(
            latitude = location.latitude,
            longitude = location.longitude,
            elapsedRealtimeMs = location.elapsedRealtimeNanos / 1_000_000L,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else Float.POSITIVE_INFINITY,
            provider = location.provider.orEmpty(),
            speedMetersPerSecond = if (location.hasSpeed()) location.speed else 0f
        )
        val receivedAtMs = SystemClock.elapsedRealtime()
        val decision = locationFixFilter.evaluate(fix, receivedAtMs)
        if (!decision.accepted) {
            Log.w("NavigationVM", "Location rejected: ${decision.reason} provider=${fix.provider} " +
                "accuracy=${fix.accuracyMeters.toInt()}m jump=${decision.distanceMeters.toInt()}m")
            return
        }
        lastAcceptedFixArrivalMs = receivedAtMs
        lastFixElapsedMs = fix.elapsedRealtimeMs
        lastFixAccuracyM = fix.accuracyMeters
        lastFixCourseDeg = if (location.hasBearing()) location.bearing else null
        if (receivedAtMs - lastDiagnosticLatencyMs >= 1000L) {
            lastDiagnosticLatencyMs = receivedAtMs
            DiagnosticLog.event("GPS_LATENCY",
                "age_ms=${receivedAtMs - fix.elapsedRealtimeMs} provider=${fix.provider} " +
                    "accuracy_m=${fix.accuracyMeters} speed_mps=${fix.speedMetersPerSecond}")
        }
        updateAcceptedDeviceLocation(
            latitude = location.latitude,
            longitude = location.longitude,
            speedMs = fix.speedMetersPerSecond,
            gpsBearingDeg = if (location.hasBearing()) location.bearing else null,
            bearingAccuracyDeg = if (android.os.Build.VERSION.SDK_INT >= 26 &&
                location.hasBearingAccuracy()) location.bearingAccuracyDegrees else null,
            context = context
        )
    }

    private fun updateAcceptedDeviceLocation(
        latitude: Double,
        longitude: Double,
        speedMs: Float,
        gpsBearingDeg: Float?,
        bearingAccuracyDeg: Float?,
        context: Context?
    ) {
        if (context != null) navigationMapsContext = context.applicationContext
        hasFirstFix = true
        _currentLocation.value = Pair(latitude, longitude)
        _voiceLocation.value = latitude to longitude
        val now = SystemClock.elapsedRealtime()
        lastLocationElapsedMs = now

        lastGpsSpeedMs = speedMs
        val speedZero = speedMs < 0.8f
        if (speedZero) {
            currentSpeedDeciKph = 0
        } else {
            currentSpeedDeciKph = (speedMs * 36f).toInt().coerceAtLeast(0)
        }

        val displacementM = if (prevLat != null && prevLon != null)
            calculateDistanceMeters(prevLat!!, prevLon!!, latitude, longitude)
        else 0.0
        val displacementCourse = if (displacementM >= 9.0)
            calculateBearingDeg(prevLat!!, prevLon!!, latitude, longitude)
        else null
        val travelCourse = NavigationHeadingPolicy.movingHeading(
            speedMs, gpsBearingDeg, displacementM, displacementCourse,
            bearingAccuracyDeg, lastFixAccuracyM)
        if (travelCourse != null) {
            currentHeadingCentiDeg = (travelCourse * 100f).toInt().coerceIn(0, 35999)
            androidRenderCourse = RenderCourseFix(lastFixElapsedMs, travelCourse.toDouble())
        } else if (speedMs < 2.0f) {
            androidRenderCourse = null
        }
        if (travelCourse != null) {
            // When the GNSS provider has no bearing, two real fixes still
            // establish a reliable travel direction for the next reroute.
            if (speedMs >= 3f) {
                lastReliableGpsBearing = travelCourse
                lastReliableGpsBearingMs = SystemClock.elapsedRealtime()
            }
        }
        rerouteStability.observeCourse(
            SystemClock.elapsedRealtime(), travelCourse, speedMs)
        // Log the course AFTER arbitration, not the previously selected
        // compass heading from before this GPS callback.
        if (now - lastDiagnosticFixMs >= 1000L) {
            DiagnosticLog.event("GPS_FIX",
                "provider_course=${gpsBearingDeg ?: "none"} speed_mps=$speedMs " +
                    "heading_cdeg=$currentHeadingCentiDeg source=${if (travelCourse != null) "movement" else "hold"}")
            lastDiagnosticFixMs = now
        }

        ReplayTraceRecorder.fix(latitude, longitude, speedMs, gpsBearingDeg, lastFixAccuracyM)
        prevLat = latitude
        prevLon = longitude

        if (context != null) {
            val distFromLastScene = calculateDistanceMeters(lastMapSceneLat, lastMapSceneLon, latitude, longitude)
            // Refresh the existing local MotoMap context earlier near a turn,
            // but never at the 200 ms snapshot cadence: map scenes are large.
            val refresh = MapSceneRefreshPolicy.limits(
                currentSnapshot?.maneuverName,
                currentSnapshot?.distanceToManeuverM ?: Long.MAX_VALUE,
                currentSnapshot?.roundaboutExit ?: 0)
            val sinceSceneMs = now - lastMapSceneSendTimeMs
            // Near an identified roundabout, refresh sooner as the motorcycle
            // enters the junction. Keep the ordinary rate limits elsewhere.
            if (sinceSceneMs >= refresh.minimumIntervalMs &&
                (distFromLastScene >= refresh.movementThresholdM ||
                    sinceSceneMs >= 25_000L)) {
                lastMapSceneSendTimeMs = now
                lastMapSceneLat = latitude
                lastMapSceneLon = longitude
                updateSpeedLimitAndMapScene(latitude, longitude, context)
            }
        }

        if (_isNavigating.value && !_hasArrived.value && activeDestination != null) {
            val reachedIndex = ValhallaRouteLocations.nextIndex(
                nextWaypointIndex, activeWaypoints.mapIndexed { i, stop -> reachedPoint(i, stop) },
                latitude, longitude)
            if (reachedIndex != nextWaypointIndex) {
                nextWaypointIndex = reachedIndex
                clearSmartStops()
                publishPendingWaypoint()
                publishActiveRouteOverview()
                waypointNoticeIndex = nextWaypointIndex
                waypointNoticeTotal = activeWaypoints.size
                waypointNoticeStartedMs = SystemClock.elapsedRealtime()
                Log.i("NavigationVM", "Tappa completata: $nextWaypointIndex/${activeWaypoints.size}")
                DiagnosticLog.event("WAYPOINT_REACHED",
                    "index=$nextWaypointIndex total=${activeWaypoints.size}")
                ReplayTraceRecorder.waypointReached(nextWaypointIndex, activeWaypoints.size)
                try { saveTourCheckpoint(paused = false) } catch (e: Exception) {
                    DiagnosticLog.event("TOUR_CHECKPOINT_ERROR", e.javaClass.simpleName)
                }
            }
            val destination = requireNotNull(activeDestination)
            val endpoint = activeStreetDestination ?: (destination.latitude to destination.longitude)
            val distanceToEnd = calculateDistanceMeters(
                latitude, longitude, endpoint.first, endpoint.second)
            // Avoid recomputing the entire remaining geometry while far away.
            val remainingRoadMeters = if (distanceToEnd <= 50.0 &&
                nextWaypointIndex >= activeWaypoints.size) {
                updateManeuverAndDistance(latitude, longitude)?.remainingDistanceM
                    ?: Long.MAX_VALUE
            } else Long.MAX_VALUE
            if (arrivalDetector.update(
                    distanceToEnd, remainingRoadMeters,
                    activeWaypoints.size - nextWaypointIndex,
                    SystemClock.elapsedRealtime())) {
                _hasArrived.value = true
                clearActiveItineraryEditor()
                analyseSpeedPackRoute(null)
                offRouteFixCount = 0
                rerouteJob?.cancel()
                rerouteJob = null
                rerouteInProgress = false
                val arrived = currentSnapshot?.copy(
                    stateName = "arrived",
                    maneuverName = "arrive",
                    remainingDistanceM = 0L,
                    remainingDurationS = 0L,
                    distanceToManeuverM = 0L,
                    routeProgressM = currentSnapshot?.totalDistanceM ?: 0L,
                    instructionText = "Destinazione raggiunta"
                )
                if (arrived != null) {
                    currentSnapshot = arrived
                    sendNavigationSnapshotWithStops(arrived)
                }
                if (destination.displayArea == "Tour circolare") {
                    try { discardTourCheckpoint() } catch (e: Exception) {
                        DiagnosticLog.event("TOUR_CHECKPOINT_ERROR",
                            "arrival " + e.javaClass.simpleName)
                    }
                }
                Log.i("NavigationVM", "Final destination reached")
            } else {
                checkOffRouteAndRecalculate(latitude, longitude)
            }
        }
    }

    private fun calculateBearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val deltaLambda = Math.toRadians(lon2 - lon1)

        val y = Math.sin(deltaLambda) * Math.cos(phi2)
        val x = Math.cos(phi1) * Math.sin(phi2) - Math.sin(phi1) * Math.cos(phi2) * Math.cos(deltaLambda)
        val theta = Math.atan2(y, x)
        val bearingDeg = Math.toDegrees(theta).toFloat()
        return (bearingDeg % 360f + 360f) % 360f
    }

    private fun updateSpeedLimitAndMapScene(lat: Double, lon: Double, context: Context) {
        refreshAndroidRoadContext(lat, lon, context)
        if (mapSceneUpdateJob?.isActive == true) return
        mapSceneUpdateJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val latE6 = (lat * 1e6).roundToInt()
                val lonE6 = (lon * 1e6).roundToInt()
                val deltaE6 = 5000

                val segments = try {
                    getOrCreateRepo(context).loadFromRegionalFiles(
                        queryMinLatE6 = latE6 - deltaE6,
                        queryMinLonE6 = lonE6 - deltaE6,
                        queryMaxLatE6 = latE6 + deltaE6,
                        queryMaxLonE6 = lonE6 + deltaE6,
                        shadowSource = "ble_context")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastSpeedLimitKph = 0
                    throw e
                }

                // Publish already cached vector geometry immediately; fetching a
                // missing tile must never block a display update for ~minutes.
                val usable = segments.filter { it.roadClass in 0..3 && it.points.size >= 2 }
                // No usable road means unknown for BOTH V4 and Next. This
                // is independent of retaining the last drawable road scene.
                lastSpeedLimitKph = RoadSpeedLimit.select(usable) { a, b ->
                    distanceToSegmentMeters(lat, lon, a, b)
                }
                val closestMeters = usable.minOfOrNull { seg ->
                    seg.points.minOf { pt ->
                        calculateDistanceMeters(lat, lon, pt.latitudeE6 / 1e6, pt.longitudeE6 / 1e6)
                    }
                } ?: Double.POSITIVE_INFINITY
                DiagnosticLog.event("OSM_CONTEXT", "segments=${segments.size} usable=${usable.size} " +
                    "nearest_m=${if (closestMeters.isFinite()) closestMeters.toInt() else -1}")

                val roadPolylines = mutableListOf<MotoBLEMapRoadPolyline>()

                if (segments.isNotEmpty()) {
                    // This trial deliberately leaves layer/grade filtering OFF.
                    // Read the whole local graph even after leaving the route.
                    val contextRoads = segments.filter { it.roadClass in 0..3 && it.points.size >= 2 }
                    val nearbyRoute = currentGeometry?.let { geometry ->
                        RouteGeometryWindow.around(geometry, lat, lon,
                            routeProgressMatcher.matchedProgressMeters()).points
                    }.orEmpty()
                    val upcoming = RoadContextUpcoming.ahead(
                        nearbyRoute, lat, lastGpsSpeedMs, lastFixAccuracyM)
                    // Multi-way OSM detection and scene allocation are independent.
                    // Neither can remove the GPS-local reserve.
                    val analysis = RoadContextJunctions.analyze(
                        contextRoads, lat, lon, upcoming, nearbyRoute)
                    // MotoMap's genuine OSM topology always wins. The
                    // OpenFreeMap fallback only uses matching geometry endpoints,
                    // never invented OSM identifiers or arbitrary crossings.
                    val ofm = if (analysis.focus == null &&
                        contextRoads.any { it.osmWayId == null && it.nodeIds.isEmpty() }) {
                        OpenFreeMapRoundaboutGeometry.analyze(
                            contextRoads, lat, lon, upcoming)
                    } else null
                    val focus = analysis.focus ?: ofm?.focus
                    if (ofm != null) {
                        DiagnosticLog.event("OFM_RING",
                            "edges=${ofm.edges} loops=${ofm.circuits} rejected=${ofm.rejected} " +
                            "focus=${if (ofm.focus != null) 1 else 0} " +
                            "exits=${ofm.focus?.exits?.size ?: 0}")
                    }
                    val sceneSelection = RoadContextSceneSelector.select(
                        contextRoads, focus, lat, lon, upcoming, nearbyRoute)
                    sceneSelection.drawn.forEach { drawn ->
                        roadPolylines.add(MotoBLEMapRoadPolyline(
                            roadClass = drawn.road.roadClass, points = drawn.points))
                    }
                    DiagnosticLog.event("OSM_EXIT_CONT",
                        "ways=" + sceneSelection.continuedExitWays +
                        " branches=" + sceneSelection.continuedExitBranches +
                        " exits_sent=" +
                        sceneSelection.count(RoadContextSceneSelector.Role.EXIT) +
                        " slots=" + sceneSelection.slots +
                        " points=" + sceneSelection.points)
                    DiagnosticLog.event("OSM_RING",
                        "candidates=" + (analysis.candidates + (ofm?.circuits ?: 0)) +
                        " qualified=" + (analysis.qualified + (if (ofm?.focus != null) 1 else 0)) +
                        " osm_tagged=" + (analysis.focus?.osmTagged ?: false) +
                        " focus=" + (focus?.key ?: "none") +
                        " score=" + (focus?.confidence ?: 0) +
                        " circularity_pct=" + (focus?.circularity?.times(100)?.toInt() ?: -1) +
                        " perimeter_m=" + (focus?.perimeterM?.toInt() ?: -1) +
                        " gps_m=" + (focus?.gpsDistanceM?.toInt() ?: -1) +
                        " ahead_m=" + (focus?.upcomingDistanceM?.takeIf { it.isFinite() }?.toInt() ?: -1) +
                        " route_gap_m=" + (focus?.forwardRouteDistanceM?.takeIf { it.isFinite() }?.toInt() ?: -1) +
                        " route_overlap_m=" + (focus?.forwardRouteOverlapM?.toInt() ?: 0) +
                        " route_along_m=" + (focus?.forwardRouteAlongM?.takeIf { it.isFinite() }?.toInt() ?: -1) +
                        " exit_ways=" + (focus?.rawExitWays ?: 0) +
                        " branches=" + (focus?.distinctExitBranches ?: 0) +
                        " prioritized=" + (focus?.exits?.size ?: 0) +
                        " excluded=" + analysis.excluded.entries.joinToString(",") {
                            it.key + ":" + it.value
                        })
                    // DiagnosticLog truncates each entry to 240 characters.
                    // Keep search budgets and rejection causes in short,
                    // separate events rather than appending to OSM_RING.
                    DiagnosticLog.event("OSM_RING_SEARCH",
                        "roads=${contextRoads.size} " +
                        "osm_ways=${contextRoads.count { it.junctionKind in 1..2 }} " +
                        "edges=${analysis.graphSelectedEdges}/${analysis.graphEligibleEdges} " +
                        "starts=${analysis.dfsStartEdges} " +
                        "states=${analysis.dfsStates} " +
                        "candidates=${analysis.candidates} " +
                        "qualified=${analysis.qualified} " +
                        "cap_edges=${analysis.graphEligibleEdges > analysis.graphSelectedEdges} " +
                        "cap_dfs=${analysis.searchLimitHit} " +
                        "cap_candidates=${analysis.candidateLimitHit}")
                    DiagnosticLog.event("OSM_RING_REJECT",
                        "shape=${analysis.excluded["shape"] ?: 0} " +
                        "closure=${analysis.excluded["shape_closure"] ?: 0} " +
                        "length=${analysis.excluded["shape_length"] ?: 0} " +
                        "diameter=${analysis.excluded["shape_diameter"] ?: 0} " +
                        "circularity=${analysis.excluded["shape_circularity"] ?: 0} " +
                        "far=${analysis.excluded["far"] ?: 0} " +
                        "confidence=${analysis.excluded["confidence"] ?: 0} " +
                        "no_exits=${analysis.excluded["confidence_no_exits"] ?: 0} " +
                        "class0=${analysis.excluded["confidence_class0"] ?: 0}")
                    DiagnosticLog.event("OSM_SCENE_POLICY",
                        "focus=" + (sceneSelection.count(RoadContextSceneSelector.Role.RING) +
                            sceneSelection.count(RoadContextSceneSelector.Role.EXIT)) +
                        " exits_sent=" + sceneSelection.count(RoadContextSceneSelector.Role.EXIT) +
                        " gps=" + sceneSelection.count(RoadContextSceneSelector.Role.GPS) +
                        " upcoming=" + sceneSelection.count(RoadContextSceneSelector.Role.UPCOMING) +
                        " extra=" + sceneSelection.count(RoadContextSceneSelector.Role.EXTRA) +
                        " offroute_gps=" + sceneSelection.offRouteGpsRoads +
                        " focus_pts=" + ((sceneSelection.pointCounts[RoadContextSceneSelector.Role.RING] ?: 0) +
                            (sceneSelection.pointCounts[RoadContextSceneSelector.Role.EXIT] ?: 0)) +
                        " gps_pts=" + (sceneSelection.pointCounts[RoadContextSceneSelector.Role.GPS] ?: 0) +
                        " route_local=" + sceneSelection.nearRouteRoadsDrawn +
                        " secondary_rings_closed=" + sceneSelection.secondaryClosedRings +
                        " upcoming_pts=" + (sceneSelection.pointCounts[RoadContextSceneSelector.Role.UPCOMING] ?: 0) +
                        " omitted=" + sceneSelection.roadsNotDrawn +
                        " total=" + sceneSelection.slots + "/" + sceneSelection.points)

                }

                // An unavailable map tile must not erase a valid scene that
                // is already being displayed. Wait for real OSM data.
                if (roadPolylines.isEmpty()) {
                    DiagnosticLog.event("OSM_EMPTY", "segments=${segments.size}")
                    Log.w("NavigationVM", "No road context for $lat,$lon: cached segments=${segments.size}")
                    return@launch
                }

                val viewOrigin = GeoPointE6(latE6, lonE6)
                lastMapSceneRevision = maxOf(lastMapSceneRevision + 1, System.currentTimeMillis() / 1000)
                val scene = MotoBLEMapScene(
                    coordinateSystem = 2,
                    sceneRevision = lastMapSceneRevision,
                    viewOrigin = viewOrigin,
                    radiusM = 500,
                    roads = roadPolylines,
                    buildings = emptyList()
                )

                Log.i("NavigationVM", "Context BLE TRIAL(20/160): roads=${roadPolylines.size} points=${roadPolylines.sumOf { it.points.size }} sourceSegments=${segments.size}")
                DiagnosticLog.event("BLE_MAP_SCENE",
                    "revision=$lastMapSceneRevision roads=${roadPolylines.size} points=${roadPolylines.sumOf { it.points.size }} " +
                        "candidates=${segments.size} capacity=20/160")
                ReplayTraceRecorder.scene(scene)
                bleManager.sendMapScene(scene)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("NavigationVM", "Error updating map scene and speed limit: ${e.message}")
            }
        }
    }

    /** Only route-preview user action may begin this download. */
    suspend fun corridorTileCount(context: Context): Int {
        val selected = _routeOptions.value.getOrNull(_selectedRouteIndex.value) ?: return -1
        val result=withContext(Dispatchers.IO) {
            val job=kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
            try {
                val next=com.motogps.android.map.next.Mn08Shadow
                if(next.autonomous) {
                    if(componentImportBlocked()) return@withContext -3
                    val evidence=com.motogps.android.map.NextRouteCoverage.check(selected.rawRouteJson) { box ->
                        if(job?.isActive==false || componentImportBlocked() ||
                            _routeOptions.value.getOrNull(_selectedRouteIndex.value)!==selected) null
                        else next.coverageRoads(box.w,box.s,box.e,box.n)
                    }
                    DiagnosticLog.event("MN11_1_COVERAGE","state=$evidence")
                    when(evidence) {
                        com.motogps.android.map.NextRouteCoverage.State.COVERED_SAMPLES -> 0
                        com.motogps.android.map.NextRouteCoverage.State.MISSING_SAMPLE -> -2
                        com.motogps.android.map.NextRouteCoverage.State.UNKNOWN -> -3
                    }
                } else {
                    val plan=OpenFreeMapRouteCorridor.plan(selected.rawRouteJson)
                    if(plan.isEmpty()) -1 else OpenFreeMapRouteCorridor.missing(context.applicationContext,plan).size
                }
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                DiagnosticLog.event("OFM_CORRIDOR_ERROR","plan: "+e.javaClass.simpleName)
                -1
            }
        }
        return if(_routeOptions.value.getOrNull(_selectedRouteIndex.value)===selected) result else -3
    }

    fun downloadOpenFreeMapFreeArea(context: Context) {
        if (!_freeNavigation.value || !freeMapForeground || _isNavigating.value ||
            _isLoading.value || _isDownloadingMap.value || _photonImporting.value ||
            _valhallaImporting.value || com.motogps.android.map.next.Mn08Shadow.autonomous) return
        val now = SystemClock.elapsedRealtime()
        if (!hasFirstFix || NavigationFixFreshness.isStaleWithSkewTolerance(hasFirstFix, now-lastFixElapsedMs) ||
            lastGpsSpeedMs !in 0f..0.3f) {
            _downloadStatus.value = "Zona libera: fermati e attendi un fix GPS valido"
            return
        }
        val (lat, lon) = currentLocation.value
        val app = context.applicationContext
        mapMutation.start(viewModelScope, MapMutationGate.Kind.DOWNLOAD) {
            _downloadProgress.value = 0f
            _downloadStatus.value = "Zona libera: verifica copertura"
            try {
                val tiles = withContext(Dispatchers.IO) {
                    OpenFreeMapRouteCorridor.missing(app, OpenFreeMapRouteCorridor.planArea(lat, lon))
                }
                DiagnosticLog.event("OFM_FREE_AREA", "phase=start missing=${tiles.size}")
                withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext()[Job]
                    val check: () -> Unit = { job?.ensureActive() }
                    OpenFreeMapRouteCorridor.download(app, tiles, check) { done, total, bytes ->
                        check()
                        _downloadProgress.value = done.toFloat() / total.coerceAtLeast(1)
                        _downloadStatus.value = "Zona libera: $done/$total tile, ${bytes / 1024} KiB"
                    }
                }
                _downloadProgress.value = 1f
                _downloadStatus.value = if (tiles.isEmpty()) "Zona libera: già in cache"
                    else "Zona libera: ${tiles.size} nuove tile"
                DiagnosticLog.event("OFM_FREE_AREA", "phase=complete tiles=${tiles.size}")
                refreshSavedMaps(app)
                if (_freeNavigation.value && freeMapForeground && hasFirstFix) {
                    // Re-read the current fix, not the original download centre.
                    androidRoadAttemptMs = 0L
                    androidRoadSuccessMs = 0L
                    val (newLat, newLon) = currentLocation.value
                    updateSpeedLimitAndMapScene(newLat, newLon, app)
                }
            } catch (e: CancellationException) {
                _downloadStatus.value = "Zona libera: download interrotto"
                DiagnosticLog.event("OFM_FREE_AREA", "phase=cancelled")
                throw e
            } catch (e: Exception) {
                _downloadStatus.value = "Zona libera: download non completato"
                DiagnosticLog.event("OFM_FREE_AREA", "phase=error type=${e.javaClass.simpleName}")
            }
        }
    }

    fun downloadOpenFreeMapCorridor(context: Context) {
        if (_isDownloadingMap.value || _photonImporting.value || _valhallaImporting.value) return
        val selected = _routeOptions.value.getOrNull(_selectedRouteIndex.value) ?: return
        val appContext = context.applicationContext
        mapMutation.start(viewModelScope, MapMutationGate.Kind.DOWNLOAD) {
            _downloadProgress.value = 0f
            try {
                val tiles = withContext(Dispatchers.IO) {
                    OpenFreeMapRouteCorridor.missing(
                        appContext, OpenFreeMapRouteCorridor.plan(selected.rawRouteJson)
                    )
                }
                _downloadStatus.value = "Corridoio: ${tiles.size} tile da scaricare"
                DiagnosticLog.event("OFM_CORRIDOR", "start missing=${tiles.size}")
                withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext()[Job]
                    val check: () -> Unit = { job?.ensureActive() }
                    OpenFreeMapRouteCorridor.download(appContext, tiles, check) { done, total, bytes ->
                        check()
                        _downloadProgress.value = done.toFloat() / total.coerceAtLeast(1)
                        _downloadStatus.value = "Corridoio ${done}/${total} tile, ${bytes / 1024} KiB"
                    }
                }
                _downloadProgress.value = 1f
                _downloadStatus.value = "Corridoio salvato: ${tiles.size} nuove tile"
                DiagnosticLog.event("OFM_CORRIDOR", "complete tiles=${tiles.size}")
                refreshSavedMaps(appContext)
                if (hasFirstFix) {
                    val (lat, lon) = currentLocation.value
                    updateSpeedLimitAndMapScene(lat, lon, appContext)
                }
            } catch (e: CancellationException) {
                _downloadStatus.value = "Download corridoio interrotto"
                throw e
            } catch (e: Exception) {
                _downloadStatus.value = "Errore corridoio: ${e.message}"
                DiagnosticLog.event("OFM_CORRIDOR_ERROR", e.message.orEmpty())
            }
        }
    }

    private fun parseManeuverType(typeStr: String, modifierStr: String): String {
        val combined = "$typeStr $modifierStr".lowercase(Locale.ROOT)
        return when {
            combined.contains("uturn") || combined.contains("u_turn") || combined.contains("u-turn") -> "u_turn"
            combined.contains("roundabout") || combined.contains("rotary") -> "roundabout"
            combined.contains("arrive") || combined.contains("finish") || combined.contains("destination") -> "arrive"
            combined.contains("left") -> {
                if (combined.contains("slight") || combined.contains("keep")) "keep_left" else "turn_left"
            }
            combined.contains("right") -> {
                if (combined.contains("slight") || combined.contains("keep")) "keep_right" else "turn_right"
            }
            else -> "continue"
        }
    }

    private fun updateManeuverAndDistance(lat: Double, lon: Double): MotoBLENavigationSnapshot? {
        val baseSnapshot = currentSnapshot ?: return null
        // Keep progress on the current route monotonic across parallel roads
        // and roundabouts. The old closest-segment search could jump to a
        // previously traversed edge and make both distances increase.
        val travelHeading = if (lastGpsSpeedMs >= 3f &&
            SystemClock.elapsedRealtime() - lastReliableGpsBearingMs in 0L..3_000L)
            lastReliableGpsBearing else null
        val rawRemainingMeters = routeProgressMatcher.remaining(
            lat, lon, travelHeading, lastGpsSpeedMs)
            ?: baseSnapshot.remainingDistanceM
        // Do not let a nearest-segment snap at an intersection consume
        // 20-30m instantaneously and make the next turn disappear early.
        val remainingMeters = routeDistanceGuard.stabilize(
            rawRemainingMeters, lat, lon)
        val snapshot = baseSnapshot.copy(
            remainingDistanceM = remainingMeters,
            remainingDurationS = turnPlan.remainingDurationS(remainingMeters)
                ?: baseSnapshot.remainingDurationS,
            routeProgressM = (turnPlan.totalShapeMeters - remainingMeters)
                .coerceAtLeast(0.0).toLong()
        )

        // The next maneuver comes from Valhalla's explicit road geometry.
        // Its distance is measured along the same polyline used for the
        // existing destination-distance calculation, never as a straight
        // GPS-to-intersection shortcut.
        val upcoming = turnPlan.next(remainingMeters)
        // Private replay-only evidence. Same accepted fix, no reroute/
        // matching/heading change; inert when GPS recording is OFF.
        ReplayTraceRecorder.progress(
            lat, lon, baseSnapshot.routeToken, baseSnapshot.routeGeneration,
            lastGpsSpeedMs, travelHeading, rawRemainingMeters, remainingMeters,
            routeProgressMatcher.lastMatchEvidence, upcoming,
            turnPlan.totalShapeMeters)
        if (upcoming != null) {
            val step = upcoming.action
            val instrText = if (step.roadName.isNotBlank())
                "${step.roadName}\n${step.instruction}" else step.instruction
            return snapshot.copy(
                maneuverName = step.type,
                maneuverID = step.index,
                distanceToManeuverM = upcoming.meters,
                roundaboutExit = step.roundaboutExit,
                instructionText = instrText
            )
        }

        // No actionable Valhalla maneuver remains. Do NOT resurrect the
        // deprecated three-vertex bearing heuristic from the OSRM era: it
        // invented turns at road bends and caused inaccurate ESP32 arrows.
        // The destination distance remains updated independently.
        return snapshot.copy(
            maneuverName = "continue",
            maneuverID = 0L,
            distanceToManeuverM = 0L,
            roundaboutExit = 0,
            instructionText = ""
        )
    }

    fun importPhotonIndex(context: Context, uri: Uri) {
        if (componentImportBlocked()) return
        viewModelScope.launch {
            _photonImporting.value = true
            _photonStatus.value = "Importazione Photon offline..."
            try {
                val installed = withContext(Dispatchers.IO) {
                    OfflinePhotonPlaceSearch.install(context.applicationContext, uri) { copied ->
                        _photonStatus.value = "Photon: copiati " + (copied / 1048576L) + " MiB"
                    }
                }
                _photonInstalledBytes.value = installed
                _photonStatus.value = "Indice Photon offline installato"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _photonStatus.value = "Importazione Photon fallita: " + e.message
            } finally {
                _photonImporting.value = false
            }
        }
    }

    fun deletePhotonIndex(context: Context) {
        if (componentImportBlocked()) return
        mapMutation.start(viewModelScope, MapMutationGate.Kind.PURGE) {
            try {
                withContext(Dispatchers.IO) {
                    val removed = OfflinePhotonPlaceSearch.delete(context.applicationContext)
                    _photonInstalledBytes.value = if (removed) 0L
                        else OfflinePhotonPlaceSearch.file(context).length()
                    _photonStatus.value = if (removed) "Indice Photon eliminato"
                        else "Impossibile eliminare l'indice Photon"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _photonStatus.value = "Eliminazione fallita: " + e.message
            }
        }
    }

    fun importValhallaGraph(context: Context, uri: Uri) {
        if (componentImportBlocked()) return
        val appContext = context.applicationContext
        valhallaCancel.set(false)
        valhallaJob = viewModelScope.launch {
            _valhallaImporting.value = true
            _valhallaStatus.value = "Importazione grafo: lettura archivio..."
            try {
                withContext(Dispatchers.IO) {
                    ValhallaGraphImporter.install(appContext, uri, { bytes ->
                        _valhallaStatus.value =
                            "Importazione grafo: " + (bytes / 1_000_000L) + " MB elaborati"
                    }, { valhallaCancel.get() || _isNavigating.value })
                }
                _valhallaInstalledBytes.value =
                    OfflineValhallaRouter.tileFile(appContext).length()
                _valhallaStatus.value = "Grafo Valhalla importato. Puoi provare la navigazione."
            } catch (e: CancellationException) {
                _valhallaStatus.value = "Importazione grafo annullata"
                throw e
            } catch (e: Exception) {
                _valhallaStatus.value = "Importazione grafo fallita: " + e.message
            } finally {
                _valhallaImporting.value = false
                valhallaJob = null
            }
        }
    }

    fun cancelValhallaImport() {
        valhallaCancel.set(true)
        _valhallaStatus.value = "Annullamento richiesto..."
    }

    fun deleteValhallaGraph(context: Context) {
        if (componentImportBlocked()) return
        mapMutation.start(viewModelScope, MapMutationGate.Kind.PURGE) {
            try {
                withContext(Dispatchers.IO) {
                    OfflineValhallaRouter.close()
                    val file = OfflineValhallaRouter.tileFile(context.applicationContext)
                    val deleted = !file.exists() || file.delete()
                    _valhallaInstalledBytes.value = if (deleted) 0L else file.length()
                    _valhallaStatus.value = if (deleted) "Grafo Valhalla eliminato"
                        else "Impossibile eliminare il grafo Valhalla"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _valhallaStatus.value = "Eliminazione fallita: " + e.message
            }
        }
    }

    fun cancelMapDownload() {
        if (mapMutation.kind() == MapMutationGate.Kind.PURGE) {
            _downloadStatus.value = "Pulizia cache in corso: attendi il completamento"
            return
        }
        mapMutation.cancel { kind ->
            _downloadStatus.value = if (kind == MapMutationGate.Kind.DOWNLOAD) {
                if (_downloadStatus.value?.startsWith("Zona libera:") == true)
                    "Zona libera: annullamento..." else "Annullamento download..."
            } else "Annullamento importazione..."
        }
    }

    @Synchronized private fun getOrCreateRepo(context: Context): HybridMapRepository {
        val existing = cachedMapRepo
        if (existing != null) return existing
        return HybridMapRepository(context.applicationContext).also { cachedMapRepo = it }
    }

    private fun componentImportBlocked(): Boolean =
        _freeNavigation.value || _isNavigating.value || _isLoading.value || _isDownloadingMap.value ||
            _photonImporting.value || _valhallaImporting.value

    private fun importStandaloneComponent(context: Context, label: String,
        install: (Context, () -> Boolean) -> Unit) {
        if (componentImportBlocked()) {
            _errorMessage.value = "Arrestare navigazione, calcolo e altre importazioni"
            return
        }
        mapMutation.start(viewModelScope, MapMutationGate.Kind.IMPORT) {
            _downloadProgress.value = 0f
            _downloadStatus.value = "Importazione $label..."
            try {
                withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext()[Job]
                    install(context.applicationContext) { job?.isActive == false }
                }
                invalidateRoadDna()
                _downloadProgress.value = 1f
                _downloadStatus.value = "$label installato"
            } catch (e: CancellationException) {
                _downloadStatus.value = "Importazione $label annullata"
                throw e
            } catch (e: Exception) {
                _downloadStatus.value = "Importazione $label fallita: ${e.message}"
                _errorMessage.value = _downloadStatus.value
            } finally {
                refreshSavedMaps(context)
            }
        }
    }

    fun importElevation(context: Context, uri: Uri) =
        importStandaloneComponent(context, "DEM") { app, cancelled ->
            com.motogps.android.routing.ValhallaElevationImporter.install(app, uri, cancelled)
        }

    fun importTouristIndex(context: Context, uri: Uri) =
        importStandaloneComponent(context, "DNA turistico") { app, cancelled ->
            OfflineTouristPlaceSearch.install(app, uri, cancelled)
        }

    fun importSpeedPack(context: Context, uri: Uri) =
        importStandaloneComponent(context, "SpeedPack") { app, cancelled ->
            SpeedPackIndex.install(app, uri, cancelled)
        }

    fun importRoadDnaIndex(context: Context, uri: Uri) {
        if (componentImportBlocked()) return
        mapMutation.start(viewModelScope, MapMutationGate.Kind.IMPORT) {
            _downloadProgress.value = 0f
            _downloadStatus.value = "Importazione DNA stradale..."
            try {
                val bytes = withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext()[Job]
                    RoadDnaRoadIndex.install(context.applicationContext, uri,
                        { job?.isActive == false }) { copied ->
                        _downloadStatus.value = "DNA stradale: ${copied / 1048576} MiB"
                    }
                }
                _roadIndexBytes.value = bytes
                _downloadProgress.value = 1f
                _downloadStatus.value = "DNA stradale installato"
            } catch (e: CancellationException) {
                _downloadStatus.value = "Importazione DNA stradale annullata"
                throw e
            } catch (e: Exception) {
                _downloadStatus.value = "DNA stradale: ${e.message}"
                _errorMessage.value = _downloadStatus.value
            }
        }
    }

    fun importUnifiedOfflinePack(context: Context, uri: Uri) {
        if (componentImportBlocked()) {
            _errorMessage.value = "Arrestare navigazione e altre importazioni"
            return
        }
        mapMutation.start(viewModelScope, MapMutationGate.Kind.IMPORT) {
            _photonImporting.value = true
            _valhallaImporting.value = true
            _downloadProgress.value = 0f
            _downloadStatus.value = "Verifica pacchetto offline..."
            try {
                withContext(Dispatchers.IO) {
                    val installerJob = coroutineContext[Job]
                    UnifiedOfflineMapImporter.install(
                        context.applicationContext, uri,
                        { message -> _downloadStatus.value = message },
                        { installerJob?.isActive == false }
                    )
                }
                refreshSavedMaps(context)
                cachedMapRepo?.clearTileCache()
                val (graphInstalled, photonInstalled, touristInstalled) = withContext(Dispatchers.IO) {
                    Triple(
                        OfflineValhallaRouter.hasTiles(context.applicationContext),
                        OfflinePhotonPlaceSearch.installed(context.applicationContext),
                        OfflineTouristPlaceSearch.installed(context.applicationContext)
                    )
                }
                if (!graphInstalled || !photonInstalled || !touristInstalled) {
                    throw java.io.IOException(
                        "Verifica finale: Valhalla, Photon o Road DNA non disponibile")
                }
                _roadDnaInstalledBytes.value =
                    OfflineTouristPlaceSearch.file(context.applicationContext).length()
                _roadIndexBytes.value = RoadDnaRoadIndex.file(context.applicationContext).length()
                invalidateRoadDna()
                _valhallaStatus.value = "Grafo Valhalla installato dal pacchetto unificato"
                _photonStatus.value = "Indice Photon installato dal pacchetto unificato"
                _downloadProgress.value = 1f
                _downloadStatus.value = "MotoMap, Photon, DNA turistico e stradale, DEM e Valhalla installati"
            } catch (e: CancellationException) {
                _downloadStatus.value = "Importazione pacchetto offline annullata"
                refreshSavedMaps(context)
                throw e
            } catch (e: Exception) {
                _downloadStatus.value = "Pacchetto non installato completamente: ${e.message}"
                _errorMessage.value = _downloadStatus.value
                refreshSavedMaps(context)
            } finally {
                _photonImporting.value = false
                _valhallaImporting.value = false
            }
        }
    }

    fun importOsmRoadPack(context: Context, uri: Uri) {
        if (componentImportBlocked()) {
            _errorMessage.value = if (_isNavigating.value) "Termina la navigazione prima di importare mappe"
                else "Un download mappe è già in corso"
            return
        }
        mapMutation.start(viewModelScope, MapMutationGate.Kind.IMPORT) {
            _downloadProgress.value = 0f
            _downloadStatus.value = "Importazione pacchetto strade OSM..."
            try {
                val tiles = withContext(Dispatchers.IO) {
                    MotomapPackImporter.install(context.applicationContext, uri) { count ->
                        _downloadStatus.value = "Importate $count tile OSM..."
                    }
                }
                cachedMapRepo?.clearTileCache()
                _downloadProgress.value = 1f
                _downloadStatus.value = "Pacchetto OSM importato: $tiles tile disponibili"
                refreshSavedMaps(context)
                val (lat, lon) = currentLocation.value
                if (hasFirstFix) updateSpeedLimitAndMapScene(lat, lon, context.applicationContext)
            } catch (e: CancellationException) {
                _downloadStatus.value = "Importazione OSM annullata"
                throw e
            } catch (e: Exception) {
                com.motogps.android.diagnostics.DiagnosticLog.event("OSM_IMPORT_ERROR", "${e.javaClass.simpleName}: ${e.message}")
                _downloadStatus.value = "Errore importazione OSM: ${e.message}"
                _errorMessage.value = _downloadStatus.value
            }
        }
    }

    fun refreshSavedMaps(context: Context) {
        val app = context.applicationContext
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                val photon = if (OfflinePhotonPlaceSearch.installed(app))
                    OfflinePhotonPlaceSearch.file(app).length() else 0L
                val valhalla = OfflineValhallaRouter.tileFile(app)
                    .let { if (it.isFile) it.length() else 0L }
                val roadDna = OfflineTouristPlaceSearch.file(app)
                    .let { if (it.isFile) it.length() else 0L }
                val roads = RoadDnaRoadIndex.file(app).let { if (it.isFile) it.length() else 0L }
                val dem = com.motogps.android.routing.ValhallaElevationImporter.installedBytes(app)
                val list = getOrCreateRepo(app).listSavedMaps()
                val speedPack = SpeedPackIndex.file(app).let { if (it.isFile) it.length() else 0L }
                listOf(photon, valhalla, roadDna, roads, dem, speedPack) to list
            }
            _photonInstalledBytes.value = snapshot.first[0]
            _valhallaInstalledBytes.value = snapshot.first[1]
            _roadDnaInstalledBytes.value = snapshot.first[2]
            _roadIndexBytes.value = snapshot.first[3]
            _elevationInstalledBytes.value = snapshot.first[4]
            _speedPackBytes.value = snapshot.first[5]
            _savedMaps.value = snapshot.second
        }
    }

    fun deleteOpenFreeMapCache(context:Context,name:String?) {
        if(componentImportBlocked()) {
            _errorMessage.value="Arresta navigazione, calcolo, download e importazioni prima di pulire la cache"
            return
        }
        mapMutation.start(viewModelScope, MapMutationGate.Kind.PURGE) {
            _downloadStatus.value="Pulizia cache OpenFreeMap"
            _downloadProgress.value=0f
            try {
                val result=withContext(Dispatchers.IO) { getOrCreateRepo(context).deleteOpenFreeMapCache(name) }
                _downloadStatus.value="Cache OpenFreeMap: ${result.removed} tile eliminate, ${result.failed} non eliminate"
                if(result.failed>0) _errorMessage.value=_downloadStatus.value
                refreshSavedMaps(context)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                _downloadStatus.value="Pulizia cache OpenFreeMap non completata"
                _errorMessage.value=_downloadStatus.value
                refreshSavedMaps(context)
            }
        }
    }

    fun deleteSavedMap(context: Context, fileName: String): Boolean {
        if(componentImportBlocked()) return false
        val result = getOrCreateRepo(context).deleteSavedMap(fileName)
        refreshSavedMaps(context)
        return result
    }

    // Approximate shortest distance to a polyline segment in local meters.
    private fun distanceToSegmentMeters(
        lat: Double, lon: Double, a: GeoPointE6, b: GeoPointE6
    ): Double {
        val scaleX = 111320.0 * kotlin.math.cos(Math.toRadians(lat))
        val scaleY = 111320.0
        val ax = (a.longitudeE6 / 1e6 - lon) * scaleX
        val ay = (a.latitudeE6 / 1e6 - lat) * scaleY
        val bx = (b.longitudeE6 / 1e6 - lon) * scaleX
        val by = (b.latitudeE6 / 1e6 - lat) * scaleY
        val dx = bx - ax
        val dy = by - ay
        val t = if (dx * dx + dy * dy > 0.001)
            (-(ax * dx + ay * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        else 0.0
        return kotlin.math.hypot(ax + t * dx, ay + t * dy)
    }

    private fun checkOffRouteAndRecalculate(latitude: Double, longitude: Double) {
        val dest = activeDestination ?: return
        val points = currentGeometry?.points ?: return
        if (points.size < 2 || rerouteInProgress || _activeItineraryBusy.value) return

        // Do not mistake distance to the destination for distance to the route.
        var distanceFromRoute = Double.POSITIVE_INFINITY
        for (i in 1 until points.size) {
            val distance = distanceToSegmentMeters(
                latitude, longitude, points[i - 1], points[i])
            if (distance < distanceFromRoute) {
                distanceFromRoute = distance
            }
        }
        val now = SystemClock.elapsedRealtime()
        val bearingIsFresh = now - lastReliableGpsBearingMs in 0L..3_000L
        // Unlike the closest edge of the entire polyline, this candidate
        // stays near the matched route progress and rejects ambiguous parallel
        // or crossing edges that also match the current travel direction.
        val reverseCandidate = routeProgressMatcher.reverseCandidate(
            latitude, longitude,
            if (bearingIsFresh) lastReliableGpsBearing else null,
            lastGpsSpeedMs)
        val reverseCourse = reverseCandidate != null
        // A rider can follow a later leg of this same route while the
        // progress matcher stays pinned to its former leg. Whole-route
        // proximity cannot detect that mismatch; require sustained, good
        // GNSS motion before considering a new Valhalla route.
        val stalledOnRoute = routeProgressStallPolicy.observe(
            currentSnapshot?.routeToken ?: 0L, now,
            latitude, longitude,
            routeProgressMatcher.matchedProgressMeters(),
            lastGpsSpeedMs,
            if (bearingIsFresh) lastReliableGpsBearing else null,
            lastFixAccuracyM, distanceFromRoute,
            routeProgressMatcher.distanceToMatchedCorridorMeters(
                latitude, longitude))
        // No arbitrary segment jump: reuse the established de-bounced
        // reroute path, mandatory stops and heading-aware route request.
        val farFromRoute = distanceFromRoute > 45.0
        if ((!farFromRoute && !reverseCourse && !stalledOnRoute) ||
            lastGpsSpeedMs < 1.5f ||
            rerouteStability.shouldDeferWhileTurning(
                now, distanceFromRoute, lastFixAccuracyM)) {
            offRouteFixCount = 0
            offRouteFirstFixMs = 0L
            return
        }
        if (now - lastOffRouteFixMs > 5_000L) {
            offRouteFixCount = 0
            offRouteFirstFixMs = 0L
        }
        if (offRouteFixCount == 0) offRouteFirstFixMs = now
        offRouteFixCount++
        lastOffRouteFixMs = now
        val minimumFixes = if (farFromRoute) 2 else 3
        val minimumDurationMs = if (farFromRoute) 1_500L else 2_000L
        if (offRouteFixCount < minimumFixes ||
            now - offRouteFirstFixMs < minimumDurationMs) return

        // New routes may initially snap onto the wrong nearby OSM edge.
        // Hold reverse-only triggers briefly after accepting a reroute;
        // substantial (>=100m) departures are never blocked.
        if (rerouteStability.shouldDefer(
                now, latitude, longitude, distanceFromRoute,
                !farFromRoute && !stalledOnRoute)) {
            offRouteFixCount = 0
            offRouteFirstFixMs = 0L
            return
        }

        // The public FOSSGIS online endpoint is a fair-use demo service:
        // leave more breathing room than the local embedded Valhalla graph.
        val usesOnline = lastRoutingProvider == "valhalla-online" ||
            (appContext ?: navigationMapsContext)?.let { !OfflineValhallaRouter.hasTiles(it) } == true
        val cooldownMs = if (usesOnline) 15_000L else 8_000L
        if (now - lastRecalculationTime < cooldownMs) return
        clearSmartStops()
        DiagnosticLog.event("REROUTE",
            "trigger off_route_m=${distanceFromRoute.toInt()} reverse=$reverseCourse " +
                "stalled=$stalledOnRoute speed_mps=$lastGpsSpeedMs " +
                "match_delta_m=${reverseCandidate?.progressDeltaMeters?.toInt() ?: -999}")
        lastRecalculationTime = now
        offRouteFixCount = 0
        offRouteFirstFixMs = 0L
        rerouteInProgress = true
        val sessionId = navigationSessionId
        val requestedStopIndex = nextWaypointIndex
        rerouteJob?.cancel()
        rerouteJob = viewModelScope.launch {
            try {
                val (snapshot, geometry, guidance, streetTargets) = withContext(Dispatchers.IO) {
                    performRoutingWithGeometry(dest, isReroute = true)
                }
                if (sessionId != navigationSessionId || _hasArrived.value || !_isNavigating.value ||
                    requestedStopIndex != nextWaypointIndex) return@launch
                updateStreetTargets(streetTargets)
                currentSnapshot = snapshot
                currentGeometry = geometry
                turnPlan = guidance
                DiagnosticLog.event("REROUTE",
                    "success provider=${lastRoutingProvider.orEmpty()} route_m=${snapshot.totalDistanceM}")
                routeDistanceGuard.reset()
                routeProgressMatcher.reset(geometry?.points.orEmpty())
                analyseSpeedPackRoute(geometry)
                routeProgressStallPolicy.onRouteChanged()
                // The IO reroute may have taken seconds. Never initialise a
                // new geometry using the old trigger fix.
                val (acceptedLat, acceptedLon) = currentLocation.value
                val refreshed = updateManeuverAndDistance(acceptedLat, acceptedLon)
                    ?: snapshot
                currentSnapshot = refreshed
                val matchM = routeProgressMatcher.matchedProgressMeters()
                val firstRoutePoint = geometry?.points?.firstOrNull()
                val originGapM = firstRoutePoint?.let {
                    calculateDistanceMeters(acceptedLat, acceptedLon,
                        it.latitudeE6 / 1e6, it.longitudeE6 / 1e6)
                }
                // Numeric diagnostics only: no GPS coordinates or route points.
                // Distinguish a fresh match near 0m from a premature loop snap.
                DiagnosticLog.event("REROUTE_INITIAL_MATCH",
                    "progress_m=${matchM?.toInt() ?: -1} " +
                        "origin_gap_m=${originGapM?.toInt() ?: -1} " +
                        "route_m=${snapshot.totalDistanceM} " +
                        "points=${geometry?.points?.size ?: 0}")
                rerouteStability.accepted(
                    SystemClock.elapsedRealtime(), acceptedLat, acceptedLon)
                _routingSource.value = lastRoutingProvider
                if (geometry != null) sendNearbyRouteGeometry(geometry)
                sendNavigationSnapshotWithStops(refreshed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DiagnosticLog.event("REROUTE_ERROR", e.message.orEmpty())
                Log.w("NavigationVM", "Route recalculation failed: ${e.message}")
            } finally {
                if (sessionId == navigationSessionId) rerouteInProgress = false
            }
        }
    }

    private fun calculateDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
                Math.sin(dLon / 2) * Math.sin(dLon / 2)
        val c = 2 * Math.atan2(Math.sqrt(a.coerceIn(0.0, 1.0)), Math.sqrt((1 - a).coerceAtLeast(0.0)))
        return r * c
    }

    private fun computeFnv1aRouteToken(routeId: String): Long {
        var hash = 2166136261L
        for (char in routeId.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (char.toInt() and 0xFF).toLong()
            hash = (hash * 16777619L) and 0xFFFFFFFFL
        }
        return if (hash == 0L) 1L else hash
    }

    /** One routing policy for preview, initial turn-by-turn, and reroutes.
     * Local graph always gets first attempt; network is only a Valhalla fallback.
     */
    private fun resolveRoute(
        originLat: Double, originLon: Double, place: PlaceSearchResult,
        isReroute: Boolean = false, bearing: Float? = null,
        waypoints: List<PlaceSearchResult> = _routeWaypoints.value,
        strictBearing: Boolean = false,
        offlineOnly: Boolean = false
    ): JSONObject {
        var localError = "nessuna regione Valhalla installata"
        var localAccessMismatch: ValhallaAccessMismatch? = null
        val preferences = _routePreferences.value
        val context = appContext ?: navigationMapsContext
        if (context != null && OfflineValhallaRouter.hasTiles(context)) {
            try {
                val result = OfflineValhallaRouter.route(
                    context, originLat, originLon, place.latitude, place.longitude,
                    isReroute, bearing, preferences,
                    waypoints.map { it.latitude to it.longitude }, strictBearing,
                    streetHints = waypoints.map { it.photonStreetHint } + place.photonStreetHint)
                if (result != null) {
                    DiagnosticLog.event("ROUTING_HYBRID","provider=offline validated=true")
                    Log.i("NavigationVM", "Routing: Valhalla offline")
                    return result
                }
                localError = "nessun percorso nel grafo locale"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                localError = e.message ?: "grafo locale non utilizzabile"
                localAccessMismatch = e as? ValhallaAccessMismatch
                DiagnosticLog.event("ROUTING_HYBRID","provider=offline rejected=$localError")
                Log.w("NavigationVM", "Local Valhalla unavailable: $localError")
            }
        }
        // The second attempt is deliberately offline-only. Never turn an
        // anomalous local reroute into a long public-server request.
        if (strictBearing) throw IllegalStateException(
            "Nessuna rotta offline disponibile con partenza orientata")
        if (offlineOnly) throw (localAccessMismatch ?: IllegalStateException(
            "Alternativa circolare non disponibile nel grafo locale"))
        return try {
            val result = OnlineValhallaRouter.route(
                originLat, originLon, place.latitude, place.longitude, isReroute, bearing,
                preferences, waypoints.map { it.latitude to it.longitude },
                strictBearing)
            DiagnosticLog.event("ROUTING_HYBRID","provider=online validated=true")
            Log.i("NavigationVM", "Routing: Valhalla online (local: $localError)")
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DiagnosticLog.event("ROUTING_HYBRID","provider=online rejected=${e.message}")
            // Preserve typed endpoint information only after both routing
            // attempts have failed. Never suggest replacing the GPS origin.
            if (!isReroute) {
                val access = (e as? ValhallaAccessMismatch)?.takeIf { it.locationIndex > 0 }
                    ?: localAccessMismatch?.takeIf { it.locationIndex > 0 }
                if (access != null) throw access
            }
            throw IllegalStateException(
                "Grafo locale: $localError; servizio di routing: ${e.message}. " +
                    "Controlla connessione o scarica la regione.", e)
        }
    }

    private fun fetchRouteOptions(place: PlaceSearchResult,
                                  stops: List<PlaceSearchResult>,
                                  origin: Pair<Double, Double>,
                                  offlineOnly: Boolean = false): List<RouteOption> {
        if (!hasFirstFix && previewOriginOverride == null)
            throw IllegalStateException("Attendi un fix GPS valido prima del calcolo")
        val (lat, lon) = origin
        val response = if (stops.any { it.smartStopRequest != null })
            checkedSmartRoute(lat to lon, place, stops, _routePreferences.value, false, null)
        else resolveRoute(lat, lon, place, waypoints = stops, offlineOnly = offlineOnly)
        AutomaticRouteHints.targets(response.getJSONObject("route"), stops)
        return listOf(routeOptionFromResponse(place, response))
    }

    private fun routeOptionFromResponse(place: PlaceSearchResult, response: JSONObject): RouteOption {
        val route = response.getJSONObject("route")
        val maneuvers = route.optJSONArray("maneuvers")
        val instructions = (0 until (maneuvers?.length() ?: 0)).map { i ->
            maneuvers!!.getJSONObject(i).optString("instruction", "")
        }.filter { it.isNotBlank() }
        val displayName = if (place.displayArea == "Tour circolare")
            "Tour circolare · distanza effettiva"
        else "Percorso Valhalla"
        return RouteOption(
            "valhalla-0",
            displayName,
            route.getLong("total_distance_m"), route.getLong("estimated_duration_s"),
            instructions, route)
    }

    private fun performRoutingWithGeometry(
        place: PlaceSearchResult, isReroute: Boolean = false,
        pendingOverride: List<PlaceSearchResult>? = null,
        transactionalEdit: Boolean = false,
        checkedOrigin: Pair<Double, Double>? = null,
        checkedPreferences: RoutePreferences? = null
    ): PlannedNavigation {
        if (!hasFirstFix)
            throw IllegalStateException("Fix GPS assente: impossibile navigare")
        val (originLat, originLon) = checkedOrigin ?: currentLocation.value
        // A moving route departure needs the same road-direction hint as a
        // reroute. Do not substitute the phone's magnetic compass at rest.
        val bearing = if (lastGpsSpeedMs >= 3f &&
            SystemClock.elapsedRealtime() - lastReliableGpsBearingMs in 0L..5_000L)
            lastReliableGpsBearing else null
        val pending = pendingOverride ?: if (isReroute)
            activeWaypoints.drop(nextWaypointIndex) else _routeWaypoints.value
        val constrained = pending.any { it.smartStopRequest != null }
        val initial = if (constrained) checkedSmartRoute(originLat to originLon, place, pending,
            checkedPreferences ?: _routePreferences.value, isReroute, bearing)
        else resolveRoute(originLat, originLon, place, isReroute, bearing, pending)
        // Only inspect an *actual* moving reroute. Route geometry can legitimately
        // lead backwards when a mandatory stop is behind the rider, so this is
        // a bounded candidate retry, never a forced waypoint skip or fabricated
        // green segment.
        val initialDirection = if (!constrained && isReroute && bearing != null)
            RerouteDepartureDirection.inspect(initial, originLat, originLon, bearing)
        else null
        val result = if (initialDirection?.isOpposite == true) {
            DiagnosticLog.event("REROUTE_START_DIRECTION",
                "phase=original course_deg=${bearing?.toInt()} " +
                    "route_deg=${initialDirection.departureBearingDegrees.toInt()} " +
                    "error_deg=${initialDirection.differenceDegrees.toInt()} " +
                    "snap_m=${initialDirection.snapDistanceMeters.toInt()} " +
                    "style=${_routePreferences.value.style} " +
                    "route_m=${initial.optJSONObject("route")?.optLong("total_distance_m") ?: -1} " +
                    "stops_pending=${pending.size}")
            val initialProvider = initial.optJSONObject("route")
                ?.optString("provider", "").orEmpty()
            // A second request to the public demo server would add potentially
            // tens of seconds to a reroute; retry only on the offline graph.
            val retry = if (initialProvider == "valhalla-local") {
                try {
                    resolveRoute(originLat, originLon, place, isReroute,
                        bearing, pending, strictBearing = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DiagnosticLog.event("REROUTE_START_DIRECTION",
                        "phase=retry_error type=${e.javaClass.simpleName}")
                    null
                }
            } else null
            val retryDirection = retry?.let {
                RerouteDepartureDirection.inspect(it, originLat, originLon, bearing)
            }
            val sameProvider = retry?.optJSONObject("route")
                ?.optString("provider", "") == initialProvider
            val useRetry = sameProvider && retryDirection != null &&
                RerouteDepartureDirection.preferRetry(initialDirection, retryDirection)
            DiagnosticLog.event("REROUTE_START_DIRECTION",
                "phase=decision choice=${if (useRetry) "retry" else "original"} " +
                    "retry_deg=${retryDirection?.departureBearingDegrees?.toInt() ?: -1} " +
                    "retry_error_deg=${retryDirection?.differenceDegrees?.toInt() ?: -1} " +
                    "retry_snap_m=${retryDirection?.snapDistanceMeters?.toInt() ?: -1} " +
                    "provider=$initialProvider stops_pending=${pending.size}")
            if (useRetry) requireNotNull(retry) else initial
        } else {
            initial
        }
        val provider = result.optJSONObject("route")
            ?.optString("provider", "Valhalla") ?: "Valhalla"
        val (snapshot, geometry) = parseMotoRouteResponse(
            result, originLat, originLon, place, requireExplicitGeometry = transactionalEdit || constrained)
        val route = result.getJSONObject("route")
        val targets = StreetHintRouting.readTargets(route, pending.size + 1) +
            AutomaticRouteHints.targets(route, pending)
        if (!transactionalEdit) lastRoutingProvider = provider
        return PlannedNavigation(
            snapshot, geometry, ValhallaTurnGuidance.fromRoute(route), targets, provider)
    }

    private fun parseMotoRouteResponse(
        jsonObject: JSONObject, originLat: Double, originLon: Double, place: PlaceSearchResult,
        requireExplicitGeometry: Boolean = false
    ): Pair<MotoBLENavigationSnapshot, MotoBLERouteGeometry?> {
    val protocolVersion = jsonObject.optInt("protocol_version", 1)
    if (protocolVersion != 1) {
        throw Exception("Versione del protocollo non valida: $protocolVersion")
    }

    val routeObj = jsonObject.getJSONObject("route")
    val totalDistanceM = routeObj.optLong("total_distance_m", routeObj.optDouble("totalDistanceM", 0.0).toLong())
    val totalDurationS = routeObj.optLong("estimated_duration_s", routeObj.optInt("totalDurationS", 0).toLong())
    val routeID = routeObj.optString("route_id", routeObj.optString("routeID", "route_${System.currentTimeMillis()}"))

    var maneuverName = "continue"
    var instruction = "Segui il percorso"
    val maneuversArray = routeObj.optJSONArray("maneuvers")
    if (maneuversArray != null && maneuversArray.length() > 0) {
        val firstManeuver = maneuversArray.getJSONObject(0)
        maneuverName = firstManeuver.optString("type", "continue")
        instruction = firstManeuver.optString("instruction", "Segui il percorso")
    }

    val routeToken = computeFnv1aRouteToken(routeID)

    // Keep ALL route vertices on Android; only the BLE display window is bounded.
    val pointsE6 = mutableListOf<GeoPointE6>()
    val geomArray = routeObj.optJSONArray("geometry_gcj02")
        ?: routeObj.optJSONArray("polyline")
        ?: routeObj.optJSONArray("coordinates")

    if (geomArray != null) {
        for (i in 0 until geomArray.length()) {
            val item = geomArray.optJSONObject(i)
            if (item != null) {
                val lat = item.optDouble("latitude_deg", item.optDouble("latitude", Double.NaN))
                val lon = item.optDouble("longitude_deg", item.optDouble("longitude", Double.NaN))
                if (!lat.isNaN() && !lon.isNaN()) {
                    pointsE6.add(GeoPointE6((lat * 1e6).roundToInt(), (lon * 1e6).roundToInt()))
                }
            } else {
                val coordArr = geomArray.optJSONArray(i)
                if (coordArr != null && coordArr.length() >= 2) {
                    val lon = coordArr.optDouble(0, Double.NaN)
                    val lat = coordArr.optDouble(1, Double.NaN)
                    if (!lat.isNaN() && !lon.isNaN()) {
                        pointsE6.add(GeoPointE6((lat * 1e6).roundToInt(), (lon * 1e6).roundToInt()))
                    }
                }
            }
        }
    }

    if (requireExplicitGeometry) {
        require(totalDistanceM > 0 && pointsE6.size >= 2 &&
            pointsE6.any { it != pointsE6.first() } &&
            pointsE6.all { it.latitudeE6 in -90_000_000..90_000_000 &&
                it.longitudeE6 in -180_000_000..180_000_000 }) {
            "Valhalla non ha restituito una geometria stradale valida"
        }
    }
    if (pointsE6.isEmpty()) {
        pointsE6.add(GeoPointE6((originLat * 1e6).roundToInt(), (originLon * 1e6).roundToInt()))
        pointsE6.add(GeoPointE6((place.latitude * 1e6).roundToInt(), (place.longitude * 1e6).roundToInt()))
    }

    val fullRoutePoints = pointsE6.toList()
    val viewOrigin = fullRoutePoints.first()
    var geometryDistanceM = 0.0
    for (i in 1 until fullRoutePoints.size) {
        val from = fullRoutePoints[i - 1]
        val to = fullRoutePoints[i]
        geometryDistanceM += calculateDistanceMeters(
            from.latitudeE6 / 1e6, from.longitudeE6 / 1e6,
            to.latitudeE6 / 1e6, to.longitudeE6 / 1e6
        )
    }
    Log.i("NavigationVM", "Route source: vertices=${fullRoutePoints.size} geometryMeters=${geometryDistanceM.toInt()} providerMeters=$totalDistanceM")

    val routeGeometry = MotoBLERouteGeometry(
        coordinateSystem = 2,
        routeToken = routeToken,
        routeGeneration = 1L,
        chunkIndex = 0,
        chunkCount = 1,
        firstPointIndex = 0,
        totalPointCount = fullRoutePoints.size,
        viewOrigin = viewOrigin,
        points = fullRoutePoints
    )

    val snapshot = MotoBLENavigationSnapshot(
        stateName = "navigating",
        networkName = "online",
        displayPageName = "navigation",
        maneuverName = maneuverName,
        trafficName = "free_flow",
        hasDestination = true,
        hasFix = hasFirstFix,
        gnssStale = false,
        offRoute = false,
        routeRequestInFlight = false,
        trafficRequestInFlight = false,
        routeToken = routeToken,
        routeGeneration = 1L,
        maneuverID = 1L,
        distanceToManeuverM = totalDistanceM,
        remainingDistanceM = totalDistanceM,
        remainingDurationS = totalDurationS,
        routeProgressM = 0L,
        totalDistanceM = totalDistanceM,
        speedDeciKPH = currentSpeedDeciKph,
        speedLimitKPH = lastSpeedLimitKph,
        headingCentiDegrees = currentHeadingCentiDeg,
        accuracyDecimeters = 50,
        crossTrackDecimeters = 0,
        roundaboutExit = 0,
        instructionText = instruction
    )

    return Pair(snapshot, routeGeometry)
    }

    fun setConnectionState(state: String) {
        _connectionState.value = state
        val isConnected = NavigationReconnectPolicy.isReady(state)
        if (isConnected) {
            // A fresh BLE handshake resets ESP32-side session state. Replaying only
            // the periodic maneuver snapshots can leave the display without its
            // route window after a reconnect (especially with intermediate stops).
            val replay = NavigationReconnectPolicy.actions(
                _isNavigating.value, _hasArrived.value,
                currentSnapshot != null, currentGeometry != null)
            if (replay.snapshot) {
                DiagnosticLog.event("BLE_NAV_RESYNC",
                    "session=${bleManager.getCurrentSessionId()} geometry=${replay.geometry} " +
                        "stops_pending=${activeWaypoints.size - nextWaypointIndex}")
                try {
                    if (replay.geometry) currentGeometry?.let { sendNearbyRouteGeometry(it) }
                    currentSnapshot?.let { sendNavigationSnapshotWithStops(it) }
                } catch (e: Exception) {
                    DiagnosticLog.event("BLE_NAV_RESYNC_ERROR",
                        "exception=${e.javaClass.simpleName}")
                    Log.w("NavigationVM", "Unable to restore BLE navigation session", e)
                }
            }
            startTelemetryLoop()
        } else {
            telemetryJob?.cancel()
            telemetryJob = null
        }
    }

    private fun startTelemetryLoop() {
        if (telemetryJob?.isActive == true) return
        telemetryJob = viewModelScope.launch {
            while (true) {
                delay(600)
                if (!_isNavigating.value &&
                    NavigationReconnectPolicy.isReady(_connectionState.value)) {
                    val confirmText = aiBleConfirmationText
                    val confirmUntil = aiBleConfirmationUntilMs
                    if (confirmText != null && SystemClock.elapsedRealtime() < confirmUntil) {
                        sendNavigationSnapshotWithStops(buildAiPlanningConfirmationSnapshot(confirmText))
                        continue
                    } else if (confirmText != null) {
                        aiBleConfirmationText = null
                        aiBleConfirmationUntilMs = 0L
                    }
                    val pageName = when (_currentDevicePage.value) {
                        1 -> "speedometer"
                        2 -> "heading"
                        3 -> "music"
                        else -> "idle"
                    }
                    val idleSnapshot = MotoBLENavigationSnapshot(
                        stateName = "idle",
                        networkName = "online",
                        displayPageName = pageName,
                        maneuverName = "none",
                        trafficName = "none",
                        hasDestination = false,
                        hasFix = hasFirstFix,
                        gnssStale = false,
                        offRoute = false,
                        routeRequestInFlight = false,
                        trafficRequestInFlight = false,
                        routeToken = 0L,
                        routeGeneration = 0L,
                        maneuverID = 0L,
                        distanceToManeuverM = 0L,
                        remainingDistanceM = 0L,
                        remainingDurationS = 0L,
                        routeProgressM = 0L,
                        totalDistanceM = 0L,
                        speedDeciKPH = currentSpeedDeciKph,
                        speedLimitKPH = lastSpeedLimitKph,
                        headingCentiDegrees = currentHeadingCentiDeg,
                        accuracyDecimeters = 50,
                        crossTrackDecimeters = 0,
                        roundaboutExit = 0,
                        instructionText = ""
                    )
                    sendNavigationSnapshotWithStops(idleSnapshot)
                }
            }
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }

    override fun onCleared() {
        stopFreeNavigation()
        activeSearchSignal?.cancel()
        roadDnaCancelSignal?.cancel()
        rerouteJob?.cancel()
        bleManager.close()
        super.onCleared()
    }
}

class NavigationViewModelFactory(private val context: Context) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(NavigationViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return NavigationViewModel(MotoBLEManager(context.applicationContext), context.applicationContext) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}