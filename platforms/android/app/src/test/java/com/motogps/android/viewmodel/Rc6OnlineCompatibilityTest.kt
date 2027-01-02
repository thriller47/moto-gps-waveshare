package com.motogps.android.viewmodel

import com.motogps.android.map.GatewayRoadTiles
import com.motogps.android.map.OpenFreeMapRouteCorridor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class Rc6OnlineCompatibilityTest {
    private val lat = 44.0
    private val lon = 7.0
    private val absent = OfflinePoiCategorySearch.ExactCategoryQueryResult(false, 0.0, emptyList())
    private fun place(name: String, deltaLat: Double) =
        PlaceSearchResult(name, "", "", lat + deltaLat, lon)

    @Test fun installedIndexDoesNotTriggerOnlineEvenWhenEmpty() = runBlocking {
        val installed = absent.copy(indexAvailable = true, radiusKmUsed = 30.0)
        val result = ServicePoiCategoryFallback.resolve(lat, lon, listOf(15.0, 30.0), 4,
            local = { installed }, online = { error("Unexpected network lookup") })
        assertEquals(installed, result)
    }

    @Test fun missingIndexUsesExactRadiiAndStopsAtFirstNonemptyValidatedResult() = runBlocking {
        val calls = mutableListOf<Double>()
        val result = ServicePoiCategoryFallback.resolve(lat, lon, listOf(1.0, 3.0, 5.0), 4,
            local = { absent }, online = { radius ->
                calls += radius
                // The first result is outside 1 km; only the second request
                // may use it. Deduplicate and discard a remote candidate.
                listOf(place("A", 0.018), place("A", 0.01801), place("Far", 0.2))
            })
        assertEquals(listOf(1.0, 3.0), calls)
        assertFalse(result.indexAvailable)
        assertEquals(OfflinePoiCategorySearch.OnlineStatus.OK, result.onlineStatus)
        assertEquals(3.0, result.radiusKmUsed, 0.0)
        assertEquals(listOf("A"), result.candidates.map { it.name })
        assertEquals("Photon online", result.candidates.single().searchSource)
    }

    @Test fun onlineEmptyDiffersFromConnectionFailure() = runBlocking {
        val calls = mutableListOf<Double>()
        val empty = ServicePoiCategoryFallback.resolve(lat, lon, listOf(15.0, 30.0), 4,
            local = { absent }, online = { calls += it; emptyList() })
        assertEquals(listOf(15.0, 30.0), calls)
        assertEquals(OfflinePoiCategorySearch.OnlineStatus.OK, empty.onlineStatus)
        assertTrue(empty.candidates.isEmpty())
        val failed = ServicePoiCategoryFallback.resolve(lat, lon, listOf(15.0, 30.0), 4,
            local = { absent }, online = { throw IOException("offline") })
        assertEquals(OfflinePoiCategorySearch.OnlineStatus.UNAVAILABLE, failed.onlineStatus)
        assertTrue(failed.candidates.isEmpty())
        assertFalse(failed.indexAvailable)
    }

    @Test fun cancellationNeverFallsBackOrWidensRadius() = runBlocking {
        var calls = 0
        try {
            ServicePoiCategoryFallback.resolve(lat, lon, listOf(15.0, 30.0), 4,
                local = { absent }, online = { calls++; throw CancellationException("cancelled") })
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertEquals(1, calls)
        }
    }

    @Test fun resultLimitRanksNearestFirst() = runBlocking {
        val result = ServicePoiCategoryFallback.resolve(lat, lon, listOf(15.0,30.0), 4,
            local = { absent }, online = {
                (1..9).reversed().map { place("POI $it", it * 0.004) }
            })
        assertEquals(listOf("POI 1","POI 2","POI 3","POI 4"), result.candidates.map { it.name })
    }

    @Test fun photonStrictCategoryAndActualDistance() {
        val response = JSONObject("""{"features":[
            {"geometry":{"type":"Point","coordinates":[7.0,44.01]},"properties":{"name":"Fuel correct","osm_key":"amenity","osm_value":"fuel"}},
            {"geometry":{"type":"Point","coordinates":[7.0,44.01]},"properties":{"name":"Fuel in name","osm_key":"amenity","osm_value":"pub"}},
            {"geometry":{"type":"Point","coordinates":[7.0,44.3]},"properties":{"name":"Far","osm_key":"amenity","osm_value":"fuel"}},
            {"geometry":{"type":"Point","coordinates":[367.0,44.0]},"properties":{"name":"Invalid","osm_key":"amenity","osm_value":"fuel"}}
        ]}""")
        val results = PhotonPlaceSearch.categoryResults(response, listOf("fuel"), lat, lon, 3.0)
        assertEquals(listOf("Fuel correct"), results.map { it.name })
        assertTrue(results.single().distanceMeters!! in 1000.0..1200.0)
        val endpoint = PhotonPlaceSearch.categoryEndpoint(listOf("fuel"), lat, lon, 3.0)
        assertTrue(endpoint.contains("include=osm.amenity.fuel"))
        assertTrue(endpoint.contains("bbox="))
        assertFalse(endpoint.contains("?q="))
    }

    @Test fun explicitAreaHas49UniqueTilesAndCentreFirst() {
        val plan = OpenFreeMapRouteCorridor.planArea(lat, lon)
        val center = GatewayRoadTiles.tileFor(lat, lon)
        assertEquals(49, plan.size)
        assertEquals(49, plan.toSet().size)
        assertEquals(OpenFreeMapRouteCorridor.Tile(center.x / 2, center.y / 2), plan.first())
        assertTrue(plan.all { it.filename.startsWith("ofm_trial_14_") })
    }

    @Test fun areaAtDatelineHasNoInvalidTiles() {
        val plan = OpenFreeMapRouteCorridor.planArea(0.0, 179.999)
        assertEquals(49, plan.size)
        assertTrue(plan.any { it.x == 0 })
        assertTrue(plan.all { it.x in 0 until 16384 && it.y in 0 until 16384 })
    }

    @Test fun areaRejectsInvalidFix() {
        try {
            OpenFreeMapRouteCorridor.planArea(Double.NaN, lon)
            fail("Invalid GPS fix must not plan a download")
        } catch (_: IllegalArgumentException) { }
    }
}
