package com.motogps.android.map

import com.motogps.android.jni.GeoPointE6
import java.io.File

/** The cache writer emits bounded integer-coordinate rows, and never saves
 * a zero-road OFM response. A malformed row invalidates the complete tile.
 * V4 polygon coverage of a geographically empty cell is independent. */
internal object OpenFreeMapCachedTile {
    private const val MAX_BYTES = 5L * 1024 * 1024
    private const val MAX_ROWS = 3000
    private const val MAX_POINTS = 36000

    fun read(file: File): List<MapRoadSegment>? {
        if (!file.isFile || file.length() !in 1..MAX_BYTES) return null
        return try {
            val roads = ArrayList<MapRoadSegment>()
            var total = 0
            file.bufferedReader().useLines { lines ->
                for (line in lines) {
                    val text = line.trim()
                    if (text.isEmpty() || text.startsWith("#")) continue
                    val road = parse(text) ?: return null
                    total += road.points.size
                    if (total > MAX_POINTS || roads.size >= MAX_ROWS) return null
                    roads.add(road)
                }
            }
            roads.takeIf { it.isNotEmpty() }
        } catch (_: Exception) { null }
    }

    private fun parse(row: String): MapRoadSegment? {
        val fields = row.split('|')
        if (fields.size != 3) return null
        val header = fields[0].split(',')
        val box = fields[1].split(',')
        if (header.size != 2 || box.size != 4) return null
        val roadClass = header[0].toIntOrNull()?.takeIf { it in 0..3 } ?: return null
        val speed = header[1].toIntOrNull()?.takeIf { it in 5..140 } ?: return null
        val bounds = box.map { it.toIntOrNull() ?: return null }
        val points = ArrayList<GeoPointE6>()
        val coordinates = fields[2].split(';')
        if (coordinates.size !in 2..512) return null
        for (coordinate in coordinates) {
            val pair = coordinate.split(',')
            if (pair.size != 2) return null
            val lat = pair[0].toIntOrNull()?.takeIf { it in -90_000_000..90_000_000 } ?: return null
            val lon = pair[1].toIntOrNull()?.takeIf { it in -180_000_000..180_000_000 } ?: return null
            points.add(GeoPointE6(lat, lon))
        }
        if (points.distinct().size < 2 || bounds != listOf(points.minOf { it.latitudeE6 },
                points.minOf { it.longitudeE6 }, points.maxOf { it.latitudeE6 },
                points.maxOf { it.longitudeE6 })) return null
        return MapRoadSegment(roadClass, speed, bounds[0], bounds[1], bounds[2], bounds[3], points)
    }
}
