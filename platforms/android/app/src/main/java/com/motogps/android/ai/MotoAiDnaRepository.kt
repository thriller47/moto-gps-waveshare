package com.motogps.android.ai

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.motogps.android.viewmodel.OfflineTouristPlaceSearch
import com.motogps.android.viewmodel.PlaceSearchResult
import com.motogps.android.viewmodel.RoadDnaRoadIndex
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

data class DnaCurvySegment(
    val id: Long,
    val name: String,
    val centerLat: Double,
    val centerLon: Double,
    val startLat: Double,
    val startLon: Double,
    val endLat: Double,
    val endLon: Double,
    val lengthMeters: Double,
    val bends: Int,
    val hairpins: Int,
    val reliefMeters: Double?,
    val curveScore: Double
) {
    fun toPlaceSearchResult(): PlaceSearchResult = PlaceSearchResult(
        name = name,
        address = if (hairpins > 0) "$hairpins tornanti · $bends curve" else "$bends curve",
        displayArea = "DNA stradale",
        latitude = centerLat,
        longitude = centerLon,
        requiresRoadAccess = false,
        searchSource = "Road DNA"
    )
}

data class DnaTouristPoi(
    val osmType: String,
    val osmId: Long,
    val category: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val locationQuality: String,
    val distanceMeters: Double
) {
    fun toPlaceSearchResult(): PlaceSearchResult = PlaceSearchResult(
        name = name,
        address = category,
        displayArea = "DNA turistico",
        latitude = latitude,
        longitude = longitude,
        distanceMeters = distanceMeters,
        requiresRoadAccess = false,
        searchSource = "Tourist DNA"
    )
}

sealed interface DnaCandidate {
    val id: String
    val name: String
    val latitude: Double
    val longitude: Double
    val distanceKmFromOrigin: Double
    val compassDirection: String

    fun toPlaceSearchResult(): PlaceSearchResult
    fun toCompactLine(): String

    data class Road(
        override val id: String,
        val segment: DnaCurvySegment,
        override val distanceKmFromOrigin: Double,
        override val compassDirection: String
    ) : DnaCandidate {
        override val name: String get() = segment.name
        override val latitude: Double get() = segment.centerLat
        override val longitude: Double get() = segment.centerLon

        override fun toPlaceSearchResult(): PlaceSearchResult = segment.toPlaceSearchResult()

        override fun toCompactLine(): String {
            val km = String.format(Locale.US, "%.1f", segment.lengthMeters / 1000.0)
            val hairpinPart = if (segment.hairpins > 0) ", ${segment.hairpins}torn" else ""
            val reliefPart = segment.reliefMeters?.takeIf { it > 0.0 }
                ?.let { ", +${it.roundToInt()}m" }.orEmpty()
            return "$id: ${segment.name} | ${km}km, ${segment.bends}curve$hairpinPart$reliefPart | " +
                "${distanceKmFromOrigin.roundToInt()}km $compassDirection"
        }
    }

    data class Tourist(
        override val id: String,
        val poi: DnaTouristPoi,
        override val distanceKmFromOrigin: Double,
        override val compassDirection: String
    ) : DnaCandidate {
        override val name: String get() = poi.name
        override val latitude: Double get() = poi.latitude
        override val longitude: Double get() = poi.longitude

        override fun toPlaceSearchResult(): PlaceSearchResult = poi.toPlaceSearchResult()

        override fun toCompactLine(): String =
            "$id: ${poi.name} | ${poi.category} | ${distanceKmFromOrigin.roundToInt()}km $compassDirection"
    }
}

/**
 * Read-only SQLite repository querying the installed MotoPack v4 Road DNA (`road-dna-italy.sqlite`)
 * and Tourist DNA (`tourist-italy-v1.sqlite`) databases directly without network or Photon calls.
 */
object MotoAiDnaRepository {
    private const val TAG = "MotoAiDnaRepo"
    private val COMPASS_LABELS = arrayOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
    val DEFAULT_EXPLORER_CATEGORIES: List<String> = listOf(
        "belvedere", "vetta", "cascata", "lago", "castello", "riserva"
    )

    fun findBestCurvySegments(
        context: Context,
        centerLat: Double,
        centerLon: Double,
        radiusKm: Int,
        preferHairpins: Boolean,
        asphaltOnly: Boolean,
        limit: Int = 5
    ): List<DnaCurvySegment> {
        if (!centerLat.isFinite() || !centerLon.isFinite() ||
            centerLat !in -85.0..85.0 || centerLon !in -180.0..180.0 ||
            radiusKm <= 0 || limit <= 0
        ) {
            return emptyList()
        }
        val dbFile = RoadDnaRoadIndex.file(context.applicationContext)
        if (!dbFile.isFile) return emptyList()

        return try {
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                val hasSmoothness = hasColumn(db, "roads", "smoothness")
                val dLat = radiusKm / 111.195
                val cosLat = cos(Math.toRadians(centerLat)).coerceAtLeast(0.1)
                val dLon = dLat / cosLat
                val minCellLat = floor((centerLat - dLat) * 20.0).toInt()
                val maxCellLat = floor((centerLat + dLat) * 20.0).toInt()
                val minCellLon = floor((centerLon - dLon) * 20.0).toInt()
                val maxCellLon = floor((centerLon + dLon) * 20.0).toInt()

                val surfaceClause = if (asphaltOnly) {
                    val smoothnessFilter = if (hasSmoothness) {
                        " AND (smoothness IS NULL OR smoothness NOT IN ('bad','very_bad','horrible'))"
                    } else {
                        ""
                    }
                    " AND surface IN ('asphalt','paved','unknown')$smoothnessFilter"
                } else {
                    ""
                }

                val orderClause = if (preferHairpins) {
                    "hairpins DESC, COALESCE(relief_m, 0) DESC, curve_score DESC"
                } else {
                    "curve_score DESC, bends DESC"
                }

                val sqlLimit = (limit * 12).coerceIn(limit, 120)
                val sql = """
                    SELECT id, name, lat, lon, a_lat, a_lon, b_lat, b_lon,
                           length_m, bends, hairpins, relief_m, curve_score
                    FROM roads
                    WHERE cell_lat BETWEEN ? AND ?
                      AND cell_lon BETWEEN ? AND ?
                      AND name != ''
                      AND length_m >= 500$surfaceClause
                    ORDER BY $orderClause
                    LIMIT ?
                """.trimIndent()

                val args = arrayOf(
                    minCellLat.toString(),
                    maxCellLat.toString(),
                    minCellLon.toString(),
                    maxCellLon.toString(),
                    sqlLimit.toString()
                )

                val results = ArrayList<DnaCurvySegment>(limit)
                val seenNames = HashSet<String>()
                val maxDistanceMeters = radiusKm * 1000.0

                db.rawQuery(sql, args).use { cursor ->
                    while (cursor.moveToNext() && results.size < limit) {
                        val name = cursor.getString(1)?.trim().orEmpty()
                        if (name.isEmpty()) continue
                        val normalizedName = name.lowercase()
                        if (normalizedName in seenNames) continue

                        val lat = cursor.getDouble(2)
                        val lon = cursor.getDouble(3)
                        val aLat = cursor.getDouble(4)
                        val aLon = cursor.getDouble(5)
                        val bLat = cursor.getDouble(6)
                        val bLon = cursor.getDouble(7)
                        if (!lat.isFinite() || !lon.isFinite() ||
                            !aLat.isFinite() || !aLon.isFinite() ||
                            !bLat.isFinite() || !bLon.isFinite() ||
                            lat !in -85.0..85.0 || lon !in -180.0..180.0
                        ) {
                            continue
                        }
                        if (approxMeters(centerLat, centerLon, lat, lon) > maxDistanceMeters) {
                            continue
                        }

                        seenNames.add(normalizedName)
                        results.add(
                            DnaCurvySegment(
                                id = cursor.getLong(0),
                                name = name,
                                centerLat = lat,
                                centerLon = lon,
                                startLat = aLat,
                                startLon = aLon,
                                endLat = bLat,
                                endLon = bLon,
                                lengthMeters = cursor.getDouble(8),
                                bends = cursor.getInt(9),
                                hairpins = cursor.getInt(10),
                                reliefMeters = if (cursor.isNull(11)) null else cursor.getDouble(11),
                                curveScore = cursor.getDouble(12)
                            )
                        )
                    }
                }
                results
            }
        } catch (e: Exception) {
            Log.w(TAG, "Road DNA query unavailable", e)
            emptyList()
        }
    }

    /**
     * Selects up to [limit] top curvy road segments preferring spread across compass sectors
     * so weather checks (`avoidRain`) and Copilot L2 receive candidates in different directions.
     */
    fun findDirectionalRoadCandidates(
        context: Context,
        centerLat: Double,
        centerLon: Double,
        radiusKm: Int,
        preferHairpins: Boolean,
        asphaltOnly: Boolean,
        limit: Int = 4
    ): List<DnaCurvySegment> {
        val pool = findBestCurvySegments(
            context = context,
            centerLat = centerLat,
            centerLon = centerLon,
            radiusKm = radiusKm,
            preferHairpins = preferHairpins,
            asphaltOnly = asphaltOnly,
            limit = (limit * 4).coerceAtLeast(12)
        )
        if (pool.size <= limit) return pool

        val selected = ArrayList<DnaCurvySegment>(limit)
        val usedSectors = HashSet<Int>()
        for (segment in pool) {
            val sector = compassSector(centerLat, centerLon, segment.centerLat, segment.centerLon)
            if (usedSectors.add(sector)) {
                selected.add(segment)
                if (selected.size == limit) return selected
            }
        }
        for (segment in pool) {
            if (segment !in selected) {
                selected.add(segment)
                if (selected.size == limit) break
            }
        }
        return selected
    }

    fun findTouristPois(
        context: Context,
        centerLat: Double,
        centerLon: Double,
        radiusKm: Int,
        categories: List<String>,
        limit: Int = 5
    ): List<DnaTouristPoi> {
        val validCategories = MotoAiRouteParser.normalizeTouristCategories(categories)
        if (validCategories.isEmpty() || !centerLat.isFinite() || !centerLon.isFinite() ||
            centerLat !in -90.0..90.0 || centerLon !in -180.0..180.0 ||
            radiusKm <= 0 || limit <= 0
        ) {
            return emptyList()
        }

        val dbFile = OfflineTouristPlaceSearch.file(context.applicationContext)
        if (!dbFile.isFile) return emptyList()

        return try {
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                val dLat = radiusKm / 111.195
                val cosLat = cos(Math.toRadians(centerLat)).coerceAtLeast(0.1)
                val dLon = dLat / cosLat
                val cosSq = cosLat * cosLat
                val placeholders = validCategories.joinToString(",") { "?" }
                val sqlLimit = (limit * 10).coerceIn(limit, 80)

                val sql = """
                    SELECT osm_type, osm_id, category, name, lat, lon, location_quality
                    FROM tourist_poi
                    WHERE category IN ($placeholders)
                      AND lat BETWEEN ? AND ?
                      AND lon BETWEEN ? AND ?
                      AND name != ''
                    ORDER BY CASE WHEN location_quality = 'exact' THEN 0 ELSE 1 END ASC,
                             ((lat - ?) * (lat - ?) + (lon - ?) * (lon - ?) * ?) ASC
                    LIMIT ?
                """.trimIndent()

                val args = buildList {
                    addAll(validCategories)
                    add((centerLat - dLat).toString())
                    add((centerLat + dLat).toString())
                    add((centerLon - dLon).toString())
                    add((centerLon + dLon).toString())
                    add(centerLat.toString())
                    add(centerLat.toString())
                    add(centerLon.toString())
                    add(centerLon.toString())
                    add(cosSq.toString())
                    add(sqlLimit.toString())
                }.toTypedArray()

                val results = ArrayList<DnaTouristPoi>(limit)
                val seen = HashSet<String>()
                val maxDistanceMeters = radiusKm * 1000.0

                db.rawQuery(sql, args).use { cursor ->
                    while (cursor.moveToNext() && results.size < limit) {
                        val category = cursor.getString(2)?.trim().orEmpty()
                        val name = cursor.getString(3)?.trim().orEmpty()
                        if (name.isEmpty()) continue
                        val lat = cursor.getDouble(4)
                        val lon = cursor.getDouble(5)
                        if (!lat.isFinite() || !lon.isFinite() ||
                            lat !in -90.0..90.0 || lon !in -180.0..180.0
                        ) {
                            continue
                        }
                        val distance = approxMeters(centerLat, centerLon, lat, lon)
                        if (distance > maxDistanceMeters) continue

                        val key = "$category:${name.lowercase()}"
                        if (!seen.add(key)) continue

                        results.add(
                            DnaTouristPoi(
                                osmType = cursor.getString(0).orEmpty(),
                                osmId = cursor.getLong(1),
                                category = category,
                                name = name,
                                latitude = lat,
                                longitude = lon,
                                locationQuality = cursor.getString(6).orEmpty(),
                                distanceMeters = distance
                            )
                        )
                    }
                }
                results
            }
        } catch (e: Exception) {
            Log.w(TAG, "Tourist DNA query unavailable", e)
            emptyList()
        }
    }

    /**
     * Builds a compact list of 5–6 real Road DNA + Tourist DNA candidates with short IDs
     * (`R1..R3`, `T1..T3`) for Level 2 exploratory Copilot selection.
     */
    fun buildExploratoryCandidates(
        centerLat: Double,
        centerLon: Double,
        roadSegments: List<DnaCurvySegment>,
        touristPois: List<DnaTouristPoi>,
        maxTotal: Int = 6
    ): List<DnaCandidate> {
        val roadQuota = when {
            touristPois.isEmpty() -> maxTotal
            roadSegments.size >= 3 && touristPois.size >= 3 -> 3
            else -> minOf(roadSegments.size, (maxTotal - minOf(touristPois.size, 2)).coerceAtLeast(1))
        }
        val pickedRoads = roadSegments.take(roadQuota)
        val pickedTourists = touristPois.take((maxTotal - pickedRoads.size).coerceAtLeast(0))

        val candidates = ArrayList<DnaCandidate>(pickedRoads.size + pickedTourists.size)
        pickedRoads.forEachIndexed { idx, seg ->
            val distKm = approxMeters(centerLat, centerLon, seg.centerLat, seg.centerLon) / 1000.0
            val dir = compassLabel(centerLat, centerLon, seg.centerLat, seg.centerLon)
            candidates.add(DnaCandidate.Road("R${idx + 1}", seg, distKm, dir))
        }
        pickedTourists.forEachIndexed { idx, poi ->
            val distKm = poi.distanceMeters / 1000.0
            val dir = compassLabel(centerLat, centerLon, poi.latitude, poi.longitude)
            candidates.add(DnaCandidate.Tourist("T${idx + 1}", poi, distKm, dir))
        }
        return candidates
    }

    private fun compassSector(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
        val deg = ((Math.toDegrees(atan2(y, x)) % 360.0) + 360.0) % 360.0
        return (((deg + 22.5) % 360.0) / 45.0).toInt().coerceIn(0, 7)
    }

    private fun compassLabel(lat1: Double, lon1: Double, lat2: Double, lon2: Double): String =
        COMPASS_LABELS[compassSector(lat1, lon1, lat2, lon2)]

    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean {
        return try {
            db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIdx >= 0 && cursor.getString(nameIdx) == column) {
                        return true
                    }
                }
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun approxMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val midLatRad = Math.toRadians((lat1 + lat2) / 2.0)
        val dx = (lon2 - lon1) * 111_195.0 * cos(midLatRad)
        val dy = (lat2 - lat1) * 111_195.0
        return hypot(dx, dy)
    }
}
