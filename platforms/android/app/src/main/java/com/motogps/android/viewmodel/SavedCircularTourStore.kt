package com.motogps.android.viewmodel

import android.content.Context
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import com.motogps.android.routing.RoutePreferencesCodec
import org.json.JSONArray
import org.json.JSONObject

/** Save a tour PLAN, not its obsolete route geometry, for later Valhalla recalculation. */
data class SavedCircularTour(
    val id: String,
    val title: String,
    val departure: Pair<Double, Double>,
    val desiredKm: Int,
    val orientationDegrees: Int,
    val mandatory: List<PlaceSearchResult>,
    val via: List<PlaceSearchResult>,
    val preferences: RoutePreferences
)

internal object SavedCircularTourStore {
    private const val PREFS = "moto_saved_circular_tours"
    private const val KEY = "tours"
    const val MAX_TOURS = 30

    fun read(context: Context): List<SavedCircularTour> = try {
        decode(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "[]").orEmpty())
    } catch (_: Exception) { emptyList() }

    fun save(context: Context, tour: SavedCircularTour): List<SavedCircularTour> {
        val existing = read(context)
        // Saving a revised tour under the same name updates its entry instead
        // of filling the local archive with indistinguishable duplicates.
        val updated = (listOf(tour) + existing.filterNot {
            it.id == tour.id || it.title.equals(tour.title, ignoreCase = true)
        }).take(MAX_TOURS)
        require(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, encode(updated)).commit()) {
            "Impossibile salvare il tour sul telefono"
        }
        return updated
    }

    fun remove(context: Context, id: String): List<SavedCircularTour> {
        val updated = read(context).filterNot { it.id == id }
        require(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, encode(updated)).commit()) {
            "Impossibile eliminare il tour"
        }
        return updated
    }

    internal fun encode(tours: List<SavedCircularTour>): String =
        JSONArray().apply { tours.forEach { put(toJson(it)) } }.toString()

    internal fun decode(raw: String): List<SavedCircularTour> {
        val array = JSONArray(raw)
        return (0 until minOf(array.length(), MAX_TOURS)).mapNotNull { index ->
            try { fromJson(array.getJSONObject(index)) } catch (_: Exception) { null }
        }
    }

    private fun point(place: PlaceSearchResult): JSONObject = JSONObject()
        .put("name", place.name)
        .put("address", place.address)
        .put("area", place.displayArea)
        .put("lat", place.latitude)
        .put("lon", place.longitude)
        .put("automaticRouteHint", place.automaticRouteHint)
        .apply { place.photonStreetHint?.let { put("photonStreetHint", it) } }

    private fun point(obj: JSONObject, allowLegacySynthetic: Boolean = false): PlaceSearchResult {
        val lat = obj.getDouble("lat")
        val lon = obj.getDouble("lon")
        require(lat.isFinite() && lon.isFinite() &&
            lat in -90.0..90.0 && lon in -180.0..180.0)
        return PlaceSearchResult(obj.optString("name"), obj.optString("address"),
            obj.optString("area"), lat, lon,
            photonStreetHint = PhotonStreetHint.clean(obj.optString("photonStreetHint", "")),
            automaticRouteHint = obj.optBoolean("automaticRouteHint", allowLegacySynthetic &&
                AutomaticRouteHints.legacySynthetic(obj.optString("name"), obj.optString("area"), obj.optString("address"))))
    }

    private fun toJson(tour: SavedCircularTour): JSONObject {
        return JSONObject()
            .put("version", 1).put("id", tour.id).put("title", tour.title)
            .put("startLat", tour.departure.first).put("startLon", tour.departure.second)
            .put("desiredKm", tour.desiredKm)
            .put("orientation", tour.orientationDegrees)
            .put("mandatory", JSONArray().apply { tour.mandatory.forEach { put(point(it)) } })
            .put("via", JSONArray().apply { tour.via.forEach { put(point(it)) } })
            .put("preferences", RoutePreferencesCodec.encode(tour.preferences))
    }

    private fun fromJson(obj: JSONObject): SavedCircularTour {
        require(obj.getInt("version") == 1)
        val lat = obj.getDouble("startLat")
        val lon = obj.getDouble("startLon")
        require(lat.isFinite() && lon.isFinite() &&
            lat in -90.0..90.0 && lon in -180.0..180.0)
        val desired = obj.getInt("desiredKm")
        val orientation = obj.getInt("orientation")
        require(desired in 30..300 && orientation in 0..359)
        val pref = obj.getJSONObject("preferences")
        val mandatory = obj.getJSONArray("mandatory").let { arr ->
            (0 until arr.length()).map { point(arr.getJSONObject(it)).copy(automaticRouteHint = false) }
        }
        val via = obj.getJSONArray("via").let { arr ->
            (0 until arr.length()).map { index ->
                val item = arr.getJSONObject(index)
                val decoded = point(item, allowLegacySynthetic = true)
                // Never promote a saved compulsory user point to a synthetic hint.
                if (mandatory.any { it.latitude == decoded.latitude && it.longitude == decoded.longitude &&
                        it.name == decoded.name }) decoded.copy(automaticRouteHint = false) else decoded
            }
        }
        require(via.size <= 8 && mandatory.size <= 8)
        return SavedCircularTour(obj.getString("id"), obj.getString("title"),
            lat to lon, desired, orientation, mandatory, via,
            RoutePreferencesCodec.decode(pref, RouteStyle.PANORAMIC))
    }
}
