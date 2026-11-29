package com.motogps.android.viewmodel

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.IOException
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** SQLite FTS4 index generated from the Photon/Nominatim Italian JSONL dump. */
internal object OfflinePhotonPlaceSearch {
    private const val DATABASE = "photon-italy.sqlite"
    private const val MAX_BYTES = 6L * 1024L * 1024L * 1024L
    private const val VERSION = 2
    // Reuse the mmap-backed database for searches, but never replace or delete
    // it while a query holds the read lock.
    private val dbLock = ReentrantReadWriteLock()
    private var cachedDb: SQLiteDatabase? = null
    private var cachedPath: String? = null
    private var cachedMtime = -1L

    private fun closeCacheLocked() {
        runCatching { cachedDb?.close() }
        cachedDb = null
        cachedPath = null
        cachedMtime = -1L
    }

    internal fun <T> withReadOnlyDb(context: Context, query: (SQLiteDatabase) -> T): T {
        val target = file(context)
        if (!target.isFile || target.length() == 0L) throw IOException("Indice Photon non installato")
        val path = target.absolutePath
        val mtime = target.lastModified()
        val read = dbLock.readLock()
        read.lock()
        try {
            val db = cachedDb
            if (db != null && db.isOpen && cachedPath == path && cachedMtime == mtime) {
                return query(db)
            }
        } finally {
            read.unlock()
        }
        // Cache miss: open once under write lock, then downgrade to read lock before running query.
        val write = dbLock.writeLock()
        write.lock()
        val openedDb: SQLiteDatabase
        try {
            var db = cachedDb
            if (db == null || !db.isOpen || cachedPath != path || cachedMtime != mtime) {
                closeCacheLocked()
                db = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY)
                cachedDb = db
                cachedPath = path
                cachedMtime = mtime
            }
            openedDb = db!!
            read.lock()
        } finally {
            write.unlock()
        }
        return try {
            query(openedDb)
        } finally {
            read.unlock()
        }
    }

    fun file(context: Context): File = File(context.filesDir, "photon/" + DATABASE)
    fun installed(context: Context): Boolean {
        val target = file(context)
        if (!target.isFile || target.length() == 0L) return false
        return try {
            withReadOnlyDb(context) { it.version == VERSION }
        } catch (_: Exception) {
            false
        }
    }

    fun tokenize(query: String): String = PhotonOfflineRanking.words(query)
        .take(8).joinToString(" ") { it.take(32) + "*" }

    /**
     * Attaches straight-line geodesic distance in meters to each search candidate when [gps]
     * is valid, leaving items unchanged when no valid fix/reference is available.
     */
    internal fun withDistances(
        places: List<PlaceSearchResult>,
        gps: Pair<Double, Double>?
    ): List<PlaceSearchResult> {
        val fix = gps?.takeIf {
            it.first.isFinite() && it.second.isFinite() &&
                it.first in -90.0..90.0 && it.second in -180.0..180.0
        } ?: return places
        val lat1 = Math.toRadians(fix.first)
        val lon1 = Math.toRadians(fix.second)
        return places.map { place ->
            val dLat = Math.toRadians(place.latitude) - lat1
            val dLon = Math.toRadians(place.longitude) - lon1
            val a = sin(dLat / 2).let { it * it } +
                cos(lat1) * cos(Math.toRadians(place.latitude)) *
                sin(dLon / 2).let { it * it }
            val distance = 6371000.0 * 2.0 *
                atan2(sqrt(a.coerceIn(0.0, 1.0)), sqrt((1.0 - a).coerceAtLeast(0.0)))
            place.copy(distanceMeters = distance)
        }
    }

    /**
     * Shared offline-first named place lookup (Offline Tourist name match + Offline Photon v2 FTS,
     * falling back to online Photon only when local hits lack confidence).
     */
    internal fun searchHybridPlaces(
        context: Context?,
        query: String,
        gps: Pair<Double, Double>?,
        signal: CancellationSignal? = null,
        onHybridDecision: ((localCount: Int, onlineCount: Int, decision: String) -> Unit)? = null
    ): List<PlaceSearchResult> {
        val touristHits = if (context != null) try {
            OfflineTouristPlaceSearch.searchNames(context, query, gps)
        } catch (e: Exception) {
            Log.w("MotoGPS_Photon", "Tourist name search unavailable", e)
            emptyList()
        } else emptyList()
        val local = if (context != null && installed(context)) {
            try {
                search(context, query, gps, signal)
            } catch (e: Exception) {
                signal?.throwIfCanceled()
                if (e is CancellationException) throw e
                Log.w("MotoGPS_Photon", "Offline Photon v2 search failed; using online", e)
                emptyList()
            }
        } else emptyList()
        signal?.throwIfCanceled()
        val q = PhotonOfflineRanking.normalize(query)
        val exactLocal = local.filter {
            PhotonOfflineRanking.normalize(it.name) == q &&
                !it.name.startsWith("Via ", ignoreCase = true) &&
                !it.name.startsWith("Viale ", ignoreCase = true)
        }
        val offline = (exactLocal + touristHits + local.filterNot { it in exactLocal })
            .map { it.copy(searchSource = "Offline") }
        val confident = offline.any { HybridPlaceSearch.confident(query, it) }
        if (confident) {
            onHybridDecision?.invoke(offline.size, 0, "offline_confident")
            return withDistances(HybridPlaceSearch.merge(query, offline, emptyList()), gps)
        }
        val remote = try {
            PhotonPlaceSearch.search(query, gps).map { it.copy(searchSource = "Online") }
        } catch (e: Exception) {
            signal?.throwIfCanceled()
            if (e is CancellationException) throw e
            Log.w("MotoGPS_Photon", "Online Photon fallback unavailable", e)
            emptyList()
        }
        signal?.throwIfCanceled()
        onHybridDecision?.invoke(offline.size, remote.size, "merge")
        return withDistances(HybridPlaceSearch.merge(query, offline, remote), gps)
    }

    /** Store an imported index atomically; never touch MotoMap or Valhalla files. */
    fun install(context: Context, uri: Uri, progress: (Long) -> Unit = {}): Long {
        val target = file(context)
        val folder = target.parentFile ?: throw IOException("Cartella Photon assente")
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Impossibile creare cartella Photon")
        val part = File(folder, DATABASE + ".part")
        val backup = File(folder, DATABASE + ".backup")
        if (part.exists() && !part.delete()) throw IOException("Copia Photon precedente occupata")
        try {
            val size = if (uri.scheme == "file") {
                uri.path?.let { File(it).length() } ?: -1L
            } else {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE),
                    null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
                } ?: -1L
            }
            if (size > MAX_BYTES) throw IOException("Indice Photon troppo grande")
            if (size > 0 && folder.usableSpace < size + 64L * 1024 * 1024)
                throw IOException("Spazio libero insufficiente per importare Photon")
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Impossibile leggere il file Photon")
            input.use { source ->
                part.outputStream().buffered().use { dest ->
                    val bytes = ByteArray(128 * 1024)
                    var copied = 0L
                    var lastReported = 0L
                    while (true) {
                        val n = source.read(bytes)
                        if (n < 0) break
                        copied += n
                        if (copied > MAX_BYTES) throw IOException("Indice Photon troppo grande")
                        dest.write(bytes, 0, n)
                        if (copied - lastReported >= 64L * 1024 * 1024) {
                            progress(copied)
                            lastReported = copied
                        }
                    }
                }
            }
            if (part.length() < 16384L) throw IOException("File Photon vuoto")
            SQLiteDatabase.openDatabase(part.absolutePath, null,
                SQLiteDatabase.OPEN_READONLY).use { db ->
                if (db.version != VERSION) throw IOException("Schema Photon incompatibile")
                db.rawQuery("SELECT value FROM metadata WHERE key='source'", null).use { rows ->
                    if (!rows.moveToFirst() || rows.getString(0) != "photon-json-dump-0.1.0")
                        throw IOException("Questo SQLite non proviene dal convertitore Photon")
                }
                db.rawQuery("SELECT value FROM metadata WHERE key='places'", null).use { rows ->
                    if (!rows.moveToFirst() || (rows.getString(0).toLongOrNull() ?: 0L) <= 0L)
                        throw IOException("Indice Photon senza luoghi")
                }
                db.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' " +
                        "AND name IN ('places_fts','cities','regions')", null).use { rows ->
                    if (rows.count != 3) throw IOException("Struttura Photon v2 incompleta")
                }
                db.rawQuery("SELECT COUNT(*) FROM places", null).use { rows ->
                    if (!rows.moveToFirst() || rows.getLong(0) <= 0L)
                        throw IOException("Nessun luogo indicizzato")
                }
            }
            val write = dbLock.writeLock()
            write.lock()
            try {
                closeCacheLocked()
                if (backup.exists() && !backup.delete()) throw IOException("Backup Photon occupato")
            if (target.exists() && !target.renameTo(backup))
                throw IOException("Impossibile proteggere il vecchio indice")
            if (!part.renameTo(target)) {
                if (backup.exists()) backup.renameTo(target)
                throw IOException("Impossibile attivare il nuovo indice Photon")
            }
                if (backup.exists()) backup.delete()
            } finally {
                write.unlock()
            }
            return target.length()
        } finally {
            if (part.exists()) part.delete()
        }
    }

    fun delete(context: Context): Boolean {
        val write = dbLock.writeLock()
        write.lock()
        return try {
            closeCacheLocked()
            file(context).let { !it.exists() || it.delete() }
        } finally {
            write.unlock()
        }
    }

    /** An installed index always takes priority over the remote Photon service. */
    fun search(context: Context, query: String, gps: Pair<Double, Double>?,
               cancellationSignal: CancellationSignal? = null): List<PlaceSearchResult> {
        val target = file(context)
        if (!target.isFile) throw IOException("Indice Photon non installato")
        val match = tokenize(query)
        if (match.isBlank()) return emptyList()
        val normalized = PhotonOfflineRanking.normalize(query)
        val cityQualified = query.contains(',')
        val candidates = ArrayList<PhotonOfflineRanking.Candidate>()
        // Query contract is executed against generated v2 SQLite by the Python
        // regression test; only joined aliases c/r expose normalized names.
        val sql = """
            SELECT p.name,p.street,p.house,c.name,r.name,p.postcode,
                   p.kind,p.importance,p.lat,p.lon
              FROM places_fts JOIN places p ON p.id = places_fts.docid
              JOIN cities c ON c.id=p.city_id
              JOIN regions r ON r.id=p.region_id
             WHERE places_fts MATCH ?
             ORDER BY CASE WHEN ? = '1' AND lower(?) = lower(p.name||' '||c.name)
                           THEN 0 WHEN ? = '1' THEN 1 ELSE 0 END,
                      CASE WHEN lower(p.name)=lower(?)
                                 OR lower(p.name) LIKE lower(?||' %')
                           THEN 0 ELSE 1 END,
                      CASE WHEN ? = '1' THEN
                          (p.lat - ?) * (p.lat - ?) +
                          (p.lon - ?) * (p.lon - ?) * ? * ?
                      ELSE 0 END,
                      p.importance DESC
             LIMIT 4000
        """.trimIndent()
        val validGps = gps?.takeIf {
            it.first.isFinite() && it.second.isFinite() &&
                it.first in -90.0..90.0 && it.second in -180.0..180.0
        }
        val lat = validGps?.first ?: 0.0
        val lon = validGps?.second ?: 0.0
        val longitudeScale = cos(Math.toRadians(lat))
        withReadOnlyDb(context) { db ->
            db.rawQuery(sql, arrayOf(match,
                if (cityQualified) "1" else "0", normalized,
                if (cityQualified) "1" else "0",
                normalized, normalized,
                if (validGps != null) "1" else "0",
                lat.toString(), lat.toString(), lon.toString(), lon.toString(),
                longitudeScale.toString(), longitudeScale.toString()), cancellationSignal).use { rows ->
                while (rows.moveToNext()) {
                    candidates.add(PhotonOfflineRanking.Candidate(
                        rows.getString(0).orEmpty(), rows.getString(1).orEmpty(), rows.getString(2).orEmpty(),
                        rows.getString(3).orEmpty(), rows.getString(4).orEmpty(), rows.getString(5).orEmpty(),
                        rows.getString(6).orEmpty(), rows.getDouble(7), rows.getDouble(8),
                        rows.getDouble(9)))
                }
            }
        }
        return PhotonOfflineRanking.rank(candidates, normalized, gps)
            .map { place ->
                val address = listOf(place.street +
                    (if (place.house.isNotBlank()) " " + place.house else ""),
                    place.postcode, place.city)
                    .filter { it.isNotBlank() }.distinct().joinToString(", ")
                val area = listOf(place.city, place.region, "Italia")
                    .filter { it.isNotBlank() }.distinct().joinToString(", ")
                PlaceSearchResult(place.name, address, area, place.lat, place.lon)
            }
    }
}

/** Pure JVM ranking, exercised by Android unit tests without database or network. */
internal object PhotonOfflineRanking {
    data class Candidate(
        val name: String, val street: String, val house: String, val city: String,
        val region: String, val postcode: String, val kind: String,
        val importance: Double, val lat: Double, val lon: Double
    )
    private val tokenPattern = Regex("""[\p{L}\p{N}]+""")
    private val combiningMarksPattern = Regex("""\p{M}+""")
    private val roadPrefixes = setOf("via", "viale", "piazza", "corso", "strada", "vicolo")

    fun normalize(text: String): String {
        val folded = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
            .replace(combiningMarksPattern, "")
        return tokenPattern.findAll(folded).joinToString(" ") { it.value }
    }
    fun words(text: String): List<String> = normalize(text).split(' ').filter { it.isNotEmpty() }

    fun rank(candidates: List<Candidate>, query: String,
             gps: Pair<Double, Double>?, limit: Int = 8): List<Candidate> {
        val q = normalize(query)
        if (q.isBlank()) return emptyList()
        val queryWords = q.split(' ').toSet()
        val roadQuery = q.substringBefore(' ') in roadPrefixes
        val validGps = gps?.takeIf {
            it.first.isFinite() && it.second.isFinite() &&
                it.first in -90.0..90.0 && it.second in -180.0..180.0
        }
        // Explicit city qualifiers beat GPS distance. For ordinary searches
        // an exact city/landmark beats nearby streets with the same words.
        // Street-prefix queries retain proximity priority for house numbers.
        val norms = candidates.map { candidate ->
            Triple(normalize(candidate.name), normalize(candidate.street),
                   normalize(candidate.city))
        }
        val qualifiedCity = candidates.indices.any { index ->
            val (name, street, city) = norms[index]
            city.isNotBlank() && q.endsWith(" " + city) &&
                (q.startsWith(name + " ") ||
                    (street.isNotBlank() && q.startsWith(street + " ")))
        }
        data class Scored(val candidate: Candidate, val quality: Int,
                          val distance: Double, val kindOrder: Int)
        val scored = candidates.mapIndexed { i, candidate ->
            val (name, street, city) = norms[i]
            val nw = name.split(' ').toSet()
            val cw = city.split(' ').toSet()
            val full = nw + cw +
                normalize(candidate.region).split(' ') +
                normalize(candidate.house).split(' ')
            val exact = name == q
            val nameTokens = queryWords.all { it in nw }
            val roadKind = candidate.kind in setOf("street", "house")
            val quality = when {
                qualifiedCity && city.isNotBlank() && q == "$name $city" -> 0
                qualifiedCity && city.isNotBlank() && q.endsWith(" $city") &&
                    (q.startsWith("$name ") || q.startsWith("$street ")) -> 1
                qualifiedCity && city.isNotBlank() && q.endsWith(" $city") &&
                    queryWords.all { it in (nw + cw) } -> 2
                qualifiedCity -> 8
                roadQuery && roadKind && nameTokens -> 0
                !roadQuery && exact && candidate.kind in setOf("city", "locality") -> 0
                !roadQuery && exact && !roadKind -> 1
                !roadQuery && exact -> 2
                !roadQuery && nameTokens && !roadKind -> 3
                nameTokens -> 4
                queryWords.all { it in full } -> 5
                else -> 9
            }
            val distance = if (validGps == null) 0.0 else {
                val dLat = candidate.lat - validGps.first
                val dLon = candidate.lon - validGps.second
                val scale = cos(Math.toRadians(validGps.first))
                dLat * dLat + dLon * dLon * scale * scale
            }
            val kindOrder = when (candidate.kind) {
                "city", "locality" -> 0
                "other" -> 1
                "street" -> 2
                else -> 3
            }
            Scored(candidate, quality, distance, kindOrder)
        }.sortedWith(
            compareBy<Scored> { it.quality }
                .thenBy { it.distance }
                .thenBy { it.kindOrder }
                .thenByDescending { it.candidate.importance }
                .thenBy { it.candidate.name.length }
        )
        val ranked = scored.map { it.candidate }
        val result = ArrayList<Candidate>(limit)
        val seen = HashSet<String>()
        for (place in ranked) {
            val name = normalize(place.name)
            val city = normalize(place.city)
            val key = if (place.kind in setOf("street", "city", "locality")) {
                place.kind + "|" + name + "|" + city
            } else {
                place.kind + "|" + name + "|" + city + "|" +
                    (place.lat * 100000).toLong() + "|" + (place.lon * 100000).toLong()
            }
            if (seen.add(key)) result.add(place)
            if (result.size >= limit) break
        }
        return result
    }
}
