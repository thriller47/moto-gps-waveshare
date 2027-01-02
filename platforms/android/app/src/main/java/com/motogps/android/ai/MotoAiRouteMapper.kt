package com.motogps.android.ai

import com.motogps.android.diagnostics.AiPipelineTrace

import android.content.Context
import android.util.Log
import com.motogps.android.routing.CircularTourPlanner
import com.motogps.android.routing.OfflineValhallaRouter
import com.motogps.android.routing.OnlineValhallaRouter
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import com.motogps.android.routing.ValhallaRouteLocations
import com.motogps.android.viewmodel.ExplorerProfile
import com.motogps.android.viewmodel.ExplorerWeather
import com.motogps.android.viewmodel.HybridPlaceSearch
import com.motogps.android.viewmodel.PhotonOfflineRanking
import com.motogps.android.viewmodel.OfflineCoordinateSearch
import com.motogps.android.viewmodel.OfflinePhotonPlaceSearch
import com.motogps.android.viewmodel.OfflinePoiCategorySearch
import com.motogps.android.viewmodel.PhotonPlaceSearch
import com.motogps.android.viewmodel.ServicePoiCategoryFallback
import com.motogps.android.viewmodel.PlaceSearchResult
import java.text.Normalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

sealed interface MappedAiRouteAction {
    data class CircularTourPlan(
        val preferences: RoutePreferences,
        val distanceKm: Int,
        val orientationDegrees: Int,
        val explorerProfile: ExplorerProfile,
        val curvyLevel: CurvyLevel,
        val waypointQueries: List<String> = emptyList()
    ) : MappedAiRouteAction

    data class DestinationRoutePlan(
        val destinationQuery: String,
        val preferences: RoutePreferences,
        val waypointQueries: List<String> = emptyList()
    ) : MappedAiRouteAction

    data class ServicePoiDestinationPlan(
        val poiCategory: String,
        val preferences: RoutePreferences,
        val waypointQueries: List<String> = emptyList()
    ) : MappedAiRouteAction
}

/** Geographic preflight, independent of routing and device communication. */
sealed interface AiPlaceValidation {
    data object Pending : AiPlaceValidation

    data class Resolved(
        val waypoints: List<PlaceSearchResult>,
        val destination: PlaceSearchResult?,
        val namedServiceStop: PlaceSearchResult?
    ) : AiPlaceValidation

    data class DestinationNotFound(
        val queryName: String,
        val isWaypoint: Boolean = false
    ) : IllegalStateException(
        if (isWaypoint) "Tappa intermedia non trovata: '$queryName'."
        else "Destinazione non trovata: '$queryName'."
    ), AiPlaceValidation {
        val userMessage: String
            get() = "Non trovo \"$queryName\" nelle mappe offline."
    }

    data class LookupFailed(val detail: String) : AiPlaceValidation
}

data class ResolvedDestinationRoute(
    val waypoints: List<PlaceSearchResult>,
    val destination: PlaceSearchResult,
    val destinationCandidates: List<PlaceSearchResult>
)

data class ComputedRouteSummary(
    val durationSeconds: Long,
    val distanceMeters: Long,
    val provider: String? = null
)

data class RouteComparisonOption(
    val durationMinutes: Int,
    val distanceKm: Int,
    val durationSeconds: Long,
    val distanceMeters: Long,
    val avoidHighways: Boolean,
    val exceedsMaxDuration: Boolean = false,
    val savedMinutesVsAlternative: Int = 0
)

data class AiRouteComparison(
    val noHighwaysOption: RouteComparisonOption,
    val withHighwaysOption: RouteComparisonOption?,
    val selectedIndex: Int = 0,
    val maxDurationMin: Int,
    val destinationLabel: String,
    val waypointNames: List<String> = emptyList(),
    val errorMessage: String? = null
) {
    val options: List<RouteComparisonOption>
        get() = listOfNotNull(noHighwaysOption, withHighwaysOption)

    val hasComparison: Boolean
        get() = withHighwaysOption != null

    val selectedOption: RouteComparisonOption
        get() = when (selectedIndex) {
            1 -> withHighwaysOption ?: noHighwaysOption
            else -> noHighwaysOption
        }

    val selectedAvoidHighways: Boolean
        get() = selectedOption.avoidHighways
}

data class AiPoiSelection(
    val category: String,
    val centerLabel: String? = null,
    val centerLat: Double = Double.NaN,
    val centerLon: Double = Double.NaN,
    val radiusKmUsed: Double = 0.0,
    val candidates: List<PlaceSearchResult> = emptyList(),
    val selectedIndex: Int = 0,
    val indexAvailable: Boolean = true,
    val errorMessage: String? = null,
    val isIntermediateStop: Boolean = false,
    val stopLocationQuery: String? = null,
    val stopHeaderLabel: String? = null,
    val destinationLabel: String? = null
) {
    val selectedPlace: PlaceSearchResult?
        get() = candidates.getOrNull(selectedIndex)
}

data class AiDnaSelection(
    val curvySegment: DnaCurvySegment? = null,
    val touristPoi: DnaTouristPoi? = null,
    val weatherOfflineNotice: String? = null,
    val weatherResidualWarning: String? = null
) {
    val hasAny: Boolean
        get() = curvySegment != null || touristPoi != null

    fun toMandatoryPlaces(): List<PlaceSearchResult> = buildList {
        curvySegment?.let { add(it.toPlaceSearchResult()) }
        touristPoi?.let { add(it.toPlaceSearchResult()) }
    }

    fun summaryLabel(): String? =
        toMandatoryPlaces().take(2).map { it.name }
            .takeIf { it.isNotEmpty() }?.joinToString(" · ")

}

/**
 * Translates parsed [AiRouteIntent] parameters into Valhalla motorcycle [RoutePreferences],
 * circular-tour / destination resolution inputs, sequential proximity-biased geocoding,
 * parallel highway vs. no-highway comparison when `maxDurationMin` is specified on a
 * point-to-point trip, offline Road DNA + Tourist DNA stop selection, direct/intermediate/
 * round-trip `poi_places` service lookup and Open-Meteo risk filtering.
 */
object MotoAiRouteMapper {
    private const val TAG = "MotoAiRouteMapper"
    const val DEFAULT_DNA_RADIUS_KM = 35
    const val MIN_HIGHWAY_SAVINGS_MINUTES = 5
    const val MIN_HIGHWAY_SAVINGS_SECONDS = 300L
    const val WEATHER_OFFLINE_BADGE = "Meteo non disponibile (modalità offline)"
    private const val WEATHER_TIMEOUT_MS = 3_000
    private val COMBINING_MARKS_REGEX = Regex("""\p{M}+""")
    private val STOP_NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}\s]""")
    private val STOP_SPACES_REGEX = Regex("""\s+""")

    private fun warnLog(message: String, error: Throwable? = null) {
        runCatching {
            if (error != null) Log.w(TAG, message, error) else Log.w(TAG, message)
        }
    }

    internal fun normalizeStopToken(raw: String?): String = raw?.trim().orEmpty()
        .let { Normalizer.normalize(it.lowercase(), Normalizer.Form.NFKD) }
        .replace(COMBINING_MARKS_REGEX, "")
        .replace(STOP_NON_ALNUM_REGEX, " ")
        .replace(STOP_SPACES_REGEX, " ")
        .trim()

    internal fun matchesStopLocationQuery(candidateText: String?, stopQuery: String?): Boolean {
        val stopNorm = normalizeStopToken(stopQuery)
        if (stopNorm.isEmpty() || stopNorm == "midpoint") return false
        val candidateNorm = normalizeStopToken(candidateText)
        if (candidateNorm.isEmpty()) return false
        return candidateNorm == stopNorm || candidateNorm.startsWith("$stopNorm ")
    }

    fun toRoutePreferences(
        intent: AiRouteIntent,
        basePreferences: RoutePreferences = RoutePreferences()
    ): RoutePreferences {
        val (style, curveLevel) = when (intent.curvyLevel) {
            CurvyLevel.HIGH -> RouteStyle.TOURING to 3
            CurvyLevel.MEDIUM -> RouteStyle.TOURING to 2
            CurvyLevel.LOW -> when {
                intent.isRoundTrip -> RouteStyle.TOURING to 0
                intent.avoidHighways -> RouteStyle.SECONDARY to 0
                else -> RouteStyle.FASTEST to 0
            }
        }
        return basePreferences.copy(
            style = style,
            avoidHighways = intent.avoidHighways,
            curveLevel = curveLevel
        )
    }

    /**
     * Builds Valhalla [RoutePreferences] explicitly enforcing either `use_highways = 0`
     * ([avoidHighways] = true) or `use_highways = 1` ([avoidHighways] = false) for the
     * parallel point-to-point comparison flow.
     */
    fun comparisonRoutePreferences(
        intent: AiRouteIntent,
        avoidHighways: Boolean,
        basePreferences: RoutePreferences = RoutePreferences()
    ): RoutePreferences = if (avoidHighways) {
        toRoutePreferences(intent.copy(avoidHighways = true), basePreferences)
            .copy(preferHighways = false)
    } else {
        basePreferences.copy(
            style = RouteStyle.FASTEST,
            avoidHighways = false,
            curveLevel = 0,
            preferHighways = true
        )
    }

    /**
     * Evaluates two parallel Valhalla results (`avoidHighways = true` vs `avoidHighways = false`):
     * - Anti-noise filter: if the highway variant is not faster by at least
     *   [MIN_HIGHWAY_SAVINGS_MINUTES] (`5 min`), suppresses comparison (`withHighwaysOption = null`)
     *   and retains only the no-highway route (`selectedIndex = 0`).
     * - Pre-selection: when the no-highway route exceeds [maxDurationMin], pre-selects index `1`
     *   ("Con autostrada"); otherwise pre-selects index `0` ("Senza autostrada").
     */
    internal fun evaluateHighwayComparison(
        maxDurationMin: Int,
        destinationLabel: String,
        waypointNames: List<String>,
        noHighwaysRoute: ComputedRouteSummary?,
        withHighwaysRoute: ComputedRouteSummary?
    ): AiRouteComparison? {
        if (noHighwaysRoute == null ||
            noHighwaysRoute.durationSeconds <= 0L ||
            noHighwaysRoute.distanceMeters <= 0L
        ) {
            return null
        }
        val noHwMinutes = (noHighwaysRoute.durationSeconds / 60.0).roundToInt().coerceAtLeast(1)
        val noHwKm = (noHighwaysRoute.distanceMeters / 1000.0).roundToInt().coerceAtLeast(1)
        val exceedsMaxDuration = noHwMinutes > maxDurationMin
        val noHwOption = RouteComparisonOption(
            durationMinutes = noHwMinutes,
            distanceKm = noHwKm,
            durationSeconds = noHighwaysRoute.durationSeconds,
            distanceMeters = noHighwaysRoute.distanceMeters,
            avoidHighways = true,
            exceedsMaxDuration = exceedsMaxDuration,
            savedMinutesVsAlternative = 0
        )

        if (withHighwaysRoute == null ||
            withHighwaysRoute.durationSeconds <= 0L ||
            withHighwaysRoute.distanceMeters <= 0L
        ) {
            return AiRouteComparison(
                noHighwaysOption = noHwOption,
                withHighwaysOption = null,
                selectedIndex = 0,
                maxDurationMin = maxDurationMin,
                destinationLabel = destinationLabel,
                waypointNames = waypointNames
            )
        }

        val withHwMinutes = (withHighwaysRoute.durationSeconds / 60.0).roundToInt().coerceAtLeast(1)
        val withHwKm = (withHighwaysRoute.distanceMeters / 1000.0).roundToInt().coerceAtLeast(1)
        val savedSeconds = noHighwaysRoute.durationSeconds - withHighwaysRoute.durationSeconds
        val savedMinutes = noHwMinutes - withHwMinutes
        if (savedSeconds < MIN_HIGHWAY_SAVINGS_SECONDS || savedMinutes < MIN_HIGHWAY_SAVINGS_MINUTES) {
            return AiRouteComparison(
                noHighwaysOption = noHwOption,
                withHighwaysOption = null,
                selectedIndex = 0,
                maxDurationMin = maxDurationMin,
                destinationLabel = destinationLabel,
                waypointNames = waypointNames
            )
        }

        val withHwOption = RouteComparisonOption(
            durationMinutes = withHwMinutes,
            distanceKm = withHwKm,
            durationSeconds = withHighwaysRoute.durationSeconds,
            distanceMeters = withHighwaysRoute.distanceMeters,
            avoidHighways = false,
            exceedsMaxDuration = withHwMinutes > maxDurationMin,
            savedMinutesVsAlternative = savedMinutes
        )
        return AiRouteComparison(
            noHighwaysOption = noHwOption,
            withHighwaysOption = withHwOption,
            selectedIndex = if (exceedsMaxDuration) 1 else 0,
            maxDurationMin = maxDurationMin,
            destinationLabel = destinationLabel,
            waypointNames = waypointNames
        )
    }

    /**
     * Resolves destination + waypoints and runs two Valhalla calculations in parallel
     * (`use_highways = 0` vs `use_highways = 1`) when `!isRoundTrip && avoidHighways &&
     * maxDurationMin != null` with the real offline graph (falling back to online Valhalla).
     */
    suspend fun resolveHighwayComparison(
        context: Context,
        intent: AiRouteIntent,
        gpsCenter: Pair<Double, Double>?,
        basePreferences: RoutePreferences = RoutePreferences(),
        preselectedDnaStops: List<PlaceSearchResult> = emptyList(),
        selectedServicePoi: PlaceSearchResult? = null
    ): AiRouteComparison? {
        return AiPipelineTrace.measure("AI_COMPARISON") {
        val appContext = context.applicationContext
        return resolveHighwayComparisonWithRouters(
            intent = intent,
            gpsCenter = gpsCenter,
            basePreferences = basePreferences,
            preselectedDnaStops = preselectedDnaStops,
            selectedServicePoi = selectedServicePoi,
            searchPlace = { query, bias ->
                OfflinePhotonPlaceSearch.searchHybridPlaces(appContext, query, bias)
            },
            computeRoute = { origin, destination, waypoints, preferences ->
                val offlineResponse = if (OfflineValhallaRouter.hasTiles(appContext)) {
                    try {
                        OfflineValhallaRouter.route(
                            context = appContext,
                            originLat = origin.first,
                            originLon = origin.second,
                            destinationLat = destination.latitude,
                            destinationLon = destination.longitude,
                            preferences = preferences,
                            waypoints = waypoints
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        warnLog("Offline Valhalla comparison route unavailable: ${e.message}")
                        null
                    }
                } else {
                    null
                }
                val response = offlineResponse ?: OnlineValhallaRouter.route(
                    fromLat = origin.first,
                    fromLon = origin.second,
                    toLat = destination.latitude,
                    toLon = destination.longitude,
                    preferences = preferences,
                    waypoints = waypoints
                )
                val routeObj = response.getJSONObject("route")
                ComputedRouteSummary(
                    durationSeconds = routeObj.getLong("estimated_duration_s"),
                    distanceMeters = routeObj.getLong("total_distance_m"),
                    provider = routeObj.optString("provider", "")
                )
            }
        )
        }
    }

    internal suspend fun resolveHighwayComparisonWithRouters(
        intent: AiRouteIntent,
        gpsCenter: Pair<Double, Double>?,
        basePreferences: RoutePreferences = RoutePreferences(),
        preselectedDnaStops: List<PlaceSearchResult> = emptyList(),
        selectedServicePoi: PlaceSearchResult? = null,
        searchPlace: suspend (query: String, bias: Pair<Double, Double>?) -> List<PlaceSearchResult>,
        computeRoute: suspend (
            origin: Pair<Double, Double>,
            destination: PlaceSearchResult,
            waypoints: List<Pair<Double, Double>>,
            preferences: RoutePreferences
        ) -> ComputedRouteSummary?
    ): AiRouteComparison? {
        if (!intent.supportsHighwayComparison) return null
        val thresholdMin = intent.maxDurationMin ?: return null
        val validGps = gpsCenter?.takeIf {
            it.first.isFinite() && it.second.isFinite() &&
                it.first in -85.0..85.0 && it.second in -180.0..180.0
        } ?: return null

        val action = map(intent, basePreferences).getOrNull() as? MappedAiRouteAction.DestinationRoutePlan
            ?: return null
        val stopQuery = effectivePoiStopLocation(intent)
        val planForResolution = if (intent.isIntermediatePoiStop &&
            selectedServicePoi != null &&
            stopQuery != null &&
            !stopQuery.equals("MIDPOINT", ignoreCase = true)
        ) {
            action.copy(
                waypointQueries = action.waypointQueries.filterNot {
                    matchesStopLocationQuery(it, stopQuery)
                }
            )
        } else {
            action
        }

        val resolved = resolveDestinationPlan(
            plan = planForResolution,
            initialBias = validGps,
            searchPlace = searchPlace
        ).getOrElse { error ->
            if (error is CancellationException) throw error
            warnLog("Highway comparison place resolution failed: ${error.message}")
            return null
        }

        val (routeWaypoints, finalTarget) = resolveDestinationRouteTargets(
            intent = intent,
            waypoints = resolved.waypoints,
            waypointQueries = planForResolution.waypointQueries,
            dnaStops = preselectedDnaStops,
            destination = resolved.destination,
            selectedServicePoi = selectedServicePoi
        )
        val stopCoords = routeWaypoints.map { it.latitude to it.longitude }
        val noHwPrefs = comparisonRoutePreferences(intent, avoidHighways = true, basePreferences = basePreferences)
        val withHwPrefs = comparisonRoutePreferences(intent, avoidHighways = false, basePreferences = basePreferences)

        val (noHwResult, withHwResult) = coroutineScope {
            val noHwDeferred = async {
                runCatching { computeRoute(validGps, finalTarget, stopCoords, noHwPrefs) }
            }
            val withHwDeferred = async {
                runCatching { computeRoute(validGps, finalTarget, stopCoords, withHwPrefs) }
            }
            noHwDeferred.await() to withHwDeferred.await()
        }

        noHwResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        withHwResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }

        noHwResult.exceptionOrNull()?.let {
            warnLog("No-highway comparison route failed: ${it.message}")
        }
        withHwResult.exceptionOrNull()?.let {
            warnLog("With-highway comparison route failed: ${it.message}")
        }

        return evaluateHighwayComparison(
            maxDurationMin = thresholdMin,
            destinationLabel = finalTarget.name,
            waypointNames = routeWaypoints.map { it.name },
            noHighwaysRoute = noHwResult.getOrNull(),
            withHighwaysRoute = withHwResult.getOrNull()
        )
    }

    fun estimateRoundTripDistanceKm(
        maxDurationMin: Int?,
        curvyLevel: CurvyLevel
    ): Int {
        if (maxDurationMin == null || maxDurationMin <= 0) {
            return CircularTourPlanner.DEFAULT_DISTANCE_KM
        }
        val avgKmh = when (curvyLevel) {
            CurvyLevel.LOW -> 65.0
            CurvyLevel.MEDIUM -> 55.0
            CurvyLevel.HIGH -> 48.0
        }
        val rawKm = (maxDurationMin * (avgKmh / 60.0)).roundToInt()
        return rawKm.coerceIn(
            CircularTourPlanner.MIN_DISTANCE_KM,
            CircularTourPlanner.MAX_DISTANCE_KM
        )
    }

    fun dnaSearchRadiusKm(
        maxDurationMin: Int?,
        curvyLevel: CurvyLevel,
        targetDistanceKm: Int? = null
    ): Int {
        if(targetDistanceKm!=null) return (targetDistanceKm/2.2).roundToInt().coerceIn(15,90)
        if (maxDurationMin == null || maxDurationMin <= 0) {
            return DEFAULT_DNA_RADIUS_KM
        }
        val loopKm = estimateRoundTripDistanceKm(maxDurationMin, curvyLevel)
        return (loopKm / 2.2).roundToInt().coerceIn(15, 90)
    }

    /** Desired service position on a real reference route, as a fraction of distance. */
    internal fun serviceFraction(category: String): Double = when (category) {
        "fuel" -> 0.05
        "bar", "cafe" -> 1.0 / 3.0
        "hotel" -> 0.9
        else -> 0.5
    }

    /** Pick reference-route samples near the preferred stop position, never silently
     * falling back to the departure for meals or coffee on a loop. */
    internal fun serviceSamples(samples: List<ExplorerWeather.Sample>, category: String): List<ExplorerWeather.Sample> {
        val total = samples.lastOrNull()?.km ?: return emptyList()
        if (total <= 0.0) return emptyList()
        val target = serviceFraction(category)
        val range = when (category) {
            "fuel" -> 0.0..0.30
            "hotel" -> 0.65..1.0
            else -> 0.15..0.85
        }
        return samples.filter { it.km / total in range }
            .sortedBy { abs(it.km / total - target) }.take(3)
    }

    fun computeGeographicMidpoint(
        start: Pair<Double, Double>,
        destination: Pair<Double, Double>
    ): Pair<Double, Double> =
        ((start.first + destination.first) / 2.0) to ((start.second + destination.second) / 2.0)

    /**
     * Generates base circular-loop waypoints surrounding [origin] while preserving all
     * [mandatoryStops] (resolved town stops + Road DNA / Tourist DNA).
     */
    fun buildCircularBaseStops(
        origin: Pair<Double, Double>,
        distanceKm: Int,
        orientationDegrees: Int = 0,
        mandatoryStops: List<PlaceSearchResult> = emptyList()
    ): List<PlaceSearchResult> {
        val capped = mandatoryStops.take(ValhallaRouteLocations.MAX_STOPS)
        val rawPoints = CircularTourPlanner.planStops(
            latitude = origin.first,
            longitude = origin.second,
            distanceKm = distanceKm.coerceIn(
                CircularTourPlanner.MIN_DISTANCE_KM,
                CircularTourPlanner.MAX_DISTANCE_KM
            ),
            orientationDegrees = orientationDegrees,
            mandatory = capped.map { it.latitude to it.longitude }
        )
        return rawPoints.mapIndexed { index, point ->
            capped.getOrNull(index) ?: PlaceSearchResult(
                name = "Tappa automatica ${index + 1}",
                address = "",
                displayArea = "Tour automatico",
                latitude = point.first,
                longitude = point.second,
                automaticRouteHint = true
            )
        }
    }

    /**
     * Computes the spatial anchor coordinate for a circular loop (`"MIDPOINT"` / unspecified stop town):
     * picks the loop apex (the waypoint farthest from [origin] by Haversine distance), generating
     * provisional [CircularTourPlanner.planStops] when [loopWaypoints] is empty. Falls back to the
     * geometric midpoint if needed.
     */
    fun computeCircularLoopAnchor(
        origin: Pair<Double, Double>,
        loopWaypoints: List<PlaceSearchResult>,
        fallbackDistanceKm: Int = CircularTourPlanner.DEFAULT_DISTANCE_KM,
        orientationDegrees: Int = 0
    ): Pair<Double, Double> {
        val stops = if (loopWaypoints.isNotEmpty()) {
            loopWaypoints
        } else {
            buildCircularBaseStops(
                origin = origin,
                distanceKm = fallbackDistanceKm,
                orientationDegrees = orientationDegrees,
                mandatoryStops = emptyList()
            )
        }
        if (stops.size == 1) {
            return stops.first().latitude to stops.first().longitude
        }
        val apex = stops.maxByOrNull { wp ->
            OfflinePoiCategorySearch.haversineMeters(
                origin.first,
                origin.second,
                wp.latitude,
                wp.longitude
            )
        }
        if (apex != null) {
            return apex.latitude to apex.longitude
        }
        val avgLat = stops.sumOf { it.latitude } / stops.size
        val avgLon = stops.sumOf { it.longitude } / stops.size
        return avgLat to avgLon
    }

    /**
     * Inserts [selectedPoi] into circular-loop [waypoints] at the half-loop apex position
     * (before returning toward [origin]), replacing any matching named town placeholder for
     * [stopLocationQuery] and preventing spatial/name duplicates.
     */
    fun insertPoiIntoCircularWaypoints(
        waypoints: List<PlaceSearchResult>,
        origin: Pair<Double, Double>?,
        selectedPoi: PlaceSearchResult?,
        stopLocationQuery: String? = null
    ): List<PlaceSearchResult> {
        if (selectedPoi == null) {
            return waypoints.take(ValhallaRouteLocations.MAX_STOPS)
        }
        val normalizedStop = stopLocationQuery?.trim()?.takeIf { it.isNotEmpty() }
        val isNamedStop = normalizedStop != null && !normalizedStop.equals("MIDPOINT", ignoreCase = true)
        val updated = waypoints.toMutableList()

        if (isNamedStop) {
            val matchIdx = updated.indexOfFirst { wp ->
                matchesStopLocationQuery(wp.name, normalizedStop)
            }
            if (matchIdx in updated.indices) {
                updated[matchIdx] = selectedPoi
                val deduplicated = updated.filterIndexed { index, place ->
                    index == matchIdx || !matchesStopLocationQuery(place.name, normalizedStop)
                }
                return deduplicated.take(ValhallaRouteLocations.MAX_STOPS)
            }
        }

        val duplicate = updated.any { existing ->
            val distMeters = OfflinePoiCategorySearch.haversineMeters(
                existing.latitude,
                existing.longitude,
                selectedPoi.latitude,
                selectedPoi.longitude
            )
            distMeters < 50.0 ||
                (abs(existing.latitude - selectedPoi.latitude) < 1e-4 &&
                    abs(existing.longitude - selectedPoi.longitude) < 1e-4 &&
                    existing.name.equals(selectedPoi.name, ignoreCase = true))
        }
        if (duplicate) {
            return updated.take(ValhallaRouteLocations.MAX_STOPS)
        }

        val insertIdx = if (updated.isEmpty()) {
            0
        } else if (origin != null) {
            val apexIdx = updated.indices.maxByOrNull { idx ->
                OfflinePoiCategorySearch.haversineMeters(
                    origin.first,
                    origin.second,
                    updated[idx].latitude,
                    updated[idx].longitude
                )
            } ?: (updated.size / 2)
            if (updated.size == 1) 1 else (apexIdx + 1).coerceIn(1, updated.size)
        } else {
            ((updated.size + 1) / 2).coerceIn(0, updated.size)
        }

        if (updated.size >= ValhallaRouteLocations.MAX_STOPS) {
            updated.removeAt(updated.lastIndex)
        }
        updated.add(insertIdx.coerceIn(0, updated.size), selectedPoi)
        return updated.take(ValhallaRouteLocations.MAX_STOPS)
    }

    /**
     * Resolves the stop location query when an intermediate POI stop is requested:
     * - Point-to-point ([AiRouteIntent.isIntermediatePoiStop]): explicit `poiStopLocation`,
     *   first intermediate waypoint, or `"MIDPOINT"`.
     * - Circular loop ([AiRouteIntent.isRoundTripPoiStop]): explicit `poiStopLocation`
     *   (e.g. `"Alba"` or `"MIDPOINT"`), defaulting to `"MIDPOINT"` (loop apex).
     */
    fun effectivePoiStopLocation(intent: AiRouteIntent): String? = when {
        intent.isIntermediatePoiStop ->
            intent.poiStopLocation?.trim()?.takeIf { it.isNotEmpty() }
                ?: intent.waypoints.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                ?: "MIDPOINT"
        intent.isRoundTripPoiStop ->
            intent.poiStopLocation?.trim()?.takeIf { it.isNotEmpty() } ?: "MIDPOINT"
        else -> null
    }

    /**
     * Inserts [selectedPoi] as an intermediate stop along the trip to [destination] (`[POI] -> destination`).
     * If [stopLocationQuery] names a town (e.g. `"Fossano"`), replaces any matching town-center
     * waypoint in [waypoints] / [waypointQueries] with [selectedPoi] so Valhalla routes through the
     * chosen POI directly without creating a double waypoint (`Fossano centro -> Ristorante a Fossano`).
     */
    fun buildIntermediatePoiStopRoute(
        waypoints: List<PlaceSearchResult>,
        waypointQueries: List<String>,
        stopLocationQuery: String?,
        selectedPoi: PlaceSearchResult?,
        destination: PlaceSearchResult
    ): Pair<List<PlaceSearchResult>, PlaceSearchResult> {
        if (selectedPoi == null) {
            return waypoints.take(ValhallaRouteLocations.MAX_STOPS) to destination
        }
        val normalizedStop = stopLocationQuery?.trim()?.takeIf { it.isNotEmpty() }
        val isMidpoint = normalizedStop.equals("MIDPOINT", ignoreCase = true)
        val updated = waypoints.toMutableList()
        if (normalizedStop != null && !isMidpoint) {
            val placeMatchIdx = updated.indexOfFirst { wp ->
                matchesStopLocationQuery(wp.name, normalizedStop)
            }
            val queryMatchIdx = waypointQueries.indexOfFirst {
                matchesStopLocationQuery(it, normalizedStop)
            }
            val replaceIndex = when {
                placeMatchIdx in updated.indices -> placeMatchIdx
                queryMatchIdx in updated.indices -> queryMatchIdx
                else -> -1
            }
            if (replaceIndex in updated.indices) {
                updated[replaceIndex] = selectedPoi
                val deduplicated = updated.filterIndexed { index, place ->
                    index == replaceIndex || !matchesStopLocationQuery(place.name, normalizedStop)
                }
                return deduplicated.take(ValhallaRouteLocations.MAX_STOPS) to destination
            }
        }
        val duplicate = updated.any {
            abs(it.latitude - selectedPoi.latitude) < 1e-4 &&
                abs(it.longitude - selectedPoi.longitude) < 1e-4 &&
                it.name.equals(selectedPoi.name, ignoreCase = true)
        }
        if (!duplicate) {
            val insertIdx = if (isMidpoint && updated.isNotEmpty()) {
                updated.size / 2
            } else {
                updated.size
            }
            updated.add(insertIdx, selectedPoi)
        }
        return updated.take(ValhallaRouteLocations.MAX_STOPS) to destination
    }

    /**
     * Resolves `(waypoints, finalDestination)` for [MappedAiRouteAction.DestinationRoutePlan]:
     * - Intermediate POI stop (`isIntermediatePoiStop`): `[selectedPoi] -> destination` (keeps `Torino` final).
     * - Direct POI search (`poiCategory != null`, `!isIntermediatePoiStop`): `selectedPoi` as direct target.
     * - Standard destination trip: resolved `waypoints` + `destination`.
     */
    fun resolveDestinationRouteTargets(
        intent: AiRouteIntent,
        waypoints: List<PlaceSearchResult>,
        waypointQueries: List<String>,
        dnaStops: List<PlaceSearchResult>,
        destination: PlaceSearchResult,
        selectedServicePoi: PlaceSearchResult?
    ): Pair<List<PlaceSearchResult>, PlaceSearchResult> {
        val baseStops = (waypoints + dnaStops).take(ValhallaRouteLocations.MAX_STOPS)
        return when {
            intent.isIntermediatePoiStop -> buildIntermediatePoiStopRoute(
                waypoints = baseStops,
                waypointQueries = waypointQueries,
                stopLocationQuery = effectivePoiStopLocation(intent),
                selectedPoi = selectedServicePoi,
                destination = destination
            )
            intent.poiCategory != null -> baseStops to requireNotNull(selectedServicePoi) {
                "Seleziona un servizio trovato prima di calcolare il percorso."
            }
            else -> baseStops to destination
        }
    }

    fun isExploratoryRequest(intent: AiRouteIntent): Boolean =
        intent.isRoundTrip && intent.waypoints.isEmpty() && intent.destination.isNullOrBlank()

    /** Free circular query: Explorer should rank real loops; no guessed
     * road or tourist POI is elevated to an obligatory stop. Weather-only
     * loops use isWeatherExplorerRequest; explicit POI, hairpins or waypoints
     * retain the existing constrained pipeline. */
    fun isFreeExplorerRequest(intent: AiRouteIntent): Boolean =
        isExploratoryRequest(intent) && intent.poiCategory == null &&
            intent.poiStopLocation == null && !intent.serviceAlongRoute &&
            intent.touristCategories.isEmpty() && !intent.preferHairpins &&
            !intent.avoidBadWeather

    /** Weather is a ranking criterion for a free loop, not an obligatory DNA stop. */
    fun isWeatherExplorerRequest(intent: AiRouteIntent): Boolean =
        intent.avoidBadWeather && isFreeExplorerRequest(intent.copy(avoidBadWeather = false))

    /**
     * Resolves everyday service POIs (`restaurant`, `bar`, `cafe`, `hotel`, `fuel`) directly
     * from `poi_places` inside `photon-italy.sqlite` or, when the index is
     * absent/unreadable, the same category/radius via Photon online, handling:
     * 1) Circular loop (`isRoundTrip == true`): searches either around a named town (`poiStopLocation`)
     *    or around the loop apex (`computeCircularLoopAnchor`) computed from [roundTripMandatoryStops]
     *    and loop distance, expanding radii 15 km -> 30 km and returning top 4 candidates.
     * 2) Point-to-point intermediate stop (`isIntermediatePoiStop`): searches around GPS->destination
     *    midpoint (`"MIDPOINT"`) or the geocoded stop town (`"Fossano"`).
     * 3) Direct POI lookup: searches around `destination` or current GPS.
     */
    suspend fun resolveServicePoiSelection(
        context: Context,
        intent: AiRouteIntent,
        gpsCenter: Pair<Double, Double>?,
        roundTripMandatoryStops: List<PlaceSearchResult> = emptyList(),
        roundTripOrientationDegrees: Int = 0,
        searchPlace: suspend (query: String, bias: Pair<Double, Double>?) -> List<PlaceSearchResult>
    ): AiPoiSelection? = AiPipelineTrace.measure("AI_POI") { resolveServicePoiSelectionWithSearch(
        intent = intent,
        gpsCenter = gpsCenter,
        roundTripMandatoryStops = roundTripMandatoryStops,
        roundTripOrientationDegrees = roundTripOrientationDegrees,
        searchPlace = searchPlace
    ) { category, centerLat, centerLon, centerLabel ->
        val radii = if (intent.nearbyNamedAnchor) listOf(1.0, 3.0, 5.0) else listOf(15.0, 30.0)
        val result = withContext(Dispatchers.IO) {
            ServicePoiCategoryFallback.resolve(centerLat, centerLon, radii, 4,
                local = {
                    OfflinePoiCategorySearch.searchExactCategory(
                        context = context, category = category, centerLat = centerLat,
                        centerLon = centerLon, radiiKm = radii, limit = 4, centerLabel = centerLabel)
                },
                online = { radius ->
                    val canonical = requireNotNull(MotoAiRouteParser.normalizePoiCategory(category))
                    PhotonPlaceSearch.searchCategoriesAtRadius(listOf(canonical), centerLat, centerLon, radius)
                })
        }
        AiPipelineTrace.event("AI_POI_CATEGORY",
            "index=${result.indexAvailable} online=${result.onlineStatus} radius_km=${result.radiusKmUsed} candidates=${result.candidates.size}")
        result
    } }

    internal suspend fun resolveServicePoiSelectionWithSearch(
        intent: AiRouteIntent,
        gpsCenter: Pair<Double, Double>?,
        roundTripMandatoryStops: List<PlaceSearchResult> = emptyList(),
        roundTripOrientationDegrees: Int = 0,
        searchPlace: suspend (query: String, bias: Pair<Double, Double>?) -> List<PlaceSearchResult>,
        searchCategoryPois: suspend (
            category: String,
            centerLat: Double,
            centerLon: Double,
            centerLabel: String?
        ) -> OfflinePoiCategorySearch.ExactCategoryQueryResult
    ): AiPoiSelection? {
        val category = intent.poiCategory ?: return null
        val destinationQuery = intent.destination?.trim()?.takeIf { it.isNotEmpty() }
        val validGps = gpsCenter?.takeIf {
            it.first.isFinite() && it.second.isFinite() &&
                it.first in -85.0..85.0 && it.second in -180.0..180.0
        }

        val resolvedDest = if (destinationQuery != null) {
            try {
                val resolved = resolveSinglePlace(
                    query = destinationQuery,
                    isWaypoint = false,
                    bias = validGps,
                    searchPlace = searchPlace
                )
                if (intent.nearbyNamedAnchor) {
                    val spoken = SpokenStreetAddress.parse(destinationQuery)
                    val exact = resolved.candidates.filter {
                        if (spoken != null) spoken.matches(it)
                        else HybridPlaceSearch.confident(destinationQuery, it)
                    }
                    val anchor = exact.firstOrNull()
                        ?: throw IllegalArgumentException("Riferimento geografico non confermato: $destinationQuery")
                    require(exact.all {
                        OfflinePoiCategorySearch.haversineMeters(anchor.latitude, anchor.longitude, it.latitude, it.longitude) <= 500.0
                    }) { "Riferimento geografico ambiguo: specifica la località." }
                    anchor
                } else resolved.primary
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return AiPoiSelection(
                    category = category,
                    centerLabel = destinationQuery,
                    errorMessage = e.message ?: "Impossibile localizzare '$destinationQuery'."
                )
            }
        } else {
            null
        }

        val stopQuery = effectivePoiStopLocation(intent)
        val centerLat: Double
        val centerLon: Double
        val centerLabel: String?
        val stopHeaderLabel: String?
        val isIntermediateStop: Boolean
        var destinationLabel: String? = resolvedDest?.name

        if (intent.isRoundTrip) {
            isIntermediateStop = true
            destinationLabel = "Partenza GPS (anello)"
            if (!stopQuery.isNullOrBlank() && !stopQuery.equals("MIDPOINT", ignoreCase = true)) {
                val resolvedStop = try {
                    resolveSinglePlace(
                        query = stopQuery,
                        isWaypoint = true,
                        bias = validGps,
                        searchPlace = searchPlace
                    ).primary
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return AiPoiSelection(
                        category = category,
                        centerLabel = stopQuery,
                        isIntermediateStop = true,
                        stopLocationQuery = stopQuery,
                        stopHeaderLabel = "Sosta a $stopQuery · anello",
                        destinationLabel = destinationLabel,
                        errorMessage = e.message ?: "Impossibile localizzare la sosta '$stopQuery' nell'anello."
                    )
                }
                centerLat = resolvedStop.latitude
                centerLon = resolvedStop.longitude
                centerLabel = resolvedStop.name
                stopHeaderLabel = "Sosta a ${resolvedStop.name} · anello"
            } else {
                if (validGps == null) {
                    return AiPoiSelection(
                        category = category,
                        centerLabel = "metà giro",
                        isIntermediateStop = true,
                        stopLocationQuery = "MIDPOINT",
                        stopHeaderLabel = "Sosta a metà giro ad anello",
                        destinationLabel = destinationLabel,
                        errorMessage = "Attendi un fix GPS per cercare un ${MotoAiRouteParser.poiCategoryDisplayLabel(category).lowercase()} a metà giro."
                    )
                }
                val estimatedKm = effectiveCircularDistanceKm(
                    requestedDistanceKm = (intent.targetDistanceKm ?: estimateRoundTripDistanceKm(intent.maxDurationMin, intent.curvyLevel)),
                    origin = validGps,
                    mandatoryStops = roundTripMandatoryStops,
                    hasExplicitDuration = intent.maxDurationMin != null,
                    hasExplicitDistance = intent.targetDistanceKm != null
                )
                val baseStops = buildCircularBaseStops(
                    origin = validGps,
                    distanceKm = estimatedKm,
                    orientationDegrees = roundTripOrientationDegrees,
                    mandatoryStops = roundTripMandatoryStops
                )
                val anchor = computeCircularLoopAnchor(
                    origin = validGps,
                    loopWaypoints = baseStops,
                    fallbackDistanceKm = estimatedKm,
                    orientationDegrees = roundTripOrientationDegrees
                )
                centerLat = anchor.first
                centerLon = anchor.second
                centerLabel = "metà giro"
                stopHeaderLabel = "Sosta a metà giro (apice anello)"
            }
        } else if (resolvedDest != null && stopQuery != null) {
            isIntermediateStop = true
            if (stopQuery.equals("MIDPOINT", ignoreCase = true)) {
                if (validGps == null) {
                    return AiPoiSelection(
                        category = category,
                        centerLabel = "metà strada",
                        isIntermediateStop = true,
                        stopLocationQuery = "MIDPOINT",
                        stopHeaderLabel = "Sosta a metà strada → ${resolvedDest.name}",
                        destinationLabel = resolvedDest.name,
                        errorMessage = "Attendi un fix GPS per cercare una sosta a metà strada verso ${resolvedDest.name}."
                    )
                }
                val mid = computeGeographicMidpoint(
                    start = validGps,
                    destination = resolvedDest.latitude to resolvedDest.longitude
                )
                centerLat = mid.first
                centerLon = mid.second
                centerLabel = "metà strada"
                stopHeaderLabel = "Sosta a metà strada → ${resolvedDest.name}"
            } else {
                val resolvedStop = try {
                    resolveSinglePlace(
                        query = stopQuery,
                        isWaypoint = true,
                        bias = validGps,
                        searchPlace = searchPlace
                    ).primary
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return AiPoiSelection(
                        category = category,
                        centerLabel = stopQuery,
                        isIntermediateStop = true,
                        stopLocationQuery = stopQuery,
                        stopHeaderLabel = "Sosta a $stopQuery → ${resolvedDest.name}",
                        destinationLabel = resolvedDest.name,
                        errorMessage = e.message ?: "Impossibile localizzare la sosta intermedia '$stopQuery'."
                    )
                }
                centerLat = resolvedStop.latitude
                centerLon = resolvedStop.longitude
                centerLabel = resolvedStop.name
                stopHeaderLabel = "Sosta a ${resolvedStop.name} → ${resolvedDest.name}"
            }
        } else if (resolvedDest != null) {
            isIntermediateStop = false
            centerLat = resolvedDest.latitude
            centerLon = resolvedDest.longitude
            centerLabel = resolvedDest.name
            stopHeaderLabel = null
        } else {
            if (validGps == null) {
                return AiPoiSelection(
                    category = category,
                    errorMessage = "Attendi un fix GPS per cercare un ${MotoAiRouteParser.poiCategoryDisplayLabel(category).lowercase()}."
                )
            }
            isIntermediateStop = false
            centerLat = validGps.first
            centerLon = validGps.second
            centerLabel = null
            stopHeaderLabel = null
        }

        val queryResult = searchCategoryPois(category, centerLat, centerLon, centerLabel)
        val notFoundMessage = when {
            queryResult.onlineStatus == OfflinePoiCategorySearch.OnlineStatus.UNAVAILABLE ->
                "Ricerca servizi online non disponibile. Verifica la connessione e riprova."
            !queryResult.indexAvailable && queryResult.onlineStatus == OfflinePoiCategorySearch.OnlineStatus.NOT_TRIED ->
                "${MotoAiRouteParser.poiCategoryNotFoundMessage(category)} (indice poi_places assente)"
            queryResult.candidates.isEmpty() -> MotoAiRouteParser.poiCategoryNotFoundMessage(category)
            else -> null
        }
        return AiPoiSelection(
            category = category,
            centerLabel = centerLabel,
            centerLat = centerLat,
            centerLon = centerLon,
            radiusKmUsed = queryResult.radiusKmUsed,
            candidates = queryResult.candidates.take(4),
            selectedIndex = 0,
            indexAvailable = queryResult.indexAvailable,
            errorMessage = notFoundMessage,
            isIntermediateStop = isIntermediateStop,
            stopLocationQuery = stopQuery,
            stopHeaderLabel = stopHeaderLabel,
            destinationLabel = destinationLabel
        )
    }

    /**
     * Level 1 synchronous DNA selection (remains available as zero-dependency fallback).
     */
    fun selectDnaStops(
        context: Context,
        intent: AiRouteIntent,
        centerLat: Double,
        centerLon: Double
    ): AiDnaSelection {
        val exploratory = isExploratoryRequest(intent)
        val shouldQueryRoadDna = intent.preferHairpins ||
            (exploratory && intent.curvyLevel != CurvyLevel.LOW) ||
            exploratory
        val shouldQueryTourist = intent.touristCategories.isNotEmpty() || exploratory
        if (!shouldQueryRoadDna && !shouldQueryTourist) {
            return AiDnaSelection()
        }

        val radiusKm = dnaSearchRadiusKm(intent.maxDurationMin, intent.curvyLevel, intent.targetDistanceKm)
        val curvySegment = if (shouldQueryRoadDna) {
            MotoAiDnaRepository.findBestCurvySegments(
                context = context,
                centerLat = centerLat,
                centerLon = centerLon,
                radiusKm = radiusKm,
                preferHairpins = intent.preferHairpins,
                asphaltOnly = intent.asphaltOnly,
                limit = 5
            ).firstOrNull()
        } else {
            null
        }
        val touristCategories = intent.touristCategories.ifEmpty {
            if (exploratory) MotoAiDnaRepository.DEFAULT_EXPLORER_CATEGORIES else emptyList()
        }
        val touristPoi = if (shouldQueryTourist && touristCategories.isNotEmpty()) {
            MotoAiDnaRepository.findTouristPois(
                context = context,
                centerLat = centerLat,
                centerLon = centerLon,
                radiusKm = radiusKm,
                categories = touristCategories,
                limit = 5
            ).firstOrNull()
        } else {
            null
        }
        return AiDnaSelection(
            curvySegment = curvySegment,
            touristPoi = touristPoi
        )
    }

    /** Select the highest-ranked eligible road and tourist candidate, with weather notices. */
    internal fun selectRankedDna(
        filteredRoads: List<DnaCurvySegment>,
        filteredTourists: List<DnaTouristPoi>,
        weatherOfflineNotice: String? = null,
        weatherResidualWarning: String? = null
    ): AiDnaSelection = AiDnaSelection(
        curvySegment = filteredRoads.firstOrNull(),
        touristPoi = filteredTourists.firstOrNull(),
        weatherOfflineNotice = weatherOfflineNotice,
        weatherResidualWarning = weatherResidualWarning
    )

    /**
     * Full DNA selection supporting:
     * 1) Explicit `intent.avoidBadWeather`: queries Open-Meteo (3s timeout) for 3–4 directionally
     *    diverse DNA candidates over the next 2–3 hours, ranking by motorcycle risk score
     *    (snow/ice, rain/storm, strong wind, fog), picking zero-risk candidates first or the
     *    least critical candidate with an explicit residual warning.
     * 2) Deterministic selection of the highest-ranked eligible road and tourist candidate.
     */
    suspend fun selectDnaStopsAsync(
        context: Context,
        intent: AiRouteIntent,
        centerLat: Double,
        centerLon: Double
    ): AiDnaSelection {
        return AiPipelineTrace.measure("AI_DNA") {
        val exploratory = isExploratoryRequest(intent)
        val shouldQueryRoadDna = intent.preferHairpins ||
            intent.avoidBadWeather ||
            (exploratory && intent.curvyLevel != CurvyLevel.LOW) ||
            exploratory
        val shouldQueryTourist = intent.touristCategories.isNotEmpty() || exploratory
        if (!shouldQueryRoadDna && !shouldQueryTourist) {
            return AiDnaSelection()
        }

        val radiusKm = dnaSearchRadiusKm(intent.maxDurationMin, intent.curvyLevel, intent.targetDistanceKm)
        val rawRoads = if (shouldQueryRoadDna) {
            MotoAiDnaRepository.findDirectionalRoadCandidates(
                context = context,
                centerLat = centerLat,
                centerLon = centerLon,
                radiusKm = radiusKm,
                preferHairpins = intent.preferHairpins,
                asphaltOnly = intent.asphaltOnly,
                limit = 4
            )
        } else {
            emptyList()
        }
        val touristCategories = intent.touristCategories.ifEmpty {
            if (exploratory) MotoAiDnaRepository.DEFAULT_EXPLORER_CATEGORIES else emptyList()
        }
        val rawTourists = if (shouldQueryTourist && touristCategories.isNotEmpty()) {
            MotoAiDnaRepository.findTouristPois(
                context = context,
                centerLat = centerLat,
                centerLon = centerLon,
                radiusKm = radiusKm,
                categories = touristCategories,
                limit = 4
            )
        } else {
            emptyList()
        }

        var weatherOfflineNotice: String? = null
        var weatherResidualWarning: String? = null
        var filteredRoads = rawRoads
        var filteredTourists = rawTourists

        if (intent.avoidBadWeather) {
            val checkPoints = buildList {
                rawRoads.take(4).forEach { add(it.centerLat to it.centerLon) }
                rawTourists.take(4).forEach { add(it.latitude to it.longitude) }
            }
            if (checkPoints.isNotEmpty()) {
                val nowEpoch = System.currentTimeMillis() / 1000L
                val targetEpochs = listOf(nowEpoch, nowEpoch + 3600L, nowEpoch + 7200L, nowEpoch + 10_800L)
                val forecasts = try {
                    ExplorerWeather.fetchQuickReadings(
                        latLons = checkPoints,
                        targetEpochs = targetEpochs,
                        timeoutMs = WEATHER_TIMEOUT_MS
                    )
                } catch (_: TimeoutCancellationException) {
                    warnLog("Open-Meteo avoidBadWeather timed out")
                    weatherOfflineNotice = WEATHER_OFFLINE_BADGE
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    warnLog("Open-Meteo avoidBadWeather check unavailable: ${e.javaClass.simpleName}")
                    weatherOfflineNotice = WEATHER_OFFLINE_BADGE
                    null
                }
                if (forecasts != null) {
                    val roadChecks = rawRoads.take(4)
                    val roadAssessments = roadChecks.mapIndexed { index, road ->
                        road to ExplorerWeather.assessWindowRisk(forecasts.getOrNull(index).orEmpty())
                    }
                    if (roadAssessments.any { it.second.riskLevel == ExplorerWeather.RiskLevel.UNKNOWN })
                        weatherOfflineNotice = "Meteo parziale o non disponibile per alcuni candidati"
                    val zeroRiskRoads = roadAssessments
                        .filter { it.second.riskLevel == ExplorerWeather.RiskLevel.NONE }
                        .map { it.first }
                    if (zeroRiskRoads.isNotEmpty()) {
                        filteredRoads = zeroRiskRoads
                    } else if (roadAssessments.isNotEmpty()) {
                        val ranked = roadAssessments.sortedBy { it.second.riskScore }
                        filteredRoads = ranked.takeWhile { it.second.riskScore == ranked.first().second.riskScore }.map { it.first }
                        weatherResidualWarning = ranked.first().second.warningLabel
                    }

                    val offset = roadChecks.size
                    val touristChecks = rawTourists.take(4)
                    if (touristChecks.isNotEmpty()) {
                        val touristAssessments = touristChecks.mapIndexed { index, poi ->
                            poi to ExplorerWeather.assessWindowRisk(forecasts.getOrNull(offset + index).orEmpty())
                        }
                        if (touristAssessments.any { it.second.riskLevel == ExplorerWeather.RiskLevel.UNKNOWN })
                            weatherOfflineNotice = "Meteo parziale o non disponibile per alcuni candidati"
                        val zeroRiskTourists = touristAssessments
                            .filter { it.second.riskLevel == ExplorerWeather.RiskLevel.NONE }
                            .map { it.first }
                        if (zeroRiskTourists.isNotEmpty()) {
                            filteredTourists = zeroRiskTourists
                        } else {
                            val rankedTourists = touristAssessments.sortedBy { it.second.riskScore }
                            filteredTourists = rankedTourists.takeWhile { it.second.riskScore == rankedTourists.first().second.riskScore }.map { it.first }
                            if (weatherResidualWarning == null) {
                                weatherResidualWarning = rankedTourists.first().second.warningLabel
                            }
                        }
                    }
                }
            }
        }

        return selectRankedDna(
            filteredRoads = filteredRoads,
            filteredTourists = filteredTourists,
            weatherOfflineNotice = weatherOfflineNotice,
            weatherResidualWarning = weatherResidualWarning
        )
        }
    }

    /**
     * When a circular tour has mandatory stops and the user did not specify an explicit max duration,
     * expands the target distance if needed so [CircularTourPlanner.straightLineMinimumKm] is met.
     */
    fun effectiveCircularDistanceKm(
        requestedDistanceKm: Int,
        origin: Pair<Double, Double>,
        mandatoryStops: List<PlaceSearchResult>,
        hasExplicitDuration: Boolean,
        hasExplicitDistance: Boolean = false
    ): Int {
        if (mandatoryStops.isEmpty() || hasExplicitDuration || hasExplicitDistance) {
            return requestedDistanceKm
        }
        val minStraightKm = CircularTourPlanner.straightLineMinimumKm(
            origin.first,
            origin.second,
            mandatoryStops.map { it.latitude to it.longitude }
        )
        if (minStraightKm > CircularTourPlanner.MAX_DISTANCE_KM) {
            return requestedDistanceKm
        }
        val recommendedKm = ceil(minStraightKm * 1.35).toInt()
        return maxOf(requestedDistanceKm, recommendedKm).coerceIn(
            CircularTourPlanner.MIN_DISTANCE_KM,
            CircularTourPlanner.MAX_DISTANCE_KM
        )
    }

    fun toExplorerProfile(curvyLevel: CurvyLevel): ExplorerProfile = when (curvyLevel) {
        CurvyLevel.HIGH -> ExplorerProfile.CURVES
        CurvyLevel.MEDIUM, CurvyLevel.LOW -> ExplorerProfile.TOURING
    }

    fun map(
        intent: AiRouteIntent,
        basePreferences: RoutePreferences = RoutePreferences()
    ): Result<MappedAiRouteAction> = runCatching {
        require(intent.hasRouteTarget) { "Richiesta senza una meta o un giro valido. Specifica una destinazione, un servizio o un giro ad anello." }
        require(intent.targetDistanceKm==null || (intent.isRoundTrip && intent.maxDurationMin==null &&
            intent.targetDistanceKm in CircularTourPlanner.MIN_DISTANCE_KM..CircularTourPlanner.MAX_DISTANCE_KM)) {
            "Distanza del giro non valida: scegli 30–300 km oppure una durata."
        }
        require(intent.roundTripOrientationDegrees == null ||
            (intent.isRoundTrip && intent.roundTripOrientationDegrees in setOf(0, 90, 180, 270))) {
            "Orientamento del giro non valido."
        }
        val preferences = toRoutePreferences(intent, basePreferences)
        val waypointQueries = intent.waypoints
            .mapNotNull { it.trim().takeIf(String::isNotEmpty) }
        if (intent.isRoundTrip) {
            MappedAiRouteAction.CircularTourPlan(
                preferences = preferences,
                distanceKm = (intent.targetDistanceKm ?: estimateRoundTripDistanceKm(intent.maxDurationMin, intent.curvyLevel)),
                orientationDegrees = intent.roundTripOrientationDegrees ?: 0,
                explorerProfile = toExplorerProfile(intent.curvyLevel),
                curvyLevel = intent.curvyLevel,
                waypointQueries = waypointQueries
            )
        } else {
            val destination = intent.destination?.trim()?.takeIf { it.isNotEmpty() }
            if (destination != null) {
                MappedAiRouteAction.DestinationRoutePlan(
                    destinationQuery = destination,
                    preferences = preferences,
                    waypointQueries = waypointQueries
                )
            } else {
                val poiCategory = intent.poiCategory
                    ?: throw IllegalArgumentException(
                        "Destinazione mancante: specifica una meta o richiedi un giro ad anello."
                    )
                MappedAiRouteAction.ServicePoiDestinationPlan(
                    poiCategory = poiCategory,
                    preferences = preferences,
                    waypointQueries = waypointQueries
                )
            }
        }
    }

    /**
     * Validate every explicit geographical target before any route computation.
     * MIDPOINT is an instruction, not a geographical name. Return no partial
     * success on a failed waypoint, destination or named service stop.
     */
    suspend fun validateExplicitPlaces(
        intent: AiRouteIntent,
        initialBias: Pair<Double, Double>? = null,
        searchPlace: suspend (query: String, bias: Pair<Double, Double>?) -> List<PlaceSearchResult>
    ): AiPlaceValidation {
        if (!intent.hasRouteTarget) return AiPlaceValidation.Resolved(emptyList(), null, null)
        return try {
            val queries = intent.waypoints.map(String::trim).filter(String::isNotEmpty)
            val waypoints = resolveWaypointsInOrder(queries, initialBias, searchPlace).getOrThrow()
            val destinationBias = waypoints.lastOrNull()?.let { it.latitude to it.longitude } ?: initialBias
            val destination = intent.destination?.trim()?.takeIf(String::isNotEmpty)?.let { query ->
                resolveSinglePlace(query, false, destinationBias, searchPlace).primary
            }
            val stopQuery = effectivePoiStopLocation(intent)?.trim()?.takeIf {
                it.isNotEmpty() && !it.equals("MIDPOINT", ignoreCase = true)
            }
            val namedStop = stopQuery?.let { query ->
                val existingIndex = queries.indexOfFirst { matchesStopLocationQuery(it, query) }
                if (existingIndex >= 0) waypoints[existingIndex]
                else resolveSinglePlace(query, true, initialBias, searchPlace).primary
            }
            AiPlaceValidation.Resolved(waypoints, destination, namedStop)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiPlaceValidation.DestinationNotFound) {
            e
        } catch (e: Exception) {
            AiPlaceValidation.LookupFailed(e.message ?: "Ricerca geografica non disponibile.")
        }
    }

    /**
     * A partial FTS/token hit is not a confirmed geographical target.
     * Keep strong qualified matches and the existing bounded fuzzy name
     * correction, but never turn an unrelated result into a destination.
     */
    internal fun isValidAiPlace(query: String, place: PlaceSearchResult): Boolean {
        if (place.requiresRoadAccess ||
            !place.latitude.isFinite() || !place.longitude.isFinite() ||
            place.latitude !in -90.0..90.0 || place.longitude !in -180.0..180.0
        ) return false
        if (HybridPlaceSearch.confident(query, place)) return true
        if (query.contains(',')) return false
        val roadQuery = PhotonOfflineRanking.isRoadQuery(PhotonOfflineRanking.normalize(query))
        if (roadQuery || PhotonOfflineRanking.startsWithRoadPrefix(place.name)) return false
        return PhotonOfflineRanking.isFuzzyMatch(query, place.name)
    }

    /**
     * Resolves all intermediate [waypointQueries] in strict order.
     * Uses [initialBias] (typically current GPS) for the first stop, then shifts proximity bias
     * to each newly resolved stop's coordinates to reduce homonym ambiguity.
     */
    suspend fun resolveWaypointsInOrder(
        waypointQueries: List<String>,
        initialBias: Pair<Double, Double>? = null,
        searchPlace: suspend (query: String, bias: Pair<Double, Double>?) -> List<PlaceSearchResult>
    ): Result<List<PlaceSearchResult>> {
        return try {
            val resolvedWaypoints = ArrayList<PlaceSearchResult>(waypointQueries.size)
            var currentBias = initialBias
            for (waypointQuery in waypointQueries) {
                val resolved = resolveSinglePlace(
                    query = waypointQuery,
                    isWaypoint = true,
                    bias = currentBias,
                    searchPlace = searchPlace
                )
                resolvedWaypoints.add(resolved.primary)
                currentBias = resolved.primary.latitude to resolved.primary.longitude
            }
            Result.success(resolvedWaypoints)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Resolves all intermediate [DestinationRoutePlan.waypointQueries] in strict order before
     * resolving [DestinationRoutePlan.destinationQuery], chaining proximity bias along the chain.
     */
    suspend fun resolveDestinationPlan(
        plan: MappedAiRouteAction.DestinationRoutePlan,
        initialBias: Pair<Double, Double>? = null,
        searchPlace: suspend (query: String, bias: Pair<Double, Double>?) -> List<PlaceSearchResult>
    ): Result<ResolvedDestinationRoute> {
        return try {
            val resolvedWaypoints = resolveWaypointsInOrder(
                waypointQueries = plan.waypointQueries,
                initialBias = initialBias,
                searchPlace = searchPlace
            ).getOrThrow()
            val destinationBias = resolvedWaypoints.lastOrNull()
                ?.let { it.latitude to it.longitude }
                ?: initialBias
            val resolvedDestination = resolveSinglePlace(
                query = plan.destinationQuery,
                isWaypoint = false,
                bias = destinationBias,
                searchPlace = searchPlace
            )
            Result.success(
                ResolvedDestinationRoute(
                    waypoints = resolvedWaypoints,
                    destination = resolvedDestination.primary,
                    destinationCandidates = resolvedDestination.candidates
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private data class ResolvedPlace(
        val primary: PlaceSearchResult,
        val candidates: List<PlaceSearchResult>
    )

    private suspend fun resolveSinglePlace(
        query: String,
        isWaypoint: Boolean,
        bias: Pair<Double, Double>?,
        searchPlace: suspend (query: String, bias: Pair<Double, Double>?) -> List<PlaceSearchResult>
    ): ResolvedPlace {
        return AiPipelineTrace.measure("AI_RESOLVE","waypoint=$isWaypoint") {
        OfflineCoordinateSearch.parse(query)?.let { parsed ->
            return ResolvedPlace(primary = parsed, candidates = listOf(parsed))
        }
        val request=AiPipelineTrace.scope()?.request
        request?.cached(query,bias)?.let { cached ->
            AiPipelineTrace.event("AI_CACHE","reused=true count=${cached.size}")
            return ResolvedPlace(cached.first(),cached)
        }
        fun accept(primary: PlaceSearchResult, candidates: List<PlaceSearchResult>): ResolvedPlace {
            val ordered=listOf(primary)+candidates.filterNot { it==primary }
            request?.remember(query,bias,ordered)
            return ResolvedPlace(primary,ordered)
        }
        // Resolve an explicit spoken street/municipality first. Require exact
        // street, municipality and civic number; never accept a fuzzy address.
        val spoken = SpokenStreetAddress.parse(query)
        if (spoken != null) {
            val qualified = spoken.qualifiedQuery
            AiPipelineTrace.event("AI_ADDRESS","qualified_first=true")
            val confirmed = searchPlace(qualified, bias).filter {
                isValidAiPlace(qualified, it) && spoken.matches(it)
            }
            confirmed.firstOrNull()?.let { return accept(it,confirmed) }
        }
        // The apparent preposition can instead be part of a real street name.
        // Preserve the original strict validation as a fallback.
        val results = searchPlace(query, bias).filter { isValidAiPlace(query, it) }
        val candidate = results.firstOrNull { HybridPlaceSearch.confident(query, it) }
            ?: results.firstOrNull()
        if(candidate!=null) return accept(candidate,results)

        throw AiPlaceValidation.DestinationNotFound(query, isWaypoint)
        }
    }
}
