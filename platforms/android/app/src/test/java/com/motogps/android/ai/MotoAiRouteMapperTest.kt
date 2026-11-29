package com.motogps.android.ai

import com.motogps.android.routing.CircularTourPlanner
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import com.motogps.android.viewmodel.ExplorerProfile
import com.motogps.android.viewmodel.OfflinePoiCategorySearch
import com.motogps.android.viewmodel.PlaceSearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    @Test fun computesMidpointAndBuildsIntermediateStopRouteBeforeTorino() = runBlocking {
        val start = 45.4642 to 9.1900 // Milano
        val torino = PlaceSearchResult("Torino", "TO", "Piemonte", 45.0703, 7.6869)
        val midpoint = MotoAiRouteMapper.computeGeographicMidpoint(start, torino.latitude to torino.longitude)
        assertEquals(45.26725, midpoint.first, 1e-5)
        assertEquals(8.43845, midpoint.second, 1e-5)

        val midRestaurants = listOf(
            PlaceSearchResult("Trattoria Vercelli", "VC", "Piemonte", midpoint.first, midpoint.second, 1200.0),
            PlaceSearchResult("Osteria Risaia", "VC", "Piemonte", midpoint.first + 0.01, midpoint.second, 2400.0),
            PlaceSearchResult("Locanda Sesia", "VC", "Piemonte", midpoint.first, midpoint.second + 0.01, 3100.0),
            PlaceSearchResult("Pizzeria Ponte", "VC", "Piemonte", midpoint.first - 0.01, midpoint.second, 4200.0),
            PlaceSearchResult("Extra Quinto", "VC", "Piemonte", midpoint.first + 0.02, midpoint.second, 5500.0)
        )
        var capturedCenter: Triple<String, Double, Double>? = null
        val intent = AiRouteIntent(
            destination = "Torino",
            avoidHighways = false,
            curvyLevel = CurvyLevel.LOW,
            isRoundTrip = false,
            maxDurationMin = null,
            poiCategory = "restaurant",
            poiStopLocation = "MIDPOINT",
            serviceAlongRoute = true
        )

        val selection = MotoAiRouteMapper.resolveServicePoiSelectionWithSearch(
            intent = intent,
            gpsCenter = start,
            searchPlace = { q, _ -> if (q == "Torino") listOf(torino) else emptyList() },
            searchCategoryPois = { category, lat, lon, _ ->
                capturedCenter = Triple(category, lat, lon)
                OfflinePoiCategorySearch.ExactCategoryQueryResult(
                    indexAvailable = true,
                    radiusKmUsed = 15.0,
                    candidates = midRestaurants
                )
            }
        )

        assertNotNull(selection)
        val nonNullSelection = requireNotNull(selection)
        assertTrue(nonNullSelection.isIntermediateStop)
        assertEquals("Sosta a metà strada → Torino", nonNullSelection.stopHeaderLabel)
        assertEquals(4, nonNullSelection.candidates.size)
        assertEquals("restaurant", capturedCenter?.first)
        assertEquals(midpoint.first, requireNotNull(capturedCenter).second, 1e-5)
        assertEquals(midpoint.second, requireNotNull(capturedCenter).third, 1e-5)

        val (routeWaypoints, finalTarget) = MotoAiRouteMapper.resolveDestinationRouteTargets(
            intent = intent,
            waypoints = emptyList(),
            waypointQueries = intent.waypoints,
            dnaStops = emptyList(),
            destination = torino,
            selectedServicePoi = nonNullSelection.selectedPlace
        )
        assertEquals(listOf("Trattoria Vercelli"), routeWaypoints.map { it.name })
        assertEquals("Torino", finalTarget.name)
    }

    @Test fun resolvesNamedTownIntermediateStopAndDistinguishesDirectRestaurantSearch() = runBlocking {
        val start = 44.3900 to 7.5500 // Cuneo
        val fossano = PlaceSearchResult("Fossano", "CN", "Piemonte", 44.5499, 7.7249)
        val torino = PlaceSearchResult("Torino", "TO", "Piemonte", 45.0703, 7.6869)
        val restaurantInFossano = PlaceSearchResult("Osteria del Castello", "Fossano", "Piemonte", 44.5505, 7.7252, 180.0)
        val restaurantInTorino = PlaceSearchResult("Trattoria Mole", "Torino", "Piemonte", 45.0690, 7.6930, 350.0)

        val fossanoStopIntent = AiRouteIntent(
            destination = "Torino",
            avoidHighways = false,
            curvyLevel = CurvyLevel.LOW,
            isRoundTrip = false,
            maxDurationMin = null,
            waypoints = listOf("Fossano"),
            poiCategory = "restaurant",
            poiStopLocation = null // Also covers Gemma omitting poiStopLocation while waypoints is non-empty
        )

        var searchedLatLon: Pair<Double, Double>? = null
        val stopSelection = MotoAiRouteMapper.resolveServicePoiSelectionWithSearch(
            intent = fossanoStopIntent,
            gpsCenter = start,
            searchPlace = { q, _ ->
                when (q) {
                    "Torino" -> listOf(torino)
                    "Fossano" -> listOf(fossano)
                    else -> emptyList()
                }
            },
            searchCategoryPois = { _, lat, lon, _ ->
                searchedLatLon = lat to lon
                OfflinePoiCategorySearch.ExactCategoryQueryResult(
                    indexAvailable = true,
                    radiusKmUsed = 15.0,
                    candidates = listOf(restaurantInFossano)
                )
            }
        )

        assertTrue(requireNotNull(stopSelection).isIntermediateStop)
        assertEquals("Sosta a Fossano → Torino", stopSelection.stopHeaderLabel)
        assertEquals(fossano.latitude, requireNotNull(searchedLatLon).first, 1e-5)
        assertEquals(fossano.longitude, requireNotNull(searchedLatLon).second, 1e-5)

        val (stopWaypoints, finalDest) = MotoAiRouteMapper.resolveDestinationRouteTargets(
            intent = fossanoStopIntent,
            waypoints = listOf(fossano),
            waypointQueries = fossanoStopIntent.waypoints,
            dnaStops = emptyList(),
            destination = torino,
            selectedServicePoi = stopSelection.selectedPlace
        )
        assertEquals(listOf("Osteria del Castello"), stopWaypoints.map { it.name })
        assertEquals("Torino", finalDest.name)

        // Direct POI request ("Un ristorante a Torino"): POI becomes final destination directly.
        val directIntent = AiRouteIntent(
            destination = "Torino",
            avoidHighways = false,
            curvyLevel = CurvyLevel.LOW,
            isRoundTrip = false,
            maxDurationMin = null,
            waypoints = emptyList(),
            poiCategory = "restaurant",
            poiStopLocation = null
        )
        val directSelection = MotoAiRouteMapper.resolveServicePoiSelectionWithSearch(
            intent = directIntent,
            gpsCenter = start,
            searchPlace = { q, _ -> if (q == "Torino") listOf(torino) else emptyList() },
            searchCategoryPois = { _, _, _, _ ->
                OfflinePoiCategorySearch.ExactCategoryQueryResult(
                    indexAvailable = true,
                    radiusKmUsed = 15.0,
                    candidates = listOf(restaurantInTorino)
                )
            }
        )
        assertFalse(requireNotNull(directSelection).isIntermediateStop)
        val (directWaypoints, directTarget) = MotoAiRouteMapper.resolveDestinationRouteTargets(
            intent = directIntent,
            waypoints = emptyList(),
            waypointQueries = emptyList(),
            dnaStops = emptyList(),
            destination = torino,
            selectedServicePoi = directSelection.selectedPlace
        )
        assertTrue(directWaypoints.isEmpty())
        assertEquals("Trattoria Mole", directTarget.name)
    }

    @Test fun intermediateStopReplacesTownVariantWithoutDoubleWaypoint() {
        val asti = PlaceSearchResult("Asti", "AT", "Piemonte", 44.9007, 8.2064)
        val fossanoVariant = PlaceSearchResult("Fossano (CN)", "CN", "Piemonte", 44.5499, 7.7249)
        val fossanoCentro = PlaceSearchResult("Fossano Centro", "Fossano", "Piemonte", 44.5501, 7.7250)
        val torino = PlaceSearchResult("Torino", "TO", "Piemonte", 45.0703, 7.6869)
        val restaurant = PlaceSearchResult("Osteria del Castello", "Fossano", "Piemonte", 44.5505, 7.7252, 180.0)

        assertTrue(MotoAiRouteMapper.matchesStopLocationQuery("Fossano (CN)", "Fossano"))
        assertFalse(MotoAiRouteMapper.matchesStopLocationQuery("Via Fossano", "Fossano"))

        val (replacedStops, finalDest) = MotoAiRouteMapper.buildIntermediatePoiStopRoute(
            waypoints = listOf(asti, fossanoVariant, fossanoCentro),
            waypointQueries = emptyList(),
            stopLocationQuery = "Fossano",
            selectedPoi = restaurant,
            destination = torino
        )
        assertEquals(listOf("Asti", "Osteria del Castello"), replacedStops.map { it.name })
        assertEquals("Torino", finalDest.name)
    }

    @Test fun copilotLevel2TimeoutFallsBackSilentlyToLevel1() = runBlocking {
        val intent = AiRouteIntent(
            destination = null,
            avoidHighways = true,
            curvyLevel = CurvyLevel.HIGH,
            isRoundTrip = true,
            maxDurationMin = 120
        )
        val road1 = DnaCurvySegment(
            id = 1L,
            name = "Colle della Lombarda",
            centerLat = 44.202,
            centerLon = 7.151,
            startLat = 44.19,
            startLon = 7.14,
            endLat = 44.21,
            endLon = 7.16,
            lengthMeters = 14_000.0,
            bends = 64,
            hairpins = 18,
            reliefMeters = 850.0,
            curveScore = 92.5
        )
        val poi1 = DnaTouristPoi(
            osmType = "node",
            osmId = 101L,
            category = "belvedere",
            name = "Belvedere Sant'Anna",
            latitude = 44.23,
            longitude = 7.10,
            locationQuality = "panoramic",
            distanceMeters = 5200.0
        )

        val timeoutCoroutineResult = MotoAiRouteMapper.selectDnaWithCopilotOrFallback(
            intent = intent,
            centerLat = 44.39,
            centerLon = 7.55,
            radiusKm = 35,
            filteredRoads = listOf(road1),
            filteredTourists = listOf(poi1),
            askCopilot = {
                withTimeout(10L) {
                    delay(5_000L)
                    "{}"
                }
            }
        )
        assertFalse(timeoutCoroutineResult.copilotUsed)
        assertEquals(road1, timeoutCoroutineResult.curvySegment)
        assertEquals(poi1, timeoutCoroutineResult.touristPoi)

        val aiTimeoutResult = MotoAiRouteMapper.selectDnaWithCopilotOrFallback(
            intent = intent,
            centerLat = 44.39,
            centerLon = 7.55,
            radiusKm = 35,
            filteredRoads = listOf(road1),
            filteredTourists = listOf(poi1),
            askCopilot = { throw AiInferenceTimeoutException("Timeout chiamata ausiliaria AI (12s).") }
        )
        assertFalse(aiTimeoutResult.copilotUsed)
        assertEquals(road1, aiTimeoutResult.curvySegment)
        assertEquals(poi1, aiTimeoutResult.touristPoi)

        var cancelledPropagated = false
        try {
            MotoAiRouteMapper.selectDnaWithCopilotOrFallback(
                intent = intent,
                centerLat = 44.39,
                centerLon = 7.55,
                radiusKm = 35,
                filteredRoads = listOf(road1),
                filteredTourists = listOf(poi1),
                askCopilot = { throw CancellationException("caller cancelled") }
            )
        } catch (_: CancellationException) {
            cancelledPropagated = true
        }
        assertTrue(cancelledPropagated)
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
