package com.motogps.android.routing

import com.motogps.android.viewmodel.PhotonStreetHint
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

/** Only local Next uses this path. Original request indices: GPS=0, stops=1..n,
 * destination=n+1. Never attach a hint to the GPS origin. */
internal object StreetHintRouting {
    const val RADIUS_METERS = 100
    const val THRESHOLD = 0.6
    private const val KEY = "street_hint_targets"
    data class Result(val response: JSONObject, val targets: Map<Int, Pair<Double, Double>>)

    fun route(request: JSONObject, hints: List<String?>,
              requested: List<Pair<Double, Double>>, avoidFerries: Boolean,
              calculate: (JSONObject) -> JSONObject,
              diagnostic: (String) -> Unit = {}): Result {
        require(hints.isEmpty() || hints.size == requested.size - 1)
        val active = hints.mapIndexedNotNull { i, hint ->
            PhotonStreetHint.clean(hint)?.let { i + 1 to it }
        }.toMap()
        fun attempt(selected: Map<Int, String>): JSONObject {
            val payload = JSONObject(request.toString())
            val locations = payload.getJSONArray("locations")
            require(locations.length() == requested.size)
            for ((index, street) in selected) {
                locations.getJSONObject(index).put("street", street)
                    .put("street_radius", RADIUS_METERS).put("street_threshold", THRESHOLD)
            }
            return calculate(payload)
        }
        fun validated(response: JSONObject): JSONObject {
            ValhallaRouteValidation.requireValid(response, requested, avoidFerries)
            return response
        }
        if (active.isEmpty()) return Result(validated(calculate(request)), emptyMap())
        diagnostic("phase=request count=${active.size}")
        val first = try {
            attempt(active)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A correlated street may be unreachable. One baseline retry;
            // it must independently pass the same access/ferry checks.
            diagnostic("phase=route_error retry_without_hints=true type=${e.javaClass.simpleName}")
            return Result(validated(attempt(emptyMap())), emptyMap())
        }
        validated(first)
        val firstTargets = matchedTargets(first, active, requested)
        val rejected = active.keys - firstTargets.keys
        if (rejected.isEmpty()) {
            diagnostic("phase=accepted count=${firstTargets.size}")
            return Result(first, firstTargets)
        }
        // Never publish the first response: Valhalla can retain an unmatched
        // street name in arrival instructions even after geometry fallback.
        diagnostic("phase=retry rejected_indices=${rejected.sorted()} retained=${firstTargets.size}")
        val retained = active.filterKeys { it !in rejected }
        val retry = validated(attempt(retained))
        val retryTargets = matchedTargets(retry, retained, requested)
        require(retryTargets.keys == retained.keys) {
            "Correlazione stradale non confermata dopo il ricalcolo"
        }
        diagnostic("phase=accepted_after_retry count=${retryTargets.size}")
        return Result(retry, retryTargets)
    }

    private fun matchedTargets(response: JSONObject, active: Map<Int, String>,
                               requested: List<Pair<Double, Double>>): Map<Int, Pair<Double, Double>> {
        if (active.isEmpty()) return emptyMap()
        val trip = response.getJSONObject("trip")
        val locations = trip.optJSONArray("locations") ?: return emptyMap()
        val legs = trip.getJSONArray("legs")
        val byIndex = (0 until locations.length()).mapNotNull { locations.optJSONObject(it) }
            .groupBy { it.optInt("original_index", -1) }
        return active.mapNotNull { (index, street) ->
            val loc = byIndex[index]?.singleOrNull() ?: return@mapNotNull null
            val score = (loc.opt("street_score") as? Number)?.toDouble() ?: return@mapNotNull null
            if (loc.opt("street_matched") != true || loc.optString("street") != street ||
                !score.isFinite() || score < THRESHOLD || score > 1.0) return@mapNotNull null
            // The returned location lat/lon is the original request, not the
            // correlation. Read the actual arrival/departure polyline endpoints.
            val endpoint = ValhallaRouteAdapter.decodePolyline6(
                legs.getJSONObject(index - 1).getString("shape")).last()
            if (distance(requested[index], endpoint) > RADIUS_METERS) return@mapNotNull null
            if (index < requested.lastIndex) {
                val nextStart = ValhallaRouteAdapter.decodePolyline6(
                    legs.getJSONObject(index).getString("shape")).first()
                if (distance(requested[index], nextStart) > RADIUS_METERS ||
                    distance(endpoint, nextStart) > 10.0) return@mapNotNull null
            }
            index to endpoint
        }.toMap()
    }

    private fun distance(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val dLat = Math.toRadians(b.first - a.first)
        val dLon = Math.toRadians(b.second - a.second)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.first)) *
            cos(Math.toRadians(b.first)) * sin(dLon / 2).pow(2)
        return 2 * 6371008.8 * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    fun writeTargets(route: JSONObject, targets: Map<Int, Pair<Double, Double>>) {
        if (targets.isEmpty()) return
        route.put(KEY, JSONArray().apply {
            targets.forEach { (index, point) ->
                put(JSONObject().put("index", index).put("lat", point.first).put("lon", point.second))
            }
        })
    }

    fun readTargets(route: JSONObject, lastIndex: Int): Map<Int, Pair<Double, Double>> {
        // Never trust a similarly named field from an online routing response.
        if (route.optString("provider") != "valhalla-local") return emptyMap()
        val array = route.optJSONArray(KEY) ?: return emptyMap()
        val result = mutableMapOf<Int, Pair<Double, Double>>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val index = item.optInt("index", -1)
            val lat = item.optDouble("lat", Double.NaN)
            val lon = item.optDouble("lon", Double.NaN)
            if (index in 1..lastIndex && lat in -90.0..90.0 && lon in -180.0..180.0)
                result[index] = lat to lon
        }
        return result
    }
}
