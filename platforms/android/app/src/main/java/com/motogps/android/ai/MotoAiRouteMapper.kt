package com.motogps.android.ai

import com.motogps.android.routing.CircularTourPlanner
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import com.motogps.android.viewmodel.ExplorerProfile
import com.motogps.android.viewmodel.OfflineCoordinateSearch
import com.motogps.android.viewmodel.PlaceSearchResult
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

sealed interface MappedAiRouteAction {
    data class CircularTourPlan(
        val preferences: RoutePreferences,
        val distanceKm: Int,
        val orientationDegrees: Int,
        val explorerProfile: ExplorerProfile,
        val curvyLevel: CurvyLevel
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

/**
 * Translates parsed [AiRouteIntent] parameters into Valhalla motorcycle [RoutePreferences],
 * circular-tour / destination resolution inputs, and ordered intermediate waypoint resolution.
 */
object MotoAiRouteMapper {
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

    fun toExplorerProfile(curvyLevel: CurvyLevel): ExplorerProfile = when (curvyLevel) {
        CurvyLevel.HIGH -> ExplorerProfile.CURVES
        CurvyLevel.MEDIUM, CurvyLevel.LOW -> ExplorerProfile.TOURING
    }

    fun map(
        intent: AiRouteIntent,
        basePreferences: RoutePreferences = RoutePreferences()
    ): Result<MappedAiRouteAction> = runCatching {
        val preferences = toRoutePreferences(intent, basePreferences)
        if (intent.isRoundTrip) {
            MappedAiRouteAction.CircularTourPlan(
                preferences = preferences,
                distanceKm = estimateRoundTripDistanceKm(intent.maxDurationMin, intent.curvyLevel),
                orientationDegrees = 0,
                explorerProfile = toExplorerProfile(intent.curvyLevel),
                curvyLevel = intent.curvyLevel
            )
        } else {
            val destination = intent.destination?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException(
                    "Destinazione mancante: specifica una meta o richiedi un giro ad anello."
                )
            val waypointQueries = intent.waypoints
                .mapNotNull { it.trim().takeIf(String::isNotEmpty) }
            MappedAiRouteAction.DestinationRoutePlan(
                destinationQuery = destination,
                preferences = preferences,
                waypointQueries = waypointQueries
            )
        }
    }

    /**
     * Resolves all intermediate [DestinationRoutePlan.waypointQueries] in order before resolving
     * [DestinationRoutePlan.destinationQuery] using the app's geocoder (coordinates or Photon).
     * Fails with a clear message if any intermediate stop cannot be resolved instead of ignoring it.
     */
    suspend fun resolveDestinationPlan(
        plan: MappedAiRouteAction.DestinationRoutePlan,
        searchPlace: suspend (String) -> List<PlaceSearchResult>
    ): Result<ResolvedDestinationRoute> {
        return try {
            val resolvedWaypoints = ArrayList<PlaceSearchResult>(plan.waypointQueries.size)
            for (waypointQuery in plan.waypointQueries) {
                val resolvedWaypoint = resolveSinglePlace(
                    query = waypointQuery,
                    isWaypoint = true,
                    searchPlace = searchPlace
                )
                resolvedWaypoints.add(resolvedWaypoint.primary)
            }
            val resolvedDestination = resolveSinglePlace(
                query = plan.destinationQuery,
                isWaypoint = false,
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
        searchPlace: suspend (String) -> List<PlaceSearchResult>
    ): ResolvedPlace {
        OfflineCoordinateSearch.parse(query)?.let { parsed ->
            return ResolvedPlace(primary = parsed, candidates = listOf(parsed))
        }
        val results = searchPlace(query)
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
