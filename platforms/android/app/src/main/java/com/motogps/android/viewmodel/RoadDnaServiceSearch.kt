package com.motogps.android.viewmodel

import android.content.Context
import java.io.IOException

/** Adapter between the Road DNA map and the same exact offline service search
 * used by BERTino. One fixed radius for map searches; voice route planning
 * retains its own anchor and radius policy. */
internal object RoadDnaServiceSearch {
    fun categories(categoryId: String): List<String> = when (categoryId) {
        "ristoranti" -> listOf("restaurant")
        "hotel" -> listOf("hotel")
        "bar_cafe" -> listOf("bar", "cafe")
        "distributori" -> listOf("fuel")
        else -> emptyList()
    }

    fun nearby(context: Context, lat: Double, lon: Double, radiusKm: Int,
               categoryId: String): List<RoadDnaPoi> =
        nearbyWithSearch(lat, lon, radiusKm, categoryId) { category, centerLat, centerLon, radii, limit ->
            OfflinePoiCategorySearch.searchExactCategory(
                context, category, centerLat, centerLon, radiiKm = radii, limit = limit)
        }

    internal fun nearbyWithSearch(lat: Double, lon: Double, radiusKm: Int,
                                  categoryId: String,
                                  search: (String, Double, Double, List<Double>, Int) ->
                                      OfflinePoiCategorySearch.ExactCategoryQueryResult): List<RoadDnaPoi> {
        require(lat.isFinite() && lon.isFinite() && lat in -85.0..85.0 &&
            lon in -180.0..180.0 && radiusKm in 1..20)
        val kinds = categories(categoryId)
        if (kinds.isEmpty()) return emptyList()
        val raw = ArrayList<PlaceSearchResult>()
        for (kind in kinds) {
            val result = search(kind, lat, lon, listOf(radiusKm.toDouble()), 60)
            if (!result.indexAvailable) throw IOException("Indice servizi Photon assente o non leggibile")
            raw.addAll(result.candidates)
        }
        return OfflinePoiCategorySearch.dedupeAndSelectExactPois(
            raw, lat, lon, radiusKm.toDouble(), limit = 60).map { place ->
            val kind = if (kinds.size == 1) kinds.single()
                else if (place.photonKind == "cafe") "cafe" else "bar"
            RoadDnaPoi(
                name = place.name,
                category = OfflinePoiCategorySearch.italianSubtypeLabel(place.photonKind, kind),
                approximateArea = false,
                distanceMeters = (place.distanceMeters ?: 0.0).toInt(),
                latitude = place.latitude, longitude = place.longitude,
                // The shared service query includes representative OSM ways.
                // Do not assert exact entrances; explicit routing is permitted
                // just like in the BERTino service picker.
                exactLocation = false, serviceCategory = kind
            )
        }
    }

    /** Geoapify augments, never replaces, the authoritative offline pins.
     * Same-name nearby records are duplicates; a same-name branch farther away
     * or a differently named nearby business is kept. */
    internal fun additionalOnline(offline: List<RoadDnaPoi>,
                                  online: List<RoadDnaOnlinePoi>,
                                  lat: Double, lon: Double, radiusKm: Int): List<RoadDnaOnlinePoi> {
        fun duplicate(a: String, aLat: Double, aLon: Double,
                      b: String, bLat: Double, bLon: Double): Boolean {
            val name = PhotonOfflineRanking.normalize(a)
            return name.isNotEmpty() && name == PhotonOfflineRanking.normalize(b) &&
                OfflinePoiCategorySearch.haversineMeters(aLat, aLon, bLat, bLon) <= 150.0
        }
        val selected = ArrayList<RoadDnaOnlinePoi>()
        val ranked = online.asSequence()
            .filter { it.latitude.isFinite() && it.longitude.isFinite() &&
                it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
            .map { it to OfflinePoiCategorySearch.haversineMeters(lat, lon, it.latitude, it.longitude) }
            .filter { it.second <= radiusKm * 1000.0 }
            .sortedWith(compareBy<Pair<RoadDnaOnlinePoi, Double>> { it.second }.thenBy { it.first.name })
        for ((poi, distance) in ranked) {
            if (offline.any { duplicate(it.name, it.latitude, it.longitude,
                    poi.name, poi.latitude, poi.longitude) }) continue
            if (selected.any { duplicate(it.name, it.latitude, it.longitude,
                    poi.name, poi.latitude, poi.longitude) }) continue
            selected.add(poi.copy(distanceMeters = distance.toInt()))
        }
        return selected.take(60)
    }
}
