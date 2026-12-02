package com.motogps.android

import com.motogps.android.routing.OnlineValhallaRouter
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import com.motogps.android.routing.ValhallaRouteLocations
import com.motogps.android.routing.ValhallaRouteValidation
import com.motogps.android.routing.ValhallaAccessMismatch
import com.motogps.android.viewmodel.RoadDnaAreaAccess
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ValhallaWaypointsTest {
    private val stops = listOf(45.7 to 9.2, 45.9 to 9.4)

    @Test fun distantEndpointProducesTypedAccessIssueWithoutRelaxingSnapLimit() {
        // Polyline6: (0,0) -> (0,0.001), requested stop is (0,0.009).
        val leg = JSONObject().put("shape", "???o}@")
        val response = JSONObject().put("trip", JSONObject().put("legs", JSONArray().put(leg)))
        try {
            ValhallaRouteValidation.requireValid(response, listOf(0.0 to 0.0, 0.0 to 0.009), false)
            fail("Distant endpoint must not be accepted")
        } catch (e: ValhallaAccessMismatch) {
            assertEquals(1, e.locationIndex)
            assertEquals(0.0 to 0.009, e.requested)
            assertEquals(0.001, e.roadPoint.second, 0.000001)
            assertTrue(e.distanceMeters > 300)
            val candidate = requireNotNull(RoadDnaAreaAccess.pointCandidate(e.roadPoint, e.distanceMeters))
            assertEquals(e.roadPoint.first, candidate.latitude, 0.0)
            assertEquals(e.roadPoint.second, candidate.longitude, 0.0)
        }
    }

    @Test fun rejectedIntermediateStopRetainsItsOrderedIndex() {
        val legs = JSONArray()
            .put(JSONObject().put("shape", "???o}@"))
            .put(JSONObject().put("shape", "???o}@"))
        val response = JSONObject().put("trip", JSONObject().put("legs", legs))
        try {
            ValhallaRouteValidation.requireValid(
                response, listOf(0.0 to 0.0, 0.0 to 0.009, 0.0 to 0.001), false
            )
            fail("Intermediate stop with distant correlation must be rejected")
        } catch (e: ValhallaAccessMismatch) {
            assertEquals(1, e.locationIndex)
            assertEquals(0.0 to 0.009, e.requested)
            val candidate = requireNotNull(RoadDnaAreaAccess.pointCandidate(e.roadPoint, e.distanceMeters))
            val replacement = RoadDnaAreaAccess.roadPlace("Venezia", candidate)
            assertEquals("Venezia · sosta stradale", replacement.name)
            assertEquals(0.001, replacement.longitude, 0.000001)
            assertFalse(replacement.requiresRoadAccess)
        }
    }

    @Test fun distantCoverageFailureDoesNotOfferArbitraryRoadPoint() {
        assertNull(RoadDnaAreaAccess.pointCandidate(45.0 to 7.0, 3000.0))
        assertNull(RoadDnaAreaAccess.pointCandidate(Double.NaN to 7.0, 848.0))
        assertNotNull(RoadDnaAreaAccess.pointCandidate(45.0 to 7.0, 848.0))
        assertEquals(300.0, ValhallaRouteValidation.MAX_SNAP_M, 0.0)
    }

    @Test fun stopsAreOrderedBreakLocations() {
        val json = OnlineValhallaRouter.request(
            45.5, 9.0, 46.1, 9.6, waypoints = stops)
        val locations = json.getJSONArray("locations")
        assertEquals(4, locations.length())
        assertEquals(45.7, locations.getJSONObject(1).getDouble("lat"), 0.000001)
        assertEquals(45.9, locations.getJSONObject(2).getDouble("lat"), 0.000001)
        assertEquals(46.1, locations.getJSONObject(3).getDouble("lat"), 0.000001)
        for (i in 0 until locations.length()) {
            assertEquals("break", locations.getJSONObject(i).getString("type"))
        }
    }

    @Test fun multipointTouringDisablesUnsupportedAlternatesOnly() {
        val prefs = RoutePreferences(style = RouteStyle.TOURING, curveLevel = 3)
        val multi = OnlineValhallaRouter.request(
            45.5, 9.0, 46.1, 9.6, preferences = prefs, waypoints = stops)
        assertFalse(multi.has("alternates"))
        assertTrue(multi.getJSONObject("costing_options")
            .getJSONObject("motorcycle").getBoolean("exclude_unpaved"))
        val direct = OnlineValhallaRouter.request(
            45.5, 9.0, 46.1, 9.6, preferences = prefs)
        assertFalse(direct.has("alternates"))
        assertEquals("motorcycle", direct.getString("costing"))
    }

    @Test fun reroutingKeepsPendingStopsAndGpsHeading() {
        val json = OnlineValhallaRouter.request(
            45.81, 9.33, 46.1, 9.6, rerouting = true,
            gpsBearing = 120f, waypoints = stops.drop(1))
        val locations = json.getJSONArray("locations")
        assertEquals(3, locations.length())
        assertEquals(45.9, locations.getJSONObject(1).getDouble("lat"), 0.000001)
        assertEquals(120.0, locations.getJSONObject(0).getDouble("heading"), 0.0)
    }

    @Test fun gpsDirectionIsIntegerAndUsedOnMovingDeparture() {
        val request = OnlineValhallaRouter.request(
            45.81, 9.33, 46.1, 9.6,
            gpsBearing = 359.8f, rerouting = false)
        val origin = request.getJSONArray("locations").getJSONObject(0)
        assertEquals(0, origin.getInt("heading"))
        assertEquals(35, origin.getInt("heading_tolerance"))
        assertEquals(35, origin.getInt("radius"))
        assertTrue(origin.get("heading") is Int)

        val west = OnlineValhallaRouter.request(
            45.81, 9.33, 46.1, 9.6,
            gpsBearing = -90f, rerouting = true)
        assertEquals(270,
            west.getJSONArray("locations").getJSONObject(0).getInt("heading"))
        val stationary = OnlineValhallaRouter.request(45.81, 9.33, 46.1, 9.6)
        assertFalse(stationary.getJSONArray("locations").getJSONObject(0).has("heading"))
    }

    @Test fun marksReachedWaypointsOneByOne() {
        assertEquals(0, ValhallaRouteLocations.nextIndex(0, stops, 45.5, 9.0))
        assertEquals(1, ValhallaRouteLocations.nextIndex(0, stops, 45.7, 9.2))
        assertEquals(2, ValhallaRouteLocations.nextIndex(1, stops, 45.9, 9.4))
        assertEquals(2, ValhallaRouteLocations.nextIndex(2, stops, 45.9, 9.4))
    }

    @Test fun ordinaryRouteStaysTwoPoint() {
        assertEquals(2, OnlineValhallaRouter.request(
            45.5, 9.0, 46.1, 9.6).getJSONArray("locations").length())
    }

    @Test(expected = IllegalArgumentException::class)
    fun tooManyWaypointsRejected() {
        ValhallaRouteLocations.build(45.5, 9.0, 46.1, 9.6,
            List(ValhallaRouteLocations.MAX_STOPS + 1) { 45.7 to 9.2 })
    }
}
