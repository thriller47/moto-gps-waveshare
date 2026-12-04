package com.motogps.android.routing

import com.motogps.android.viewmodel.PhotonStreetHint
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StreetHintRoutingTest {
    private val points = listOf(44.0 to 7.0, 44.001 to 7.001, 44.002 to 7.002)
    private fun shape(vararg points: Pair<Double, Double>): String {
        var lat = 0L
        var lon = 0L
        return buildString {
            fun number(delta: Long) {
                var value = if (delta < 0) (delta shl 1).inv() else delta shl 1
                while (value >= 32) {
                    append(((value and 31) or 32).toInt().plus(63).toChar())
                    value = value shr 5
                }
                append((value.toInt() + 63).toChar())
            }
            for (p in points) {
                val a = Math.round(p.first * 1e6)
                val b = Math.round(p.second * 1e6)
                number(a - lat)
                number(b - lon)
                lat = a; lon = b
            }
        }
    }

    private fun request() = JSONObject().put("locations",
        ValhallaRouteLocations.build(points[0].first, points[0].second,
            points[2].first, points[2].second, listOf(points[1]), true, 80f, true))
        .put("costing", "motorcycle")
        .put("costing_options", JSONObject().put("motorcycle", JSONObject().put("exclude_ferries", true)))

    private fun response(request: JSONObject, reject: Set<Int> = emptySet(),
                         shift: Double = 0.0, ferry: Boolean = false): JSONObject {
        val locations = request.getJSONArray("locations")
        val returned = JSONArray()
        for (i in (0 until locations.length()).reversed()) {
            val loc = JSONObject(locations.getJSONObject(i).toString()).put("original_index", i)
            if (loc.has("street")) loc.put("street_matched", i !in reject)
                .put("street_score", if (i in reject) 0.0 else 1.0)
            returned.put(loc)
        }
        val mid = points[1].first + shift to points[1].second
        return JSONObject().put("trip", JSONObject().put("locations", returned)
            .put("summary", JSONObject().put("has_ferry", ferry))
            .put("legs", JSONArray().put(JSONObject().put("shape", shape(points[0], mid)))
                .put(JSONObject().put("shape", shape(mid, points[2])))))
    }

    @Test fun canonicalMetadataOnly() {
        assertEquals("Via Roma", PhotonStreetHint.online("house", "building", "12", "Via Roma", "12"))
        assertEquals("Corso Francia", PhotonStreetHint.online("street", "highway", "Corso Francia", "", ""))
        assertNull(PhotonStreetHint.online("house", "amenity", "Bar", "Via Roma", "12"))
        assertNull(PhotonStreetHint.online("city", "place", "Cuneo", "Via Roma", ""))
        assertEquals("Via Roma", PhotonStreetHint.offline("street", "Via Roma", "", ""))
        assertEquals("Via Roma", PhotonStreetHint.offline("house", "12", "Via Roma", "12"))
        assertNull(PhotonStreetHint.offline("hotel", "Hotel", "Via Roma", "12"))
    }

    @Test fun parsedPhotonAddressesKeepCanonicalStreetWithoutHouseNumber() {
        fun feature(type: String, key: String, name: String, street: String, house: String, lon: Double) =
            JSONObject().put("geometry", JSONObject().put("type", "Point")
                .put("coordinates", JSONArray().put(lon).put(44.0)))
                .put("properties", JSONObject().put("type", type).put("osm_key", key)
                    .put("name", name).put("street", street).put("housenumber", house))
        val response = JSONObject().put("features", JSONArray()
            .put(feature("house", "building", "12", "Via Roma", "12", 7.0))
            .put(feature("house", "amenity", "Bar", "Via Roma", "14", 7.001))
            .put(feature("street", "highway", "Corso Francia", "", "", 7.002)))
        val places = com.motogps.android.viewmodel.PhotonPlaceSearch.parse(response)
        assertEquals(listOf("Via Roma", null, "Corso Francia"), places.map { it.photonStreetHint })
        assertEquals("Via Roma 12", places.first().address)
    }

    @Test fun retriesOnlyRejectedIndicesAndPreservesRequest() {
        val original = request()
        val seen = mutableListOf<JSONObject>()
        val result = StreetHintRouting.route(original, listOf("Via Falsa", "Corso Roma"), points, true,
            calculate = { r -> seen.add(r); response(r, if (seen.size == 1) setOf(1) else emptySet()) })
        assertEquals(2, seen.size)
        assertFalse(seen[1].getJSONArray("locations").getJSONObject(0).has("street"))
        assertFalse(seen[1].getJSONArray("locations").getJSONObject(1).has("street"))
        assertEquals("Corso Roma", seen[1].getJSONArray("locations").getJSONObject(2).getString("street"))
        assertEquals(80, seen[1].getJSONArray("locations").getJSONObject(0).getInt("heading"))
        assertEquals(original.getJSONObject("costing_options").toString(),
            seen[1].getJSONObject("costing_options").toString())
        assertFalse(original.getJSONArray("locations").getJSONObject(1).has("street"))
        assertEquals(setOf(2), result.targets.keys)
    }

    @Test fun usesRealEndpointNotOriginalLocation() {
        val result = StreetHintRouting.route(request(), listOf("Via Roma", null), points, true,
            calculate = { response(it, shift = 0.00053) })
        assertEquals(44.00153, result.targets.getValue(1).first, 0.000001)
        val route = JSONObject().put("provider", "valhalla-local")
        StreetHintRouting.writeTargets(route, result.targets)
        assertEquals(result.targets, StreetHintRouting.readTargets(route, 2))
        route.put("provider", "valhalla-online")
        assertTrue(StreetHintRouting.readTargets(route, 2).isEmpty())
    }

    @Test fun noHintsIsSingleUnchangedRequest() {
        val original = request()
        var calls = 0
        val result = StreetHintRouting.route(original, emptyList(), points, true,
            calculate = { calls++; assertSame(original, it); response(it) })
        assertEquals(1, calls)
        assertTrue(result.targets.isEmpty())
    }

    @Test fun missingMatchMetadataIsRetriedWithoutHints() {
        var calls = 0
        val result = StreetHintRouting.route(request(), listOf("Via Roma", null), points, true,
            calculate = {
                calls++
                response(it).also { r ->
                    r.getJSONObject("trip").getJSONArray("locations").getJSONObject(1).remove("street_matched")
                }
            })
        assertEquals(2, calls)
        assertTrue(result.targets.isEmpty())
    }

    @Test fun excessiveHintSnapIsNotAccepted() {
        var calls = 0
        val result = StreetHintRouting.route(request(), listOf("Via Roma", null), points, true,
            calculate = { calls++; response(it, shift = if (calls == 1) 0.0015 else 0.0) })
        assertEquals(2, calls)
        assertTrue(result.targets.isEmpty())
    }

    @Test fun nativeFailureRetriesOnceWithoutHints() {
        var calls = 0
        val result = StreetHintRouting.route(request(), listOf("Via Roma", null), points, true,
            calculate = {
                calls++
                if (calls == 1) error("unreachable")
                assertFalse(it.getJSONArray("locations").getJSONObject(1).has("street"))
                response(it)
            })
        assertEquals(2, calls)
        assertTrue(result.targets.isEmpty())
    }

    @Test fun failedRetainedHintNeverPublished() {
        var calls = 0
        try {
            StreetHintRouting.route(request(), listOf("Via Roma", "Corso Roma"), points, true,
                calculate = { calls++; response(it, if (calls == 1) setOf(1) else setOf(2)) })
            fail("Expected rejected retry")
        } catch (_: IllegalArgumentException) {
            assertEquals(2, calls)
        }
    }

    @Test fun ferryAndCoverageGuardsRemainMandatory() {
        for (ferry in listOf(true, false)) {
            try {
                StreetHintRouting.route(request(), listOf("Via Roma", null), points, true,
                    calculate = { response(it, ferry = ferry, shift = if (ferry) 0.0 else 0.004) })
                fail("Expected validation failure")
            } catch (_: IllegalArgumentException) { }
        }
    }
}
