package com.motogps.android.routing

import com.motogps.android.diagnostics.AiPipelineTrace

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Experimental public Valhalla HTTP fallback. This uses Valhalla's native /route
 * JSON format, not OSRM, and returns the same Moto-GPS BLE route envelope as JNI.
 * Keep only light, user-initiated traffic on the public FOSSGIS demo server.
 */
internal object OnlineValhallaRouter {
    private const val ENDPOINT = "https://valhalla1.openstreetmap.de/route"

    fun request(
        fromLat: Double, fromLon: Double, toLat: Double, toLon: Double,
        rerouting: Boolean = false, gpsBearing: Float? = null,
        preferences: RoutePreferences = RoutePreferences(),
        waypoints: List<Pair<Double, Double>> = emptyList(),
        strictBearing: Boolean = false
    ): JSONObject {
        val request = JSONObject()
            .put("locations", ValhallaRouteLocations.build(
                fromLat, fromLon, toLat, toLon, waypoints, rerouting, gpsBearing,
                strictBearing))
            .put("costing", "auto")
            .put("units", "km")
            .put("language", "it-IT")
            .put("directions_options", JSONObject().put("units", "kilometers").put("language", "it-IT"))
            .put("shape_format", "polyline6")
            .put("elevation_interval", 30)
        return ValhallaRouteLocations.suppressUnsupportedAlternates(
            preferences.applyTo(request))
    }

    fun route(
        fromLat: Double, fromLon: Double, toLat: Double, toLon: Double,
        rerouting: Boolean = false, gpsBearing: Float? = null,
        preferences: RoutePreferences = RoutePreferences(),
        waypoints: List<Pair<Double, Double>> = emptyList(),
        strictBearing: Boolean = false
    ): JSONObject {
        return AiPipelineTrace.measure("AI_VALHALLA","provider=online stops=${waypoints.size}") {
        val requestJson = request(
            fromLat, fromLon, toLat, toLon, rerouting, gpsBearing, preferences, waypoints,
            strictBearing)
        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            // Fail visibly rather than holding a recalculation for 25 seconds
            // on a congested public demo. Never auto-retry 429/503.
            connectTimeout = 8_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Moto-GPS-Android")
            setRequestProperty("X-Client-Id", "moto-gps-waveshare")
        }
        try {
            conn.outputStream.use { it.write(requestJson.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            if (status !in 200..299) {
                val details = conn.errorStream?.bufferedReader()?.use { it.readText() }
                    ?.take(180)?.replace("\n", " ") ?: ""
                if (status == 429) {
                    throw IOException("Valhalla online: limite richieste del server pubblico (HTTP 429)")
                }
                throw IOException("Valhalla online HTTP $status: $details")
            }
            val body = conn.inputStream.bufferedReader().use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(8192)
                var total = 0
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > 8 * 1024 * 1024) throw IOException("Risposta Valhalla online troppo grande")
                    sb.append(buf, 0, n)
                }
                sb.toString()
            }
            val response = JSONObject(body)
            ValhallaRouteValidation.requireValid(response,
                listOf(fromLat to fromLon) + waypoints + (toLat to toLon),
                preferences.avoidFerries)
            return ValhallaRouteAdapter.toMotoRoute(
                response, fromLat, fromLon, toLat, toLon, "valhalla-online")
        } finally {
            conn.disconnect()
        }
        }
    }
}
