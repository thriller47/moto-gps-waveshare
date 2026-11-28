package com.motogps.android.ai

import com.motogps.android.routing.CircularTourPlanner
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import com.motogps.android.viewmodel.ExplorerProfile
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
        val preferences: RoutePreferences
    ) : MappedAiRouteAction
}

/**
 * Translates parsed [AiRouteIntent] parameters into Valhalla motorcycle [RoutePreferences]
 * and circular-tour / destination resolution inputs used by the real routing pipeline.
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
            MappedAiRouteAction.DestinationRoutePlan(
                destinationQuery = destination,
                preferences = preferences
            )
        }
    }
}
