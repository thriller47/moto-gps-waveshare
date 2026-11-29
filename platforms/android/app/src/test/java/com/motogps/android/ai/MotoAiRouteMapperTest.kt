package com.motogps.android.ai

import com.motogps.android.routing.CircularTourPlanner
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import com.motogps.android.viewmodel.ExplorerProfile
import com.motogps.android.viewmodel.PlaceSearchResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MotoAiRouteMapperTest {
    @Test fun mapsRoundTripIntentWithDurationAndHighCurvy() {
        val intent = AiRouteIntent(
            destination = null,
            avoidHighways = true,
            curvyLevel = CurvyLevel.HIGH,
            isRoundTrip = true,
            maxDurationMin = 120
        )
        val base = RoutePreferences(avoidTolls = true, avoidFerries = true)

        val action = MotoAiRouteMapper.map(intent, base).getOrThrow()
        assertTrue(action is MappedAiRouteAction.CircularTourPlan)
        val plan = action as MappedAiRouteAction.CircularTourPlan

        assertEquals(RouteStyle.TOURING, plan.preferences.style)
        assertEquals(3, plan.preferences.curveLevel)
        assertTrue(plan.preferences.avoidHighways)
        assertTrue(plan.preferences.avoidTolls)
        assertTrue(plan.preferences.avoidFerries)
        assertEquals(96, plan.distanceKm)
        assertEquals(ExplorerProfile.CURVES, plan.explorerProfile)
    }

    @Test fun clampsRoundTripDistanceToPlannerBounds() {
        assertEquals(
            CircularTourPlanner.DEFAULT_DISTANCE_KM,
            MotoAiRouteMapper.estimateRoundTripDistanceKm(null, CurvyLevel.MEDIUM)
        )
        assertEquals(
            CircularTourPlanner.MIN_DISTANCE_KM,
            MotoAiRouteMapper.estimateRoundTripDistanceKm(10, CurvyLevel.HIGH)
        )
        assertEquals(
            CircularTourPlanner.MAX_DISTANCE_KM,
            MotoAiRouteMapper.estimateRoundTripDistanceKm(600, CurvyLevel.LOW)
        )
    }

    @Test fun mapsPointToPointDestinationsAcrossCurvyLevels() {
        val rapid = AiRouteIntent(
            destination = "Torino",
            avoidHighways = false,
            curvyLevel = CurvyLevel.LOW,
            isRoundTrip = false,
            maxDurationMin = null
        )
        val rapidPlan = MotoAiRouteMapper.map(rapid).getOrThrow()
            as MappedAiRouteAction.DestinationRoutePlan
        assertEquals("Torino", rapidPlan.destinationQuery)
        assertEquals(RouteStyle.FASTEST, rapidPlan.preferences.style)
        assertFalse(rapidPlan.preferences.avoidHighways)
        assertEquals(0, rapidPlan.preferences.curveLevel)
        assertTrue(rapidPlan.waypointQueries.isEmpty())

        val scenicNoHighways = AiRouteIntent(
            destination = "Passo dello Stelvio",
            avoidHighways = true,
            curvyLevel = CurvyLevel.MEDIUM,
            isRoundTrip = false,
            maxDurationMin = null,
            waypoints = listOf(" Bolzano ", "   ", "Merano")
        )
        val scenicPlan = MotoAiRouteMapper.map(scenicNoHighways).getOrThrow()
            as MappedAiRouteAction.DestinationRoutePlan
        assertEquals("Passo dello Stelvio", scenicPlan.destinationQuery)
        assertEquals(listOf("Bolzano", "Merano"), scenicPlan.waypointQueries)
        assertEquals(RouteStyle.TOURING, scenicPlan.preferences.style)
        assertTrue(scenicPlan.preferences.avoidHighways)
        assertEquals(2, scenicPlan.preferences.curveLevel)
    }

    @Test fun resolvesIntermediateWaypointsInOrderBeforeDestination() = runBlocking {
        val plan = MappedAiRouteAction.DestinationRoutePlan(
            destinationQuery = "Torino",
            preferences = RoutePreferences(style = RouteStyle.TOURING, avoidHighways = true, curveLevel = 2),
            waypointQueries = listOf("Asti", "Alba")
        )
        val queriedOrder = mutableListOf<String>()
        val result = MotoAiRouteMapper.resolveDestinationPlan(plan) { query ->
            queriedOrder.add(query)
            when (query) {
                "Asti" -> listOf(PlaceSearchResult("Asti", "AT", "Piemonte", 44.9007, 8.2064))
                "Alba" -> listOf(PlaceSearchResult("Alba", "CN", "Piemonte", 44.7007, 8.0357))
                "Torino" -> listOf(PlaceSearchResult("Torino", "TO", "Piemonte", 45.0703, 7.6869))
                else -> emptyList()
            }
        }

        assertTrue(result.isSuccess)
        val resolved = result.getOrThrow()
        assertEquals(listOf("Asti", "Alba", "Torino"), queriedOrder)
        assertEquals(listOf("Asti", "Alba"), resolved.waypoints.map { it.name })
        assertEquals("Torino", resolved.destination.name)
    }

    @Test fun failsWithClearMessageWhenIntermediateWaypointIsUnresolved() = runBlocking {
        val plan = MappedAiRouteAction.DestinationRoutePlan(
            destinationQuery = "Torino",
            preferences = RoutePreferences(avoidHighways = true),
            waypointQueries = listOf("LocalitaInesistente")
        )
        val result = MotoAiRouteMapper.resolveDestinationPlan(plan) { emptyList() }

        assertTrue(result.isFailure)
        val message = result.exceptionOrNull()?.message.orEmpty()
        assertTrue(message.contains("LocalitaInesistente"))
        assertTrue(message.contains("Tappa intermedia"))
    }

    @Test fun failsWhenPointToPointDestinationIsMissing() {
        val invalid = AiRouteIntent(
            destination = "   ",
            avoidHighways = true,
            curvyLevel = CurvyLevel.HIGH,
            isRoundTrip = false,
            maxDurationMin = null
        )
        assertTrue(MotoAiRouteMapper.map(invalid).isFailure)
    }
}
