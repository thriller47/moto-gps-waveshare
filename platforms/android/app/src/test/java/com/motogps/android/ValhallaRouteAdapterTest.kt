package com.motogps.android

import com.motogps.android.routing.ValhallaRouteAdapter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToLong

class ValhallaRouteAdapterTest {
    private fun encode(points: List<Pair<Double, Double>>): String {
        var lastLat = 0L
        var lastLon = 0L
        val output = StringBuilder()
        fun writeDelta(delta: Long) {
            var bits = if (delta < 0) (delta shl 1).inv() else delta shl 1
            while (bits >= 32L) {
                output.append(((32L or (bits and 31L)) + 63L).toInt().toChar())
                bits = bits shr 5
            }
            output.append((bits + 63L).toInt().toChar())
        }
        points.forEach { (lat, lon) ->
            val latE6 = (lat * 1_000_000).roundToLong()
            val lonE6 = (lon * 1_000_000).roundToLong()
            writeDelta(latE6 - lastLat)
            writeDelta(lonE6 - lastLon)
            lastLat = latE6
            lastLon = lonE6
        }
        return output.toString()
    }

    @Test
    fun decodesPolyline6WithNegativeLongitudeAndTightCorners() {
        val input = listOf(
            42.506300 to -1.521800,
            42.506305 to -1.521790,
            42.506400 to -1.521810,
            42.506410 to -1.521820
        )
        val actual = ValhallaRouteAdapter.decodePolyline6(encode(input))
        assertEquals(input.size, actual.size)
        for (i in input.indices) {
            assertEquals(input[i].first, actual[i].first, 0.000001)
            assertEquals(input[i].second, actual[i].second, 0.000001)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTruncatedPolyline() {
        ValhallaRouteAdapter.decodePolyline6("~")
    }

    @Test
    fun convertsMultipleLegsToContinuousBleGeometry() {
        val first = listOf(45.10000 to 9.20000, 45.10010 to 9.20020)
        val second = listOf(first.last(), 45.10020 to 9.20030)
        fun leg(points: List<Pair<Double, Double>>) = JSONObject()
            .put("shape", encode(points))
            .put("summary", JSONObject().put("length", 0.5).put("time", 50))
            .put("maneuvers", JSONArray().put(
                JSONObject().put("type", 10)
                    .put("begin_shape_index", 0)
                    .put("length", 0.5)
                    .put("instruction", "Svolta a destra")
                    .put("street_names", JSONArray().put("Via Roma"))
            ))
        val trip = JSONObject()
            .put("summary", JSONObject().put("length", 1.0).put("time", 100))
            .put("legs", JSONArray().put(leg(first)).put(leg(second)))
        val result = ValhallaRouteAdapter.toMotoRoute(
            JSONObject().put("trip", trip), 45.1, 9.2, 45.1002, 9.2003)
        val route = result.getJSONObject("route")
        assertEquals(3, route.getJSONArray("geometry_gcj02").length())
        assertEquals(2, route.getJSONArray("maneuvers").length())
        val legs = route.getJSONArray("leg_summaries")
        assertEquals(2, legs.length())
        assertEquals(1, legs.getJSONObject(0).getInt("end_point_index"))
        assertEquals(2, legs.getJSONObject(1).getInt("end_point_index"))
        assertEquals(500L, legs.getJSONObject(0).getLong("distance_m"))
        assertEquals(50L, legs.getJSONObject(1).getLong("duration_s"))
        assertEquals("Via Roma", route.getJSONArray("maneuvers").getJSONObject(0)
            .getString("road_name"))
        assertEquals(1000L, route.getLong("total_distance_m"))
        assertEquals(100L, route.getLong("estimated_duration_s"))
        assertEquals("valhalla-local", route.getString("provider"))
        assertTrue(result.getInt("protocol_version") == 1)
    }

    @Test
    fun consecutiveRoundaboutsTreatExitsAsPartOfTheirEntrance() {
        // Real Valhalla uses type 26 for enter and 27 for exit. The latter
        // must not become a second 0-m roundabout on the dashboard.
        val points = (0..10).map { 45.0 to (9.0 + it * 0.0002) }
        fun step(type: Int, begin: Int, end: Int = begin) = JSONObject()
            .put("type", type)
            .put("begin_shape_index", begin)
            .put("end_shape_index", end)
            .put("roundabout_exit_count", if (type == 26) 2 else 0)
            .put("instruction", "Test roundabout")
        val leg = JSONObject()
            .put("shape", encode(points))
            .put("summary", JSONObject().put("length", 0.3))
            .put("maneuvers", JSONArray()
                .put(step(1, 0))
                .put(step(26, 2, 4))
                .put(step(27, 4))
                .put(step(26, 6, 8))
                .put(step(27, 8))
                .put(step(4, 10)))
        val trip = JSONObject()
            .put("summary", JSONObject().put("length", 0.3).put("time", 30))
            .put("legs", JSONArray().put(leg))
        val route = ValhallaRouteAdapter.toMotoRoute(
            JSONObject().put("trip", trip), 45.0, 9.0, 45.0, 9.002)
            .getJSONObject("route")
        val maneuvers = route.getJSONArray("maneuvers")
        assertEquals("roundabout", maneuvers.getJSONObject(1).getString("type"))
        assertEquals("continue", maneuvers.getJSONObject(2).getString("type"))
        assertEquals("roundabout", maneuvers.getJSONObject(3).getString("type"))
        assertEquals("continue", maneuvers.getJSONObject(4).getString("type"))

        val plan = com.motogps.android.routing.ValhallaTurnGuidance.fromRoute(route)
        assertEquals(3, plan.actions.size) // two roundabouts + arrival
        assertEquals(2L, plan.next(plan.totalShapeMeters.toLong())!!.action.index)
        val afterFirstExit = (plan.totalShapeMeters -
            plan.actions[0].releaseMeters - 20.0).toLong()
        val next = plan.next(afterFirstExit)!!
        assertEquals(4L, next.action.index)
        assertEquals("roundabout", next.action.type)
        assertTrue("The next real roundabout must have a positive approach distance",
            next.meters > 0L)
    }

    @Test
    fun rejectsOutOfCoverageAndFerryEvenWhenEngineReturnsSuccess() {
        val a = 45.0 to 7.0
        val b = 45.01 to 7.01
        val c = 45.02 to 7.02
        fun leg(from: Pair<Double,Double>, to: Pair<Double,Double>, ferry: Boolean = false) =
            JSONObject().put("shape",encode(listOf(from,to)))
                .put("summary",JSONObject().put("has_ferry",false))
                .put("maneuvers",JSONArray().put(JSONObject().put("type",if(ferry) 28 else 8)))
        fun response(vararg legs: JSONObject) = JSONObject().put("trip",
            JSONObject().put("legs",JSONArray(legs.toList())))
        fun validate(raw: JSONObject, requested: List<Pair<Double,Double>>, avoid: Boolean = true) =
            com.motogps.android.routing.ValhallaRouteValidation.requireValid(raw,requested,avoid)
        validate(response(leg(a,b),leg(b,c)),listOf(a,b,c))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            validate(response(leg(a,b)),listOf(a,c))
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            validate(response(leg(a,c),leg(c,b)),listOf(a,b,b))
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            validate(response(leg(a,b,true)),listOf(a,b))
        }
        validate(response(leg(a,b,true)),listOf(a,b),false)
        val marked = leg(a,b).put("summary",JSONObject().put("has_ferry",true))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            validate(response(marked),listOf(a,b))
        }
    }

    @Test
    fun identifiesOnlineRoutesWithoutChangingMotoBleEnvelope() {
        val points = listOf(45.0 to 9.0, 45.001 to 9.001)
        val leg = JSONObject()
            .put("shape", encode(points))
            .put("summary", JSONObject().put("length", 0.2))
            .put("maneuvers", JSONArray().put(
                JSONObject().put("type", 1).put("begin_shape_index", 0)
                    .put("instruction", "Prosegui")))
        val trip = JSONObject().put("summary", JSONObject().put("length", 0.2)
            .put("time", 35))
            .put("legs", JSONArray().put(leg))
        val response = ValhallaRouteAdapter.toMotoRoute(
            JSONObject().put("trip", trip), 45.0, 9.0, 45.001, 9.001,
            provider = "valhalla-online")
        assertEquals(1, response.getInt("protocol_version"))
        assertEquals("valhalla-online", response.getJSONObject("route").getString("provider"))
        assertEquals(2, response.getJSONObject("route").getJSONArray("geometry_gcj02").length())
    }

}
