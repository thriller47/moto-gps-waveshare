package com.motogps.android.viewmodel

import com.motogps.android.routing.ValhallaRouteValidation
import org.json.JSONObject
import kotlin.math.*

/** Only synthetic planner hints use their validated, ordered Valhalla leg endpoint.
 * User stops and the destination never enter this map. */
internal object AutomaticRouteHints {
    // Older v1 records had no provenance flag. Recover only the unambiguous
    // planner label; ambiguous old RoadDNA anchors are not silently moved.
    fun legacySynthetic(name: String, area: String, address: String): Boolean =
        address.isEmpty() && area == "Tour automatico" &&
            name.matches(Regex("Tappa automatica [1-8]"))

    fun targets(route: JSONObject, stops: List<PlaceSearchResult>): Map<Int, Pair<Double, Double>> {
        if (stops.none { it.automaticRouteHint }) return emptyMap()
        require(route.optString("provider") in setOf("valhalla-local", "valhalla-online")) {
            "Tappe automatiche: tratta Valhalla non verificabile"
        }
        val geometry = route.getJSONArray("geometry_gcj02")
        val legs = route.getJSONArray("leg_summaries")
        require(legs.length() == stops.size + 1 && geometry.length() >= 2) {
            "Tappe automatiche: numero tratte non verificabile"
        }
        val result = mutableMapOf<Int, Pair<Double, Double>>()
        var previous = 0
        for (i in 0 until legs.length()) {
            val end = legs.getJSONObject(i).optInt("end_point_index", -1)
            require(end > previous && end < geometry.length()) { "Tappe automatiche: ordine tratte non valido" }
            previous = end
            val stop = stops.getOrNull(i) ?: continue
            if (!stop.automaticRouteHint) continue
            val point = geometry.getJSONObject(end)
            val lat = point.optDouble("latitude_deg", Double.NaN)
            val lon = point.optDouble("longitude_deg", Double.NaN)
            require(lat in -90.0..90.0 && lon in -180.0..180.0) { "Tappa automatica: coordinata non valida" }
            val requested = stop.latitude to stop.longitude
            val endpoint = lat to lon
            val dLat = Math.toRadians(lat - requested.first)
            val dLon = Math.toRadians(lon - requested.second)
            val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(requested.first)) *
                cos(Math.toRadians(lat)) * sin(dLon / 2).pow(2)
            val meters = 2 * 6371008.8 * asin(sqrt(h.coerceIn(0.0, 1.0)))
            require(meters.isFinite() && meters <= ValhallaRouteValidation.MAX_SNAP_M) {
                "Tappa automatica fuori copertura"
            }
            result[i + 1] = endpoint
        }
        require(previous == geometry.length() - 1) { "Tappe automatiche: ultima tratta incompleta" }
        return result
    }
}
