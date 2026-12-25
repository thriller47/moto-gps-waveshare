package com.motogps.android.viewmodel

import com.motogps.android.diagnostics.AiPipelineTrace

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.CancellationSignal
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.IOException
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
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
            openedDb = requireNotNull(db)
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
     * Shared offline-first named place lookup (Offline Photon v2 FTS + compact/Levenshtein fallback
     * + Offline Tourist name match, falling back to online Photon only when local routable hits
     * lack confidence).
     */
    internal fun searchHybridPlaces(
        context: Context?,
        query: String,
        gps: Pair<Double, Double>?,
        signal: CancellationSignal? = null,
        onHybridDecision: ((localCount: Int, onlineCount: Int, decision: String) -> Unit)? = null
    ): List<PlaceSearchResult> {
        AiPipelineTrace.lookup(query,gps)
        val touristHits = if (context != null) try {
            AiPipelineTrace.measure("AI_TOURIST") {
                OfflineTouristPlaceSearch.searchNames(context, query, gps)
            }
        } catch (e: Exception) {
            Log.w("MotoGPS_Photon", "Tourist name search unavailable", e)
            emptyList()
        } else emptyList()
        val local = if (context != null && installed(context)) {
            try {
                AiPipelineTrace.measure("AI_PHOTON_LOCAL") { search(context, query, gps, signal) }
            } catch (e: Exception) {
                signal?.throwIfCanceled()
                if (e is CancellationException) throw e
                Log.w("MotoGPS_Photon", "Offline Photon v2 search failed; using online", e)
                emptyList()
            }
        } else emptyList()
        signal?.throwIfCanceled()
        val q = PhotonOfflineRanking.normalize(query)
        val isRoad = PhotonOfflineRanking.isRoadQuery(q)
        val exactLocal = local.filter {
            PhotonOfflineRanking.normalize(it.name) == q &&
                (isRoad || !PhotonOfflineRanking.startsWithRoadPrefix(it.name))
        }
        // Keep routable Photon candidates ahead of non-routable tourist polygons so an area hit
        // named like a city ("Torino") can never crowd out or hijack route destination resolution.
        val offline = (exactLocal + local.filterNot { it in exactLocal } + touristHits)
            .map { it.copy(searchSource = "Offline") }
        val confident = offline.any { !it.requiresRoadAccess && HybridPlaceSearch.confident(query, it) }
        if (confident) {
            AiPipelineTrace.event("AI_PHOTON_RESULT","local=${local.size} tourist=${touristHits.size} online=0 decision=offline_confident")
            onHybridDecision?.invoke(offline.size, 0, "offline_confident")
            return withDistances(HybridPlaceSearch.merge(query, offline, emptyList()), gps)
        }
        // Do not wait for HTTP timeouts when Android knows there is no
        // validated Internet connection. An unavailable status API does not
        // itself prove that the network is offline.
        val internetAvailable=context?.let { ctx ->
            runCatching {
                val cm=ctx.getSystemService(ConnectivityManager::class.java)
                val network=cm?.activeNetwork
                network!=null && cm.getNetworkCapabilities(network)
                    ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true
            }.getOrDefault(true)
        } ?: true
        if(!internetAvailable) {
            signal?.throwIfCanceled()
            AiPipelineTrace.event("AI_PHOTON_RESULT","local=${local.size} tourist=${touristHits.size} online=0 decision=no_validated_network")
            onHybridDecision?.invoke(offline.size,0,"no_validated_network")
            return withDistances(HybridPlaceSearch.merge(query,offline,emptyList()),gps)
        }
        val remote = try {
            AiPipelineTrace.measure("AI_PHOTON_ONLINE") {
                PhotonPlaceSearch.search(query, gps).map { it.copy(searchSource = "Online") }
            }
        } catch (e: Exception) {
            signal?.throwIfCanceled()
            if (e is CancellationException) throw e
            Log.w("MotoGPS_Photon", "Online Photon fallback unavailable", e)
            emptyList()
        }
        signal?.throwIfCanceled()
        AiPipelineTrace.event("AI_PHOTON_RESULT","local=${local.size} tourist=${touristHits.size} online=${remote.size} decision=merge")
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

    /** A possible street in the destination town vetoes the shorthand waypoint. */
    internal fun c7StreetConflict(context: Context, town: String, suffix: String): Boolean {
        val match = tokenize("via $suffix $town")
        if (match.isEmpty()) return true
        return withReadOnlyDb(context) { db ->
            db.rawQuery("""
                SELECT 1 FROM places_fts JOIN places p ON p.id=places_fts.docid
                 WHERE places_fts MATCH ?
                   AND (lower(p.kind) IN ('street','house') OR length(p.street)>0)
                 LIMIT 1
            """.trimIndent(), arrayOf(match)).use { it.moveToFirst() }
        }
    }

    /** Bare C7 names must be unique whole settlement names in the local index.
     * Never choose by GPS bias, fuzzy ranking, or online fallback. */
    internal fun exactC7Locality(context: Context, query: String): PlaceSearchResult? =
        exactC7Options(context,query).singleOrNull()

    internal fun exactC7Options(context: Context, query: String): List<PlaceSearchResult> {
        if (!file(context).isFile) return emptyList()
        val normalized = PhotonOfflineRanking.normalize(query)
        val match = tokenize(query)
        if (match.isBlank() || PhotonOfflineRanking.isRoadQuery(normalized)) return emptyList()
        val rows = ArrayList<PhotonOfflineRanking.Candidate>()
        withReadOnlyDb(context) { db ->
            readCandidates(db, """
                SELECT p.name,p.street,p.house,c.name,r.name,p.postcode,
                       p.kind,p.importance,p.lat,p.lon
                  FROM places_fts JOIN places p ON p.id=places_fts.docid
                  JOIN cities c ON c.id=p.city_id JOIN regions r ON r.id=p.region_id
                 WHERE places_fts MATCH ?
                   AND lower(p.kind) IN ('city','town','municipality','village','locality','hamlet')
                 LIMIT 20001
            """.trimIndent(), arrayOf(match), null, rows)
        }
        if (rows.size >= 20001) return emptyList()
        return toPlaceSearchResults(PhotonOfflineRanking.settlementOptions(normalized, rows))
    }

    fun search(context: Context, query: String, gps: Pair<Double, Double>?,
               cancellationSignal: CancellationSignal? = null): List<PlaceSearchResult> {
        val target = file(context)
        if (!target.isFile) throw IOException("Indice Photon non installato")
        val match = tokenize(query)
        if (match.isBlank()) return emptyList()
        val normalized = PhotonOfflineRanking.normalize(query)
        val cityQualified = query.contains(',')
        val isRoad = PhotonOfflineRanking.isRoadQuery(normalized)
        val candidates = ArrayList<PhotonOfflineRanking.Candidate>()

        // Phase 1 (non-road queries only): Targeted exact-name lookup (`lower(p.name) = lower(?)`)
        // prioritizing urban settlements (`city`, `town`, `municipality`, `village`, `locality`)
        // so homonymous streets ("Via Torino", "Corso Torino") cannot saturate FTS LIMIT.
        val exactCitySql = """
            SELECT p.name,p.street,p.house,c.name,r.name,p.postcode,
                   p.kind,p.importance,p.lat,p.lon
              FROM places_fts JOIN places p ON p.id = places_fts.docid
              JOIN cities c ON c.id=p.city_id
              JOIN regions r ON r.id=p.region_id
             WHERE places_fts MATCH ?
               AND lower(p.name) = lower(?)
             ORDER BY CASE WHEN lower(p.kind) IN ('city','town','municipality') THEN 0
                           WHEN lower(p.kind) IN ('village','locality') THEN 1
                           WHEN lower(p.kind) IN ('street','house') THEN 3
                           ELSE 2 END,
                      p.importance DESC,
                      CASE WHEN ? = '1' THEN
                          (p.lat - ?) * (p.lat - ?) +
                          (p.lon - ?) * (p.lon - ?) * ? * ?
                      ELSE 0 END
             LIMIT 200
        """.trimIndent()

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
                      CASE WHEN lower(p.kind) IN ('city','town','municipality') THEN 0
                           WHEN lower(p.kind) IN ('village','locality') THEN 1
                           WHEN lower(p.kind) IN ('street','house') THEN 3
                           ELSE 2 END,
                      CASE WHEN ? = '1' THEN
                          (p.lat - ?) * (p.lat - ?) +
                          (p.lon - ?) * (p.lon - ?) * ? * ?
                      ELSE 0 END,
                      p.importance DESC
             LIMIT 8000
        """.trimIndent()

        // Street/house queries ("Via Torino", "Corso Torino 12", "SS 36") never boost cities;
        // exact LOWER(p.name) = LOWER(?) and `street`/`house` kinds take strict priority.
        val roadSql = """
            SELECT p.name,p.street,p.house,c.name,r.name,p.postcode,
                   p.kind,p.importance,p.lat,p.lon
              FROM places_fts JOIN places p ON p.id = places_fts.docid
              JOIN cities c ON c.id=p.city_id
              JOIN regions r ON r.id=p.region_id
             WHERE places_fts MATCH ?
             ORDER BY CASE WHEN ? = '1' AND lower(?) = lower(p.name||' '||c.name)
                           THEN 0 WHEN ? = '1' THEN 1 ELSE 0 END,
                      CASE WHEN lower(p.kind) IN ('street','house') THEN 0
                           WHEN lower(p.kind) = 'other' THEN 1
                           ELSE 2 END,
                      CASE WHEN lower(p.name) = lower(?) THEN 0
                           WHEN lower(p.name) LIKE lower(?||' %') THEN 1
                           ELSE 2 END,
                      CASE WHEN ? = '1' THEN
                          (p.lat - ?) * (p.lat - ?) +
                          (p.lon - ?) * (p.lon - ?) * ? * ?
                      ELSE 0 END,
                      p.importance DESC
             LIMIT 8000
        """.trimIndent()

        val validGps = gps?.takeIf {
            it.first.isFinite() && it.second.isFinite() &&
                it.first in -90.0..90.0 && it.second in -180.0..180.0
        }
        val lat = validGps?.first ?: 0.0
        val lon = validGps?.second ?: 0.0
        val longitudeScale = cos(Math.toRadians(lat))
        val hasGpsFlag = if (validGps != null) "1" else "0"
        val latStr = lat.toString()
        val lonStr = lon.toString()
        val scaleStr = longitudeScale.toString()
        val commonArgs = arrayOf(
            match,
            if (cityQualified) "1" else "0", normalized,
            if (cityQualified) "1" else "0",
            normalized, normalized,
            hasGpsFlag,
            latStr, latStr, lonStr, lonStr,
            scaleStr, scaleStr
        )

        withReadOnlyDb(context) { db ->
            if (!isRoad) {
                if (!cityQualified) {
                    readCandidates(
                        db = db,
                        sql = exactCitySql,
                        args = arrayOf(
                            match,
                            query.trim(),
                            hasGpsFlag,
                            latStr,
                            latStr,
                            lonStr,
                            lonStr,
                            scaleStr,
                            scaleStr
                        ),
                        cancellationSignal = cancellationSignal,
                        out = candidates
                    )
                }
                val hasPrimaryCityHit = candidates.any {
                    it.kind.lowercase(Locale.ROOT) in PhotonOfflineRanking.primarySettlementKinds &&
                        PhotonOfflineRanking.normalize(it.name) == normalized
                }
                if (!hasPrimaryCityHit) {
                    readCandidates(
                        db = db,
                        sql = sql,
                        args = commonArgs,
                        cancellationSignal = cancellationSignal,
                        out = candidates
                    )
                }
            } else {
                readCandidates(
                    db = db,
                    sql = roadSql,
                    args = commonArgs,
                    cancellationSignal = cancellationSignal,
                    out = candidates
                )
            }

            val rankedPrimary = PhotonOfflineRanking.rank(candidates, normalized, gps)
            if (rankedPrimary.isNotEmpty()) {
                return@withReadOnlyDb toPlaceSearchResults(rankedPrimary)
            }

            // Tolerant STT fallback: compact no-space/no-accent lookup + Levenshtein <= 2 (>= 6 chars).
            val fuzzyCandidates = collectFuzzyCandidates(
                db = db,
                query = query,
                exactCitySql = exactCitySql,
                hasGpsFlag = hasGpsFlag,
                latStr = latStr,
                lonStr = lonStr,
                scaleStr = scaleStr,
                isRoadQuery = isRoad,
                cancellationSignal = cancellationSignal
            )
            val fuzzyRanked = PhotonOfflineRanking.rankFuzzyMatches(fuzzyCandidates, query, gps)
            toPlaceSearchResults(fuzzyRanked)
        }.let { return it }
    }

    private fun readCandidates(
        db: SQLiteDatabase,
        sql: String,
        args: Array<String>,
        cancellationSignal: CancellationSignal?,
        out: MutableList<PhotonOfflineRanking.Candidate>
    ) {
        db.rawQuery(sql, args, cancellationSignal).use { rows ->
            while (rows.moveToNext()) {
                out.add(
                    PhotonOfflineRanking.Candidate(
                        rows.getString(0).orEmpty(),
                        rows.getString(1).orEmpty(),
                        rows.getString(2).orEmpty(),
                        rows.getString(3).orEmpty(),
                        rows.getString(4).orEmpty(),
                        rows.getString(5).orEmpty(),
                        rows.getString(6).orEmpty(),
                        rows.getDouble(7),
                        rows.getDouble(8),
                        rows.getDouble(9)
                    )
                )
            }
        }
    }

    private fun collectFuzzyCandidates(
        db: SQLiteDatabase,
        query: String,
        exactCitySql: String,
        hasGpsFlag: String,
        latStr: String,
        lonStr: String,
        scaleStr: String,
        isRoadQuery: Boolean,
        cancellationSignal: CancellationSignal?
    ): List<PhotonOfflineRanking.Candidate> {
        val compactQuery = PhotonOfflineRanking.compactNormalize(query)
        if (compactQuery.length < 3) return emptyList()
        val collected = ArrayList<PhotonOfflineRanking.Candidate>()

        // 1) For non-road queries, fast scan of distinct `cities` names (~10k rows) catching
        // merged/split STT mistakes such as "domo ossola" -> "Domodossola".
        if (!isRoadQuery) {
            val cityNames = ArrayList<Pair<String, Int>>()
            db.rawQuery("SELECT name FROM cities WHERE name <> ''", null, cancellationSignal).use { rows ->
                while (rows.moveToNext()) {
                    val cityName = rows.getString(0).orEmpty()
                    if (PhotonOfflineRanking.isFuzzyMatch(query, cityName)) {
                        val dist = PhotonOfflineRanking.levenshtein(
                            compactQuery,
                            PhotonOfflineRanking.compactNormalize(cityName)
                        )
                        cityNames.add(cityName to dist)
                    }
                }
            }
            val topMatchedCities = cityNames
                .sortedWith(compareBy<Pair<String, Int>> { it.second }.thenBy { it.first.length })
                .distinctBy { PhotonOfflineRanking.normalize(it.first) }
                .take(5)
            for ((cityName, _) in topMatchedCities) {
                val cityMatch = tokenize(cityName)
                if (cityMatch.isBlank()) continue
                readCandidates(
                    db = db,
                    sql = exactCitySql,
                    args = arrayOf(
                        cityMatch,
                        cityName,
                        hasGpsFlag,
                        latStr,
                        latStr,
                        lonStr,
                        lonStr,
                        scaleStr,
                        scaleStr
                    ),
                    cancellationSignal = cancellationSignal,
                    out = collected
                )
            }
            if (collected.isNotEmpty()) return collected
        }

        // 2) Secondary bounded FTS prefix probe (for landmarks/passes like "passio dello stelio")
        // plus exact compact `REPLACE(LOWER(p.name), ' ', '') = ?` lookup.
        val prefixTokens = PhotonOfflineRanking.words(query)
            .filter { it.length >= 3 }
            .take(3)
            .map { it.take(3) + "*" }
        val prefixSql = """
            SELECT p.name,p.street,p.house,c.name,r.name,p.postcode,
                   p.kind,p.importance,p.lat,p.lon
              FROM places_fts JOIN places p ON p.id = places_fts.docid
              JOIN cities c ON c.id=p.city_id
              JOIN regions r ON r.id=p.region_id
             WHERE places_fts MATCH ?
             ORDER BY p.importance DESC
             LIMIT 400
        """.trimIndent()
        for (prefixMatch in prefixTokens) {
            readCandidates(db, prefixSql, arrayOf(prefixMatch), cancellationSignal, collected)
            if (collected.size >= 400) break
        }
        if (collected.none { PhotonOfflineRanking.isFuzzyMatch(query, it.name) }) {
            val compactSql = if (isRoadQuery) {
                """
                    SELECT p.name,p.street,p.house,c.name,r.name,p.postcode,
                           p.kind,p.importance,p.lat,p.lon
                      FROM places p
                      JOIN cities c ON c.id=p.city_id
                      JOIN regions r ON r.id=p.region_id
                     WHERE REPLACE(LOWER(p.name), ' ', '') = ?
                     ORDER BY CASE WHEN lower(p.kind) IN ('street','house') THEN 0
                                   WHEN lower(p.kind) = 'other' THEN 1
                                   ELSE 2 END,
                              p.importance DESC
                     LIMIT 50
                """.trimIndent()
            } else {
                """
                    SELECT p.name,p.street,p.house,c.name,r.name,p.postcode,
                           p.kind,p.importance,p.lat,p.lon
                      FROM places p
                      JOIN cities c ON c.id=p.city_id
                      JOIN regions r ON r.id=p.region_id
                     WHERE REPLACE(LOWER(p.name), ' ', '') = ?
                     ORDER BY CASE WHEN lower(p.kind) IN ('city','town','municipality') THEN 0
                                   WHEN lower(p.kind) IN ('village','locality') THEN 1
                                   WHEN lower(p.kind) IN ('street','house') THEN 3
                                   ELSE 2 END,
                              p.importance DESC
                     LIMIT 50
                """.trimIndent()
            }
            readCandidates(db, compactSql, arrayOf(compactQuery), cancellationSignal, collected)
        }
        return collected
    }

    private fun toPlaceSearchResults(
        ranked: List<PhotonOfflineRanking.Candidate>
    ): List<PlaceSearchResult> = ranked.map { place ->
        val address = listOf(
            place.street + (if (place.house.isNotBlank()) " " + place.house else ""),
            place.postcode,
            place.city
        ).filter { it.isNotBlank() }.distinct().joinToString(", ")
        val area = listOf(place.city, place.region, "Italia")
            .filter { it.isNotBlank() }.distinct().joinToString(", ")
        PlaceSearchResult(place.name, address, area, place.lat, place.lon,
            photonStreetHint = PhotonStreetHint.offline(place.kind, place.name, place.street, place.house))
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
    private val houseNumberOrRouteCodePattern = Regex("""(?:ss|sp)?\d+[a-z]?""")
    private val roadPrefixes = setOf(
        "via", "viale", "corso", "piazza", "piazzale", "largo", "strada", "vicolo", "ss", "sp"
    )
    internal val primarySettlementKinds = setOf("city", "town", "municipality")
    internal val secondarySettlementKinds = setOf("village", "locality")
    private val roadKinds = setOf("street", "house")

    /** Prefer the same settlement tier as manual search, never pick by row order. */
    fun uniqueSettlement(normalized: String, rows: List<Candidate>): Candidate? =
        settlementOptions(normalized, rows).singleOrNull()

    fun settlementOptions(normalized: String, rows: List<Candidate>): List<Candidate> {
        val exact = rows.filter {
            normalize(it.name) == normalized && it.lat in -90.0..90.0 && it.lon in -180.0..180.0
        }
        val primary = exact.filter { it.kind.lowercase(Locale.ROOT) in primarySettlementKinds }
        val tier = primary.ifEmpty {
            exact.filter { it.kind.lowercase(Locale.ROOT) in secondarySettlementKinds || it.kind.equals("hamlet",true) }
        }
        return tier.distinctBy { listOf(it.city,it.region,it.lat,it.lon) }
    }

    fun normalize(text: String): String {
        val folded = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
            .replace(combiningMarksPattern, "")
        return tokenPattern.findAll(folded).joinToString(" ") { it.value }
    }

    /** Accent-stripped, lowercase, spaceless form (e.g. `"domo ossola"` -> `"domoossola"`). */
    fun compactNormalize(text: String): String {
        val folded = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
            .replace(combiningMarksPattern, "")
        return tokenPattern.findAll(folded).joinToString("") { it.value }
    }

    fun words(text: String): List<String> = normalize(text).split(' ').filter { it.isNotEmpty() }

    fun startsWithRoadPrefix(name: String): Boolean {
        val norm = normalize(name)
        return norm.isNotEmpty() && norm.substringBefore(' ') in roadPrefixes
    }

    fun containsHouseNumber(normalizedQuery: String): Boolean =
        normalizedQuery.split(' ').any { it.isNotEmpty() && houseNumberOrRouteCodePattern.matches(it) }

    fun isRoadQuery(normalizedQuery: String): Boolean =
        normalizedQuery.isNotEmpty() &&
            (normalizedQuery.substringBefore(' ') in roadPrefixes ||
                containsHouseNumber(normalizedQuery))

    private fun kindSortOrder(
        kindLower: String,
        roadQuery: Boolean,
        hasHouseNumber: Boolean
    ): Int = if (roadQuery) {
        when (kindLower) {
            "house" -> if (hasHouseNumber) 0 else 1
            "street" -> if (hasHouseNumber) 1 else 0
            "other" -> 2
            else -> 3
        }
    } else {
        when (kindLower) {
            in primarySettlementKinds -> 0
            in secondarySettlementKinds -> 1
            "other" -> 2
            "street" -> 3
            else -> 4
        }
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in a.indices) {
            curr[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                curr[j + 1] = min(
                    min(curr[j] + 1, prev[j + 1] + 1),
                    prev[j] + cost
                )
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }

    /**
     * Returns true for spaceless/accent-free equality (`"domo ossola"` == `"Domodossola"`) or
     * Levenshtein distance <= 2 when both compact forms have at least 6 characters.
     */
    fun isFuzzyMatch(query: String, candidateName: String): Boolean {
        val qCompact = compactNormalize(query)
        val cCompact = compactNormalize(candidateName)
        if (qCompact.isEmpty() || cCompact.isEmpty()) return false
        if (qCompact == cCompact) return true
        return qCompact.length >= 6 &&
            cCompact.length >= 6 &&
            abs(qCompact.length - cCompact.length) <= 2 &&
            levenshtein(qCompact, cCompact) <= 2
    }

    fun rankFuzzyMatches(
        candidates: List<Candidate>,
        query: String,
        gps: Pair<Double, Double>?,
        limit: Int = 8
    ): List<Candidate> {
        val qCompact = compactNormalize(query)
        if (qCompact.isEmpty() || limit <= 0) return emptyList()
        val normalizedQuery = normalize(query)
        val roadQuery = isRoadQuery(normalizedQuery)
        val hasHouseNumber = containsHouseNumber(normalizedQuery)
        val validGps = gps?.takeIf {
            it.first.isFinite() && it.second.isFinite() &&
                it.first in -90.0..90.0 && it.second in -180.0..180.0
        }
        val filtered = candidates.filter { candidate ->
            val kindLower = candidate.kind.lowercase(Locale.ROOT)
            val kindAllowed = if (roadQuery) kindLower in roadKinds else kindLower !in roadKinds
            kindAllowed && isFuzzyMatch(query, candidate.name)
        }
        data class FuzzyScored(
            val candidate: Candidate,
            val editDist: Int,
            val kindOrder: Int,
            val importance: Double,
            val distance: Double
        )
        val ordered = filtered.map { candidate ->
            val kindLower = candidate.kind.lowercase(Locale.ROOT)
            val kindOrder = kindSortOrder(kindLower, roadQuery, hasHouseNumber)
            val dist = if (validGps == null) 0.0 else {
                val dLat = candidate.lat - validGps.first
                val dLon = candidate.lon - validGps.second
                val scale = cos(Math.toRadians(validGps.first))
                dLat * dLat + dLon * dLon * scale * scale
            }
            FuzzyScored(
                candidate = candidate,
                editDist = levenshtein(qCompact, compactNormalize(candidate.name)),
                kindOrder = kindOrder,
                importance = candidate.importance,
                distance = dist
            )
        }.sortedWith(
            compareBy<FuzzyScored> { it.editDist }
                .thenBy { it.kindOrder }
                .thenByDescending { it.importance }
                .thenBy { it.distance }
                .thenBy { it.candidate.name.length }
        ).map { it.candidate }

        return dedupeCandidates(ordered, limit)
    }

    fun rank(candidates: List<Candidate>, query: String,
             gps: Pair<Double, Double>?, limit: Int = 8): List<Candidate> {
        val q = normalize(query)
        if (q.isBlank()) return emptyList()
        val queryWords = q.split(' ').toSet()
        val roadQuery = isRoadQuery(q)
        val hasHouseNumber = containsHouseNumber(q)
        val validGps = gps?.takeIf {
            it.first.isFinite() && it.second.isFinite() &&
                it.first in -90.0..90.0 && it.second in -180.0..180.0
        }
        // Explicit city qualifiers beat GPS distance. For non-road searches
        // an exact city/landmark beats nearby streets with the same words.
        // Street-prefix and house-number queries disable city boosting and favor `street`/`house`.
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
                          val importancePriority: Double,
                          val distance: Double,
                          val exactRoadPenalty: Int,
                          val kindOrder: Int)
        val scored = candidates.mapIndexed { i, candidate ->
            val (name, street, city) = norms[i]
            val nw = name.split(' ').toSet()
            val cw = city.split(' ').toSet()
            val full = nw + cw +
                normalize(candidate.region).split(' ') +
                normalize(candidate.house).split(' ')
            val exact = name == q
            val nameTokens = queryWords.all { it in nw }
            val kindLower = candidate.kind.lowercase(Locale.ROOT)
            val roadKind = kindLower in roadKinds
            val quality = when {
                qualifiedCity && city.isNotBlank() && q == "$name $city" -> 0
                qualifiedCity && city.isNotBlank() && q.endsWith(" $city") &&
                    (q.startsWith("$name ") || q.startsWith("$street ")) -> 1
                qualifiedCity && city.isNotBlank() && q.endsWith(" $city") &&
                    queryWords.all { it in (nw + cw) } -> 2
                qualifiedCity -> 8
                roadQuery && roadKind && nameTokens -> 0
                !roadQuery && exact && kindLower in primarySettlementKinds -> 0
                !roadQuery && exact && kindLower in secondarySettlementKinds -> 1
                !roadQuery && exact && !roadKind -> 2
                !roadQuery && exact -> 3
                !roadQuery && nameTokens && !roadKind -> 4
                nameTokens -> 5
                queryWords.all { it in full } -> 6
                else -> 9
            }
            val distance = if (validGps == null) 0.0 else {
                val dLat = candidate.lat - validGps.first
                val dLon = candidate.lon - validGps.second
                val scale = cos(Math.toRadians(validGps.first))
                dLat * dLat + dLon * dLon * scale * scale
            }
            val exactRoadPenalty = if (roadQuery && !exact) 1 else 0
            val kindOrder = kindSortOrder(kindLower, roadQuery, hasHouseNumber)
            // Only apply settlement importance priority when query is NOT a street/house-number search.
            val importancePriority = if (!roadQuery && !qualifiedCity && quality <= 1) {
                -candidate.importance
            } else {
                0.0
            }
            Scored(candidate, quality, importancePriority, distance, exactRoadPenalty, kindOrder)
        }.sortedWith(
            compareBy<Scored> { it.quality }
                .thenBy { it.importancePriority }
                .thenBy { it.distance }
                .thenBy { it.exactRoadPenalty }
                .thenBy { it.kindOrder }
                .thenByDescending { it.candidate.importance }
                .thenBy { it.candidate.name.length }
        )
        return dedupeCandidates(scored.map { it.candidate }, limit)
    }

    private fun dedupeCandidates(ranked: List<Candidate>, limit: Int): List<Candidate> {
        val result = ArrayList<Candidate>(limit)
        val seen = HashSet<String>()
        for (place in ranked) {
            val name = normalize(place.name)
            val city = normalize(place.city)
            val key = if (place.kind.lowercase(Locale.ROOT) in (primarySettlementKinds + secondarySettlementKinds + "street")) {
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
