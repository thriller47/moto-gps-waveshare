package com.motogps.android.ai

import android.content.Context
import com.motogps.android.routing.CircularTourPlanner
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import com.motogps.android.viewmodel.ExplorerProfile
import com.motogps.android.viewmodel.OfflineCoordinateSearch
import com.motogps.android.viewmodel.PlaceSearchResult
import kotlinx.coroutines.CancellationException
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
}

data class ResolvedDestinationRoute(
    val waypoints: List<PlaceSearchResult>,
    val destination: PlaceSearchResult,
    val destinationCandidates: List<PlaceSearchResult>
)

data class AiDnaSelection(
    val curvySegment: DnaCurvySegment? = null,
    val touristPoi: DnaTouristPoi? = null
) {
    val hasAny: Boolean get() = curvySegment != null || touristPoi != null

    fun toMandatoryPlaces(): List<PlaceSearchResult> = buildList {
        curvySegment?.let { add(it.toPlaceSearchResult()) }
        touristPoi?.let { add(it.toPlaceSearchResult()) }
    }

    fun summaryLabel(): String? = listOfNotNull(
        curvySegment?.name,
        touristPoi?.name
    ).takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/**
 * Translates parsed [AiRouteIntent] parameters into Valhalla motorcycle [RoutePreferences],
 * circular-tour / destination resolution inputs, sequential proximity-biased geocoding,
 * and offline Road DNA + Tourist DNA stop selection.
 */
object MotoAiRouteMapper {
    const val DEFAULT_DNA_RADIUS_KM = 35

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
        curvyLevel: CurvyLevel
    ): Int {
        if (maxDurationMin == null || maxDurationMin <= 0) {
            return DEFAULT_DNA_RADIUS_KM
        }
        val loopKm = estimateRoundTripDistanceKm(maxDurationMin, curvyLevel)
        return (loopKm / 2.2).roundToInt().coerceIn(15, 90)
    }

    /**
     * Queries local Road DNA v2 and Tourist DNA v1 SQLite databases for the best matching
     * curvy/hairpin road segment and tourist stop without network or Photon calls.
     */
    fun selectDnaStops(
        context: Context,
        intent: AiRouteIntent,
        centerLat: Double,
        centerLon: Double
    ): AiDnaSelection {
        val shouldQueryRoadDna = intent.preferHairpins ||
            (intent.isRoundTrip && intent.waypoints.isEmpty() && intent.curvyLevel != CurvyLevel.LOW)
        val shouldQueryTourist = intent.touristCategories.isNotEmpty()
        if (!shouldQueryRoadDna && !shouldQueryTourist) {
            return AiDnaSelection()
        }

        val radiusKm = dnaSearchRadiusKm(intent.maxDurationMin, intent.curvyLevel)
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
        val touristPoi = if (shouldQueryTourist) {
            MotoAiDnaRepository.findTouristPois(
                context = context,
                centerLat = centerLat,
                centerLon = centerLon,
                radiusKm = radiusKm,
                categories = intent.touristCategories,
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

    /**
     * When a circular tour has mandatory stops and the user did not specify an explicit max duration,
     * expands the target distance if needed so [CircularTourPlanner.straightLineMinimumKm] is met.
     */
    fun effectiveCircularDistanceKm(
        requestedDistanceKm: Int,
        origin: Pair<Double, Double>,
        mandatoryStops: List<PlaceSearchResult>,
        hasExplicitDuration: Boolean
    ): Int {
        if (mandatoryStops.isEmpty() || hasExplicitDuration) {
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
        val preferences = toRoutePreferences(intent, basePreferences)
        val waypointQueries = intent.waypoints
            .mapNotNull { it.trim().takeIf(String::isNotEmpty) }
        if (intent.isRoundTrip) {
            MappedAiRouteAction.CircularTourPlan(
                preferences = preferences,
                distanceKm = estimateRoundTripDistanceKm(intent.maxDurationMin, intent.curvyLevel),
                orientationDegrees = 0,
                explorerProfile = toExplorerProfile(intent.curvyLevel),
                curvyLevel = intent.curvyLevel,
                waypointQueries = waypointQueries
            )
        } else {
            val destination = intent.destination?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException(
                    "Destinazione mancante: specifica una meta o richiedi un giro ad anello."
                )
            MappedAiRouteAction.DestinationRoutePlan(
                destinationQuery = destination,
                preferences = preferences,
                waypointQueries = waypointQueries
            )
        }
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
        OfflineCoordinateSearch.parse(query)?.let { parsed ->
            return ResolvedPlace(primary = parsed, candidates = listOf(parsed))
        }
        val results = searchPlace(query, bias)
        val candidate = results.firstOrNull { !it.requiresRoadAccess }
        if (candidate != null) {
            return ResolvedPlace(primary = candidate, candidates = results)
        }
        if (results.isEmpty()) {
            throw IllegalStateException(
                if (isWaypoint) {
                    "Tappa intermedia non trovata: '$query'. Verifica il nome o riprova."
                } else {
                    "Nessun risultato trovato per '$query'"
                }
            )
        }
        throw IllegalStateException(
            if (isWaypoint) {
                "La tappa intermedia '$query' richiede la selezione manuale di un accesso stradale"
            } else {
                "Seleziona manualmente un accesso stradale per '$query'"
            }
        )
    }
}
