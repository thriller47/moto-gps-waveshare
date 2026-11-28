package com.motogps.android.ai

import com.motogps.android.routing.CircularTourPlanner
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import com.motogps.android.viewmodel.ExplorerProfile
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

        val scenicNoHighways = AiRouteIntent(
            destination = "Passo dello Stelvio",
            avoidHighways = true,
            curvyLevel = CurvyLevel.MEDIUM,
            isRoundTrip = false,
            maxDurationMin = null
        )
        val scenicPlan = MotoAiRouteMapper.map(scenicNoHighways).getOrThrow()
            as MappedAiRouteAction.DestinationRoutePlan
        assertEquals("Passo dello Stelvio", scenicPlan.destinationQuery)
        assertEquals(RouteStyle.TOURING, scenicPlan.preferences.style)
        assertTrue(scenicPlan.preferences.avoidHighways)
        assertEquals(2, scenicPlan.preferences.curveLevel)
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
