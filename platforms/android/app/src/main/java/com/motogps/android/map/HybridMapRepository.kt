package com.motogps.android.map

import android.content.Context
import android.util.Log
import com.motogps.android.map.next.Mn08Shadow
import com.motogps.android.jni.GeoPointE6
import java.io.File
import java.util.zip.ZipFile
import java.util.Locale
import kotlin.math.roundToInt

data class SavedMapInfo(
    val fileName: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    /** true for a compressed, imported .motomap.zip (not an individual tile). */
    val isPackage: Boolean = false
) {
    val isOpenFreeMapCache: Boolean get() = !isPackage && OpenFreeMapCache.isTileName(fileName)
}

data class MapRoadSegment(
    val roadClass: Int,
    val maxSpeedKph: Int,
    val minLatE6: Int,
    val minLonE6: Int,
    val maxLatE6: Int,
    val maxLonE6: Int,
    val points: List<GeoPointE6>,
    /** Original OSM identity, required by MotoMap v4. */
    val osmWayId: Long? = null,
    val layer: Int? = null,
    /** Aligned with points: IDs shared by OSM ways denote actual junctions. */
    val nodeIds: List<Long> = emptyList(),
    /** MotoMap v4: 0=ordinary, 1=OSM roundabout, 2=OSM circular. */
    val junctionKind: Int = 0
)

data class BoundingBox(
    val minLat: Double,
    val minLon: Double,
    val maxLat: Double,
    val maxLon: Double
)

/** Local MotoMap v4 road cache plus explicitly downloaded OpenFreeMap context. */
class HybridMapRepository(
    private val context: Context
) {
    companion object {
        private const val MAX_TILE_BYTES = 5 * 1024 * 1024
        private val speedNumberRegex = Regex("(\\d+)")

        fun getSharedMapsDir(context: Context): File {
            val dir = File(context.filesDir, "maps")
            if (!dir.exists()) dir.mkdirs()
            return dir
        }

        private fun v4DedupKey(seg: MapRoadSegment): String =
            "v4:${seg.osmWayId}:${seg.points.firstOrNull()}:${seg.points.lastOrNull()}:${seg.points.size}"

        private fun validLatE6(latE6: Int): Boolean = latE6 in -90_000_000..90_000_000
        private fun validLonE6(lonE6: Int): Boolean = lonE6 in -180_000_000..180_000_000
    }

    private val mapsDir: File by lazy { getSharedMapsDir(context) }

    private val tileCacheLock = Any()
    private val tileCache = object : LinkedHashMap<String, List<MapRoadSegment>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MapRoadSegment>>?): Boolean =
            size > 48
    }

    fun clearTileCache() {
        synchronized(tileCacheLock) { tileCache.clear() }
    }

    fun listSavedMaps(): List<SavedMapInfo> {
        // Legacy individual tiles/cache are stored directly under maps/.
        val individual = mapsDir.listFiles { file ->
            file.isFile && (file.name.endsWith(".motomap", ignoreCase = true) ||
                file.name.endsWith(".json", ignoreCase = true))
        }?.map { file ->
            SavedMapInfo(file.name, file.length(), file.lastModified())
        }.orEmpty()

        // Imported regional/national ZIPs are *not* extracted: see the
        // compressed tile reader in loadFromRegionalFiles(). They live in a
        // hidden subfolder and were previously omitted from this list.
        val packages = MotomapPackImporter.packagesDir(context)
            .listFiles { file ->
                file.isFile && file.name.endsWith(".motomap.zip", ignoreCase = true)
            }?.map { file ->
                SavedMapInfo(file.name, file.length(), file.lastModified(),
                    isPackage = true)
            }.orEmpty()
        return (packages + individual).sortedByDescending { it.lastModifiedMs }
    }

    internal fun deleteOpenFreeMapCache(name:String?): OpenFreeMapCache.Removal =
        OpenFreeMapCache.remove(mapsDir,name).also { if(it.removed>0) clearTileCache() }

    fun deleteSavedMap(fileName: String): Boolean {
        if (OpenFreeMapCache.isTileName(fileName))
            return deleteOpenFreeMapCache(fileName).removed == 1
        // Only accept a displayed basename; never allow a path supplied by a
        // caller to traverse maps/ or .osm_packages/.
        if (fileName.isBlank() || fileName != File(fileName).name ||
            fileName.contains('\\') || fileName == "." || fileName == "..") return false

        val isPackage = fileName.endsWith(".motomap.zip", ignoreCase = true)
        val dir = if (isPackage) MotomapPackImporter.packagesDir(context) else mapsDir
        val file = File(dir, fileName)
        if (!file.isFile || file.canonicalFile.parentFile != dir.canonicalFile) return false
        if (!isPackage && !(fileName.endsWith(".motomap", ignoreCase = true) ||
                fileName.endsWith(".json", ignoreCase = true))) return false

        val deleted = file.delete()
        if (deleted) {
            clearTileCache()
            if (fileName.endsWith(".motomap", ignoreCase = true)) {
                val base = fileName.removeSuffix("_parziale.motomap").removeSuffix(".motomap")
                File(mapsDir, ".${base}_parts").deleteRecursively()
            }
        }
        return deleted
    }

    fun loadFromRegionalFiles(
        queryMinLatE6: Int,
        queryMinLonE6: Int,
        queryMaxLatE6: Int,
        queryMaxLonE6: Int,
        shadowSource: String? = null
    ): List<MapRoadSegment> {
        // A live MN10 request must not read V4, even while the preflight is running.
        if (shadowSource != null && Mn08Shadow.autonomous) {
            return Mn08Shadow.select(shadowSource, queryMinLonE6, queryMinLatE6,
                queryMaxLonE6, queryMaxLatE6)
        }
        return loadV4(queryMinLatE6,queryMinLonE6,queryMaxLatE6,queryMaxLonE6)
    }

    private fun loadV4(queryMinLatE6:Int,queryMinLonE6:Int,queryMaxLatE6:Int,
                       queryMaxLonE6:Int):List<MapRoadSegment> {
        val results = mutableListOf<MapRoadSegment>()
        val mapFiles = mapsDir.listFiles { _, name ->
            name.endsWith(".motomap") && !name.startsWith("ofm_trial_")
        }?.toList().orEmpty()
        // Route-corridor downloads checkpoint each tile immediately but only
        // assemble the final .motomap when the entire download finishes.
        // Read already-completed nearby tiles as well: otherwise the rider can
        // leave the 8 km offline area while the next corridor is still downloading.
        val midLat = (queryMinLatE6.toLong() + queryMaxLatE6.toLong()) / 2_000_000.0
        val midLon = (queryMinLonE6.toLong() + queryMaxLonE6.toLong()) / 2_000_000.0
        val nearTiles = GatewayRoadTiles.around(midLat, midLon, 2)
        // OpenFreeMap is a separate z14 vector source without OSM node IDs.
        // Limit disk I/O to a 3x3 local window, never the entire corridor.
        val nearZ15 = GatewayRoadTiles.tileFor(midLat, midLon)
        val z14X = nearZ15.x / 2
        val z14Y = nearZ15.y / 2
        val openFreeMapFiles = (-1..1).flatMap { dy ->
            (-1..1).mapNotNull { dx ->
                val x = z14X + dx
                val y = z14Y + dy
                if (x !in 0 until (1 shl 14) || y !in 0 until (1 shl 14)) null
                else File(mapsDir, "ofm_trial_14_${x}_${y}.motomap")
                    .takeIf { it.isFile && it.length() > 0L }
            }
        }
        val checkpointFiles = mapsDir.listFiles { file ->
            file.isDirectory && file.name.endsWith("_parts")
        }?.flatMap { folder ->
            nearTiles.map { tile -> File(folder, "tile_${tile.key}.motomap") }
                .filter { it.isFile && it.length() > 0L }
        }.orEmpty()
        val seenRoads = HashSet<String>()
        // ZipFile resolves individual tile names using the ZIP central directory:
        // no extraction and no scan of every Italian road on each GPS update.
        val packageDir = MotomapPackImporter.packagesDir(context)
        val packFiles = packageDir.listFiles { file ->
            file.isFile && file.name.endsWith(".motomap.zip", ignoreCase = true)
        }?.toList().orEmpty()
        val wantedNames = nearTiles.map { "tile_${it.key}.motomap" }
        for (archive in packFiles) {
            val archiveSig = "${archive.name}:${archive.length()}:${archive.lastModified()}"
            val missingEntries = ArrayList<String>()
            for (name in wantedNames) {
                val cacheKey = "zip|$archiveSig|$name"
                val cached = synchronized(tileCacheLock) { tileCache[cacheKey] }
                if (cached != null) {
                    for (seg in cached) {
                        if (seg.maxLatE6 >= queryMinLatE6 && seg.minLatE6 <= queryMaxLatE6 &&
                            seg.maxLonE6 >= queryMinLonE6 && seg.minLonE6 <= queryMaxLonE6) {
                            if (seenRoads.add(v4DedupKey(seg))) results.add(seg)
                        }
                    }
                } else {
                    missingEntries.add(name)
                }
            }
            if (missingEntries.isEmpty()) continue
            try {
                ZipFile(archive).use { zip ->
                    if (MotomapPackImporter.isV4Pack(zip)) {
                        for (name in missingEntries) {
                            val cacheKey = "zip|$archiveSig|$name"
                            val entry = zip.getEntry(name)
                            if (entry == null || entry.size <= 0L || entry.size > MAX_TILE_BYTES.toLong()) {
                                synchronized(tileCacheLock) { tileCache[cacheKey] = emptyList() }
                                continue
                            }
                            val tileText = readBoundedUtf8(zip, entry, MAX_TILE_BYTES)
                            if (tileText == null) {
                                Log.w("HybridMapRepository", "Skipping oversized ZIP entry $name in ${archive.name}")
                                synchronized(tileCacheLock) { tileCache[cacheKey] = emptyList() }
                                continue
                            }
                            val tileRoads = ArrayList<MapRoadSegment>()
                            val tileSeen = HashSet<String>()
                            tileText.lineSequence().forEach { line ->
                                parseRoadLine(line, Int.MIN_VALUE, Int.MIN_VALUE,
                                    Int.MAX_VALUE, Int.MAX_VALUE, tileSeen, tileRoads)
                            }
                            synchronized(tileCacheLock) { tileCache[cacheKey] = tileRoads }
                            for (seg in tileRoads) {
                                if (seg.maxLatE6 >= queryMinLatE6 && seg.minLatE6 <= queryMaxLatE6 &&
                                    seg.maxLonE6 >= queryMinLonE6 && seg.minLonE6 <= queryMaxLonE6) {
                                    if (seenRoads.add(v4DedupKey(seg))) results.add(seg)
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("HybridMapRepository", "Error reading pack ${archive.name}: ${e.message}")
            }
        }
        val ofmFileSet = openFreeMapFiles.toHashSet()
        for (file in mapFiles + checkpointFiles + openFreeMapFiles) {
            try {
                val fromOpenFreeMap = file in ofmFileSet
                file.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (fromOpenFreeMap) {
                            parseOpenFreeMapLine(line, queryMinLatE6, queryMinLonE6,
                                queryMaxLatE6, queryMaxLonE6, seenRoads, results)
                        } else {
                            parseRoadLine(line, queryMinLatE6, queryMinLonE6,
                                queryMaxLatE6, queryMaxLonE6, seenRoads, results)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("HybridMapRepository", "Error reading file ${file.name}: ${e.message}")
            }
        }
        return results
    }

    private fun readBoundedUtf8(zip: ZipFile, entry: java.util.zip.ZipEntry, maxBytes: Int): String? {
        zip.getInputStream(entry).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) return null
                out.write(buf, 0, n)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }

    /**
     * OpenFreeMap MVT geometry is genuine but does not contain original OSM
     * way/node IDs. It may draw grey roads but must not invent topology.
     * This parser is called only for ofm_trial_14_x_y.motomap cache files;
     * the MotoMap v4 ZIP parser remains strict and does NOT accept v3 rows.
     */
    private fun parseOpenFreeMapLine(
        line: String, queryMinLatE6: Int, queryMinLonE6: Int,
        queryMaxLatE6: Int, queryMaxLonE6: Int,
        seenRoads: MutableSet<String>, results: MutableList<MapRoadSegment>
    ) {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) return
        val parts = trimmed.split("|", limit = 3)
        if (parts.size != 3) return
        val header = parts[0].split(",")
        if (header.size != 2) return
        val roadClass = header[0].toIntOrNull()?.takeIf { it in 0..3 } ?: return
        val speed = header[1].toIntOrNull()?.takeIf { it in 5..140 } ?: return
        val bbox = parts[1].split(",")
        if (bbox.size != 4) return
        val minLatE6 = bbox[0].toIntOrNull() ?: return
        val minLonE6 = bbox[1].toIntOrNull() ?: return
        val maxLatE6 = bbox[2].toIntOrNull() ?: return
        val maxLonE6 = bbox[3].toIntOrNull() ?: return
        if (minLatE6 > maxLatE6 || minLonE6 > maxLonE6 ||
            !validLatE6(minLatE6) || !validLatE6(maxLatE6) ||
            !validLonE6(minLonE6) || !validLonE6(maxLonE6)) return
        if (maxLatE6 < queryMinLatE6 || minLatE6 > queryMaxLatE6 ||
            maxLonE6 < queryMinLonE6 || minLonE6 > queryMaxLonE6) return
        val points = parseCoordinates(parts[2])
        if (points.size < 2 || !seenRoads.add("ofm:$trimmed")) return
        results.add(MapRoadSegment(
            roadClass = roadClass, maxSpeedKph = speed,
            minLatE6 = minLatE6, minLonE6 = minLonE6,
            maxLatE6 = maxLatE6, maxLonE6 = maxLonE6,
            points = points
            // osmWayId=null, nodeIds empty, junctionKind=0 (no false exits).
        ))
    }

    private fun parseRoadLine(
        line: String, queryMinLatE6: Int, queryMinLonE6: Int,
        queryMaxLatE6: Int, queryMaxLonE6: Int,
        seenRoads: MutableSet<String>, results: MutableList<MapRoadSegment>
    ) {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) return

        val parts = trimmed.split("|", limit = 3)
        if (parts.size < 3) return

        val headerParts = parts[0].split(",")
        // MotoMap v4 has a mandatory fifth header field: OSM junction kind.
        // Deliberately reject v3 and legacy 2/4-field rows.
        if (headerParts.size != 5) return
        val roadClass = headerParts[0].toIntOrNull() ?: return
        val maxSpeedKph = headerParts[1].toIntOrNull() ?: return
        val layer = headerParts[2].toIntOrNull() ?: return
        val osmWayId = headerParts[3].toLongOrNull() ?: return
        val junctionKind = headerParts[4].toIntOrNull()?.takeIf { it in 0..2 } ?: return

        val bboxParts = parts[1].split(",")
        if (bboxParts.size < 4) return
        val minLatE6 = bboxParts[0].toIntOrNull() ?: return
        val minLonE6 = bboxParts[1].toIntOrNull() ?: return
        val maxLatE6 = bboxParts[2].toIntOrNull() ?: return
        val maxLonE6 = bboxParts[3].toIntOrNull() ?: return
        if (minLatE6 > maxLatE6 || minLonE6 > maxLonE6 ||
            !validLatE6(minLatE6) || !validLatE6(maxLatE6) ||
            !validLonE6(minLonE6) || !validLonE6(maxLonE6)) return

        // Spatial BBox filter check before allocating/tracking deduplication keys
        if (maxLatE6 < queryMinLatE6 || minLatE6 > queryMaxLatE6 ||
            maxLonE6 < queryMinLonE6 || minLonE6 > queryMaxLonE6
        ) {
            return
        }

        // Single-pass parse requiring explicit (lat, lon, base36NodeId) triples.
        // Never fall back to parsing longitude as a fake OSM node ID.
        val rawPairs = parts[2].split(";")
        val points = ArrayList<GeoPointE6>(rawPairs.size)
        val nodeIds = ArrayList<Long>(rawPairs.size)
        for (pair in rawPairs) {
            val coords = pair.split(",")
            if (coords.size != 3) return
            val lat = parseCoordComponent(coords[0]) ?: return
            val lon = parseCoordComponent(coords[1]) ?: return
            if (!validLatE6(lat) || !validLonE6(lon)) return
            val nodeId = coords[2].trim().toLongOrNull(36)?.takeIf { it > 0L } ?: return
            points.add(GeoPointE6(lat, lon))
            nodeIds.add(nodeId)
        }
        if (points.isEmpty()) return

        val segment = MapRoadSegment(
            roadClass = roadClass,
            maxSpeedKph = maxSpeedKph,
            minLatE6 = minLatE6,
            minLonE6 = minLonE6,
            maxLatE6 = maxLatE6,
            maxLonE6 = maxLonE6,
            points = points,
            osmWayId = osmWayId,
            layer = layer,
            nodeIds = nodeIds,
            junctionKind = junctionKind
        )
        if (!seenRoads.add(v4DedupKey(segment))) return
        results.add(segment)
    }

    private fun parseCoordinates(coordStr: String): List<GeoPointE6> {
        val points = mutableListOf<GeoPointE6>()
        val pairs = coordStr.split(";")
        for (pair in pairs) {
            val coords = pair.split(",")
            if (coords.size < 2) continue
            val lat = parseCoordComponent(coords[0])
            val lon = parseCoordComponent(coords[1])
            if (lat != null && lon != null && validLatE6(lat) && validLonE6(lon)) {
                points.add(GeoPointE6(lat, lon))
            }
        }
        return points
    }

    private fun parseCoordComponent(str: String): Int? {
        val trimmed = str.trim()
        if (trimmed.contains(".")) {
            val d = trimmed.toDoubleOrNull() ?: return null
            if (!d.isFinite()) return null
            val scaled = d * 1e6
            if (scaled < Int.MIN_VALUE || scaled > Int.MAX_VALUE) return null
            return scaled.roundToInt()
        }
        return trimmed.toIntOrNull()
    }

    fun parseHighwayClass(highway: String?): Int {
        return when (highway?.lowercase(Locale.ROOT)) {
            "motorway", "motorway_link", "trunk", "trunk_link" -> 0
            "primary", "primary_link" -> 1
            "secondary", "secondary_link", "tertiary", "tertiary_link" -> 2
            "residential", "unclassified" -> 3
            "service", "living_street", "pedestrian", "track", "path", "footway", "cycleway" -> 4
            else -> 5
        }
    }

    fun parseMaxSpeedTag(maxspeed: String?, roadClass: Int): Int {
        if (maxspeed.isNullOrBlank()) return getDefaultSpeedLimitForClass(roadClass)
        val clean = maxspeed.trim().lowercase(Locale.ROOT)
        if (clean == "none" || clean == "signals") return 130
        if (clean == "walk" || clean == "living_street") return 20
        if (clean.endsWith("mph")) {
            val valStr = clean.replace("mph", "").trim()
            val mph = valStr.toIntOrNull()
            if (mph != null) return (mph * 1.60934).toInt()
        }
        val numberMatch = speedNumberRegex.find(clean)
        if (numberMatch != null) {
            val num = numberMatch.groupValues[1].toIntOrNull()
            if (num != null && num > 0) return num
        }
        if (clean.contains("urban")) return 50
        if (clean.contains("rural")) return 90
        if (clean.contains("motorway")) return 130
        return getDefaultSpeedLimitForClass(roadClass)
    }

    fun getDefaultSpeedLimitForClass(roadClass: Int): Int {
        return when (roadClass) {
            0 -> 130
            1 -> 90
            2 -> 70
            3 -> 50
            4 -> 30
            else -> 50
        }
    }
}
