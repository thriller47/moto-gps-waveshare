package com.motogps.android.viewmodel

import android.content.Context
import com.motogps.android.ai.MotoAiRouteParser
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Nearby OSM POIs indexed from the Italy PBF into the existing Photon v2 SQLite.
 * Older Photon v2 indexes do not have `poi_places`: caller then uses the normal
 * Photon search without pretending a name search is an exhaustive category scan.
 */
internal object OfflinePoiCategorySearch {
    private const val DUPLICATE_SAME_NAME_DISTANCE_METERS = 150.0
    private const val DUPLICATE_SAME_SPOT_DISTANCE_METERS = 25.0

    enum class OnlineStatus { NOT_TRIED, OK, UNAVAILABLE }

    data class ExactCategoryQueryResult(
        val indexAvailable: Boolean,
        val radiusKmUsed: Double,
        val candidates: List<PlaceSearchResult>,
        val onlineStatus: OnlineStatus = OnlineStatus.NOT_TRIED
    )

    private val synonyms = mapOf(
        "distributore" to listOf("fuel"),
        "distributori" to listOf("fuel"),
        "benzinaio" to listOf("fuel"),
        "benzinai" to listOf("fuel"),
        "distributore benzina" to listOf("fuel"),
        "distributori benzina" to listOf("fuel"),
        "distributore carburante" to listOf("fuel"),
        "distributori carburante" to listOf("fuel"),
        "stazione di servizio" to listOf("fuel"),
        "stazioni di servizio" to listOf("fuel"),
        "ristorante" to listOf("restaurant"),
        "ristoranti" to listOf("restaurant"),
        "trattoria" to listOf("restaurant"),
        "trattorie" to listOf("restaurant"),
        "osteria" to listOf("restaurant"),
        "osterie" to listOf("restaurant"),
        "bar" to listOf("bar", "cafe"),
        "caffe" to listOf("cafe", "bar"),
        "caffetteria" to listOf("cafe", "bar"),
        "caffetterie" to listOf("cafe", "bar"),
        "pub" to listOf("bar"),
        "albergo" to listOf("hotel"),
        "alberghi" to listOf("hotel"),
        "hotel" to listOf("hotel"),
        "motel" to listOf("hotel"),
        "pensione" to listOf("hotel"),
        "pensioni" to listOf("hotel"),
        "affittacamere" to listOf("hotel"),
        "ostello" to listOf("hotel"),
        "ostelli" to listOf("hotel")
    )

    fun categories(query: String): List<String> =
        synonyms[PhotonOfflineRanking.normalize(query)].orEmpty()

    fun available(context: Context): Boolean {
        val file = OfflinePhotonPlaceSearch.file(context)
        if (!file.isFile) return false
        return try {
            OfflinePhotonPlaceSearch.withReadOnlyDb(context) { db ->
                db.version == 2 && db.rawQuery(
                    "SELECT 1 FROM sqlite_master WHERE type='table' AND name='poi_places'",
                    null
                ).use { it.moveToFirst() }
            }
        } catch (_: Exception) {
            false
        }
    }

    fun haversineMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double
    ): Double {
        val radLat1 = Math.toRadians(lat1)
        val radLat2 = Math.toRadians(lat2)
        val dLat = radLat2 - radLat1
        val dLon = Math.toRadians(lon2 - lon1)
        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val h = sinLat * sinLat + cos(radLat1) * cos(radLat2) * sinLon * sinLon
        return 6_371_000.0 * 2.0 * atan2(sqrt(h.coerceIn(0.0, 1.0)), sqrt((1.0 - h).coerceAtLeast(0.0)))
    }

    internal fun italianSubtypeLabel(subtype: String, category: String): String = when (subtype.trim().lowercase()) {
        "fuel" -> "Distributore"
        "restaurant" -> "Ristorante"
        "fast_food" -> "Fast food"
        "cafe" -> "Caffetteria"
        "bar" -> "Bar"
        "pub" -> "Pub"
        "hotel" -> "Hotel"
        "motel" -> "Motel"
        "guest_house" -> "Affittacamere"
        "hostel" -> "Ostello"
        "apartment" -> "Appartamento"
        "chalet" -> "Chalet"
        else -> MotoAiRouteParser.poiCategoryDisplayLabel(category)
    }

    /**
     * Computes real Haversine distance from [centerLat]/[centerLon], filters strictly within
     * [maxRadiusKm], sorts closest-first, deduplicates overlapping OSM nodes/ways for the same POI,
     * and returns up to [limit] candidates.
     */
    internal fun dedupeAndSelectExactPois(
        rawCandidates: List<PlaceSearchResult>,
        centerLat: Double,
        centerLon: Double,
        maxRadiusKm: Double,
        limit: Int = 4
    ): List<PlaceSearchResult> {
        if (!centerLat.isFinite() || !centerLon.isFinite() || maxRadiusKm <= 0.0 || limit <= 0) {
            return emptyList()
        }
        val maxDistanceMeters = maxRadiusKm * 1000.0
        val sortedByDistance = rawCandidates
            .asSequence()
            .filter {
                it.latitude.isFinite() && it.longitude.isFinite() &&
                    it.latitude in -85.0..85.0 && it.longitude in -180.0..180.0
            }
            .map { candidate ->
                candidate.copy(
                    distanceMeters = haversineMeters(
                        centerLat,
                        centerLon,
                        candidate.latitude,
                        candidate.longitude
                    )
                )
            }
            .filter { (it.distanceMeters ?: Double.POSITIVE_INFINITY) <= maxDistanceMeters }
            .sortedWith(compareBy<PlaceSearchResult> { it.distanceMeters ?: Double.POSITIVE_INFINITY }.thenBy { it.name })
            .toList()

        val selected = ArrayList<PlaceSearchResult>(limit)
        for (candidate in sortedByDistance) {
            val normalizedName = PhotonOfflineRanking.normalize(candidate.name)
            val isDuplicate = selected.any { existing ->
                val separationMeters = haversineMeters(
                    existing.latitude,
                    existing.longitude,
                    candidate.latitude,
                    candidate.longitude
                )
                separationMeters < DUPLICATE_SAME_SPOT_DISTANCE_METERS ||
                    (normalizedName.isNotEmpty() &&
                        normalizedName == PhotonOfflineRanking.normalize(existing.name) &&
                        separationMeters < DUPLICATE_SAME_NAME_DISTANCE_METERS)
            }
            if (!isDuplicate) {
                selected.add(candidate)
                if (selected.size >= limit) break
            }
        }
        return selected
    }

    /**
     * Queries `poi_places` directly inside `photon-italy.sqlite` using the composite index
     * `poi_category_lat_lon(category, lat, lon)` across expanding bounding boxes (default 15 km,
     * falling back to 30 km if empty), ranking by real Haversine distance and returning top 4.
     */
    fun searchExactCategory(
        context: Context,
        category: String,
        centerLat: Double,
        centerLon: Double,
        radiiKm: List<Double> = listOf(15.0, 30.0),
        limit: Int = 4,
        centerLabel: String? = null,
        allowedSubtypes: Set<String> = emptySet()
    ): ExactCategoryQueryResult {
        val canonicalCategory = MotoAiRouteParser.normalizePoiCategory(category)
            ?: return ExactCategoryQueryResult(indexAvailable = false, radiusKmUsed = 0.0, candidates = emptyList())
        if (!centerLat.isFinite() || !centerLon.isFinite() ||
            centerLat !in -85.0..85.0 || centerLon !in -180.0..180.0 ||
            limit <= 0
        ) {
            return ExactCategoryQueryResult(indexAvailable = available(context), radiusKmUsed = 0.0, candidates = emptyList())
        }
        if (!available(context)) {
            return ExactCategoryQueryResult(indexAvailable = false, radiusKmUsed = 0.0, candidates = emptyList())
        }

        // Uses poi_places schema: (osm_type, osm_id, category, subtype, name, brand, lat, lon)
        // indexed by poi_category_lat_lon(category, lat, lon).
        // Filter before LIMIT and deduplication: unwanted subtypes must not
        // exhaust the shortlist. Empty allowlist preserves all existing callers.
        val subtypeArgs = allowedSubtypes.sorted()
        val subtypeClause = if (subtypeArgs.isEmpty()) "" else
            "AND subtype IN (" + subtypeArgs.joinToString(",") { "?" } + ")"
        val sql = """
            SELECT osm_type, osm_id, category, subtype, name, brand, lat, lon
              FROM poi_places
             WHERE category = ?
               $subtypeClause
               AND lat BETWEEN ? AND ?
               AND lon BETWEEN ? AND ?
             ORDER BY (lat - ?) * (lat - ?) +
                      (lon - ?) * (lon - ?) * ? * ?
             LIMIT ?
        """.trimIndent()

        val areaLabel = centerLabel?.trim()?.takeIf { it.isNotEmpty() }?.let { "Vicino a $it" }

        return try {
            OfflinePhotonPlaceSearch.withReadOnlyDb(context) { db ->
                var lastRadiusUsed = radiiKm.firstOrNull() ?: 15.0
                for (radiusKm in radiiKm) {
                    lastRadiusUsed = radiusKm
                    val deltaLat = radiusKm / 111.2
                    val lonScale = cos(Math.toRadians(centerLat)).coerceAtLeast(0.05)
                    val deltaLon = radiusKm / (111.2 * lonScale)
                    val args = arrayOf(canonicalCategory, *subtypeArgs.toTypedArray(),
                        (centerLat - deltaLat).toString(),
                        (centerLat + deltaLat).toString(),
                        (centerLon - deltaLon).toString(),
                        (centerLon + deltaLon).toString(),
                        centerLat.toString(),
                        centerLat.toString(),
                        centerLon.toString(),
                        centerLon.toString(),
                        lonScale.toString(),
                        lonScale.toString(),
                        // Retain the old 64-row shortlist for BERTino (4/8 results).
                        // Geographic map search can request up to 60 unique pins.
                        (limit.toLong() * 4).coerceIn(64L, 1024L).toString()
                    )
                    val raw = ArrayList<PlaceSearchResult>(16)
                    db.rawQuery(sql, args).use { cursor ->
                        while (cursor.moveToNext()) {
                            val rowCategory = cursor.getString(2).orEmpty().ifBlank { canonicalCategory }
                            val subtype = cursor.getString(3).orEmpty()
                            val subtypeLabel = italianSubtypeLabel(subtype, rowCategory)
                            val name = cursor.getString(4).orEmpty().trim().ifBlank { subtypeLabel }
                            val brand = cursor.getString(5).orEmpty().trim()
                            val poiLat = cursor.getDouble(6)
                            val poiLon = cursor.getDouble(7)
                            if (!poiLat.isFinite() || !poiLon.isFinite()) continue
                            val detailParts = listOfNotNull(
                                brand.takeIf { it.isNotBlank() && !it.equals(name, ignoreCase = true) },
                                subtypeLabel.takeIf { !it.equals(name, ignoreCase = true) }
                            )
                            raw.add(
                                PlaceSearchResult(
                                    name = name,
                                    address = detailParts.joinToString(" · "),
                                    displayArea = areaLabel ?: subtypeLabel,
                                    latitude = poiLat,
                                    longitude = poiLon,
                                    requiresRoadAccess = false,
                                    searchSource = "Photon POI",
                                    photonKind = subtype
                                )
                            )
                        }
                    }
                    val selected = dedupeAndSelectExactPois(
                        rawCandidates = raw,
                        centerLat = centerLat,
                        centerLon = centerLon,
                        maxRadiusKm = radiusKm,
                        limit = limit
                    )
                    if (selected.isNotEmpty()) {
                        return@withReadOnlyDb ExactCategoryQueryResult(
                            indexAvailable = true,
                            radiusKmUsed = radiusKm,
                            candidates = selected
                        )
                    }
                }
                ExactCategoryQueryResult(
                    indexAvailable = true,
                    radiusKmUsed = lastRadiusUsed,
                    candidates = emptyList()
                )
            }
        } catch (_: Exception) {
            ExactCategoryQueryResult(indexAvailable = false, radiusKmUsed = 0.0, candidates = emptyList())
        }
    }

    fun search(context: Context, query: String,
               gps: Pair<Double, Double>?): List<PlaceSearchResult> {
        val kinds = categories(query)
        if (kinds.isEmpty()) return emptyList()
        val (lat, lon) = gps?.takeIf {
            it.first.isFinite() && it.second.isFinite() &&
                it.first in -85.0..85.0 && it.second in -180.0..180.0
        } ?: return emptyList() // A nearby search must have a valid position.
        val file = OfflinePhotonPlaceSearch.file(context)
        if (!file.isFile) return emptyList()
        val placeholders = kinds.joinToString(",") { "?" }
        // Bounding-box filter uses poi_category_lat_lon; never full-table scans.
        // Broaden only if the immediate area has fewer than eight results.
        val sql = """
            SELECT name,subtype,lat,lon
              FROM poi_places
             WHERE category IN ($placeholders)
               AND lat BETWEEN ? AND ?
               AND lon BETWEEN ? AND ?
             ORDER BY (lat-?)*(lat-?) +
                      (lon-?)*(lon-?)*?*?
             LIMIT 32
        """.trimIndent()
        val result = ArrayList<PlaceSearchResult>(8)
        OfflinePhotonPlaceSearch.withReadOnlyDb(context) { db ->
            for (radiusKm in listOf(15.0, 50.0, 150.0)) {
                val deltaLat = radiusKm / 111.2
                val lonScale = cos(Math.toRadians(lat)).coerceAtLeast(0.05)
                val deltaLon = radiusKm / (111.2 * lonScale)
                val values = kinds + listOf(
                    (lat - deltaLat).toString(), (lat + deltaLat).toString(),
                    (lon - deltaLon).toString(), (lon + deltaLon).toString(),
                    lat.toString(), lat.toString(), lon.toString(), lon.toString(),
                    lonScale.toString(), lonScale.toString()
                )
                result.clear()
                db.rawQuery(sql, values.toTypedArray()).use { cursor ->
                    while (cursor.moveToNext()) {
                        val subtype = cursor.getString(1).orEmpty()
                        val name = cursor.getString(0).orEmpty().trim()
                            .ifBlank { subtype.replace('_', ' ').ifBlank { "POI" } }
                        val poiLat = cursor.getDouble(2)
                        val poiLon = cursor.getDouble(3)
                        if (poiLat.isFinite() && poiLon.isFinite()) {
                            result.add(PlaceSearchResult(
                                name, "", subtype, poiLat, poiLon))
                        }
                    }
                }
                if (result.size >= 8) break
            }
        }
        return result.take(8)
    }
}
