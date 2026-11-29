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
    @Test fun mapsRoundTripIntentWithOptionalWaypoints() {
        val intent = AiRouteIntent(
            destination = null,
            avoidHighways = true,
            curvyLevel = CurvyLevel.HIGH,
            isRoundTrip = true,
            maxDurationMin = 120,
            waypoints = listOf("Passo del Vivione", "Passo della Presolana")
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
        assertEquals(listOf("Passo del Vivione", "Passo della Presolana"), plan.waypointQueries)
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

    @Test fun resolvesWaypointsSequentiallyWithChainedProximityBias() = runBlocking {
        val plan = MappedAiRouteAction.DestinationRoutePlan(
            destinationQuery = "Torino",
            preferences = RoutePreferences(style = RouteStyle.TOURING, avoidHighways = true, curveLevel = 2),
            waypointQueries = listOf("Asti", "Alba")
        )
        val gpsOrigin = 45.4642 to 9.1900
        val asti = PlaceSearchResult("Asti", "AT", "Piemonte", 44.9007, 8.2064)
        val alba = PlaceSearchResult("Alba", "CN", "Piemonte", 44.7007, 8.0357)
        val torino = PlaceSearchResult("Torino", "TO", "Piemonte", 45.0703, 7.6869)

        val observedQueries = mutableListOf<Pair<String, Pair<Double, Double>?>>()
        val result = MotoAiRouteMapper.resolveDestinationPlan(plan, initialBias = gpsOrigin) { query, bias ->
            observedQueries.add(query to bias)
            when (query) {
                "Asti" -> listOf(asti)
                "Alba" -> listOf(alba)
                "Torino" -> listOf(torino)
                else -> emptyList()
            }
        }

        assertTrue(result.isSuccess)
        val resolved = result.getOrThrow()
        assertEquals(
            listOf(
                "Asti" to gpsOrigin,
                "Alba" to (asti.latitude to asti.longitude),
                "Torino" to (alba.latitude to alba.longitude)
            ),
            observedQueries
        )
        assertEquals(listOf("Asti", "Alba"), resolved.waypoints.map { it.name })
        assertEquals("Torino", resolved.destination.name)
    }

    @Test fun failsWithClearMessageWhenIntermediateWaypointIsUnresolved() = runBlocking {
        val plan = MappedAiRouteAction.DestinationRoutePlan(
            destinationQuery = "Torino",
            preferences = RoutePreferences(avoidHighways = true),
            waypointQueries = listOf("LocalitaInesistente")
        )
        val result = MotoAiRouteMapper.resolveDestinationPlan(plan) { _, _ -> emptyList() }

        assertTrue(result.isFailure)
        val message = result.exceptionOrNull()?.message.orEmpty()
        assertTrue(message.contains("LocalitaInesistente"))
        assertTrue(message.contains("Tappa intermedia"))
    }

    @Test fun mapsServicePoiRequestsAcrossNearbyDestinationAndRoundTripModes() {
        val nearbyRestaurant = AiRouteIntent(
            destination = null,
            avoidHighways = false,
            curvyLevel = CurvyLevel.LOW,
            isRoundTrip = false,
            maxDurationMin = null,
            poiCategory = "restaurant"
        )
        val nearbyAction = MotoAiRouteMapper.map(nearbyRestaurant).getOrThrow()
        assertTrue(nearbyAction is MappedAiRouteAction.ServicePoiDestinationPlan)
        val poiPlan = nearbyAction as MappedAiRouteAction.ServicePoiDestinationPlan
        assertEquals("restaurant", poiPlan.poiCategory)
        assertEquals(RouteStyle.FASTEST, poiPlan.preferences.style)
        assertTrue(poiPlan.waypointQueries.isEmpty())

        val fuelNearAsti = AiRouteIntent(
            destination = "Asti",
            avoidHighways = false,
            curvyLevel = CurvyLevel.LOW,
            isRoundTrip = false,
            maxDurationMin = null,
            poiCategory = "fuel"
        )
        val destAction = MotoAiRouteMapper.map(fuelNearAsti).getOrThrow()
        assertTrue(destAction is MappedAiRouteAction.DestinationRoutePlan)
        val destPlan = destAction as MappedAiRouteAction.DestinationRoutePlan
        assertEquals("Asti", destPlan.destinationQuery)
        assertTrue(destPlan.waypointQueries.isEmpty())

        val loopWithCafe = AiRouteIntent(
            destination = null,
            avoidHighways = true,
            curvyLevel = CurvyLevel.HIGH,
            isRoundTrip = true,
            maxDurationMin = 120,
            poiCategory = "cafe"
        )
        val loopAction = MotoAiRouteMapper.map(loopWithCafe).getOrThrow()
        assertTrue(loopAction is MappedAiRouteAction.CircularTourPlan)
    }

    @Test fun servicePositionUsesRouteProgress() {
        val samples = (0..20).map { com.motogps.android.viewmodel.ExplorerWeather.Sample(45.0,7.0,it * 5.0,it * 60L) }
        assertEquals(50.0,MotoAiRouteMapper.serviceSamples(samples,"restaurant").first().km,0.0)
        assertEquals(35.0,MotoAiRouteMapper.serviceSamples(samples,"cafe").first().km,0.0)
        assertEquals(5.0,MotoAiRouteMapper.serviceSamples(samples,"fuel").first().km,0.0)
        assertEquals(90.0,MotoAiRouteMapper.serviceSamples(samples,"hotel").first().km,0.0)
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
