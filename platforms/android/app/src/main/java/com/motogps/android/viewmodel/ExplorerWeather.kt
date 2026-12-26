package com.motogps.android.viewmodel

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal object ExplorerWeather {
    private const val MAX_POINTS = 21
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val MAX_CACHE_AGE = 6 * 3600L
    private const val FRESH_CACHE_AGE = 30 * 60L
    private const val VARIABLES = "temperature_2m,apparent_temperature,precipitation_probability,precipitation,snowfall,wind_speed_10m,wind_gusts_10m,wind_direction_10m,weather_code"

    data class Sample(val lat: Double, val lon: Double, val km: Double, val elapsed: Long)
    data class Plan(val name: String, val samples: List<Sample>)
    data class Reading(val temperature: Double, val probability: Double, val precipitation: Double,
                       val wind: Double, val gust: Double, val direction: Double, val code: Int,
                       val apparent: Double? = null, val snowfall: Double = 0.0)
    enum class Warning { COLD, ICE, COLD_PRECIPITATION, WIND, STORM, SNOW, FREEZING_PRECIPITATION }
    enum class RiskLevel(val rank: Int) { NONE(0), MEDIUM(1), HIGH(2), CRITICAL(3), UNKNOWN(4) }
    data class RiskAssessment(val riskLevel: RiskLevel, val riskScore: Int, val warningLabel: String?)
    data class Point(val sample: Sample, val eta: Long, val reading: Reading?)
    data class Profile(val name: String, val points: List<Point>) {
        val readings get() = points.mapNotNull { it.reading }
        val complete get() = points.isNotEmpty() && readings.size == points.size
        val maxProbability get() = readings.maxOfOrNull { it.probability }
        val maxGust get() = readings.maxOfOrNull { it.gust }
        /** Conservative indicators on individual samples, not a road-surface forecast. */
        val warnings: Set<Warning> get() = buildSet {
            for (r in readings) {
                if (r.temperature < 5) add(Warning.COLD)
                if (r.temperature <= 0) add(Warning.ICE)
                if (r.temperature <= 3 && (r.precipitation >= 0.1 || r.code in 51..86))
                    add(Warning.COLD_PRECIPITATION)
                if (r.gust >= 40) add(Warning.WIND)
                if (r.code in setOf(95, 96, 99)) add(Warning.STORM)
                if (r.code in setOf(71, 73, 75, 77, 85, 86)) add(Warning.SNOW)
                if (r.code in setOf(56, 57, 66, 67)) add(Warning.FREEZING_PRECIPITATION)
            }
        }
    }
    data class Forecast(val plans: List<Plan>, val locations: JSONArray, val fetchedAt: Long, val cached: Boolean) {
        fun profiles(departure: Long): List<Profile> {
            var offset = 0
            return plans.map { plan ->
                Profile(plan.name, plan.samples.map { sample ->
                    val eta = departure + sample.elapsed
                    Point(sample, eta, reading(locations.optJSONObject(offset++), eta))
                })
            }
        }
    }

    /** Sample the actual geometry, including the return to origin of a circular tour.
     * ETA uses total Valhalla driving time apportioned by distance; no stop time or traffic. */
    fun sample(shape: List<Pair<Double, Double>>, duration: Long, minIntervals: Int = 1): List<Sample> {
        if (shape.size < 2 || duration <= 0 || duration > 6 * 86400L ||
            shape.any { !it.first.isFinite() || !it.second.isFinite() ||
                it.first !in -90.0..90.0 || it.second !in -180.0..180.0 }) return emptyList()
        val chain = DoubleArray(shape.size)
        for (i in 1 until shape.size) {
            val d = RoadDnaTerrainAnalysis.distance(shape[i - 1], shape[i])
            if (!d.isFinite() || d > 50000) return emptyList()
            chain[i] = chain[i - 1] + d
        }
        val total = chain.last()
        if (total < 1) return emptyList()
        val intervals = maxOf(ceil(total / 15000).toInt(), ceil(duration / 1800.0).toInt())
            .coerceIn(minIntervals.coerceIn(1, MAX_POINTS - 1), MAX_POINTS - 1)
        var segment = 1
        return (0..intervals).map { i ->
            val fraction = i.toDouble() / intervals
            val at = total * fraction
            while (segment < chain.lastIndex && chain[segment] < at) segment++
            val a = shape[segment - 1]
            val b = shape[segment]
            val span = chain[segment] - chain[segment - 1]
            val f = if (span > 0) ((at - chain[segment - 1]) / span).coerceIn(0.0, 1.0) else 0.0
            Sample(a.first + (b.first - a.first) * f, a.second + (b.second - a.second) * f,
                at / 1000, (duration * fraction).roundToLong())
        }
    }

    /** Shared by regular, circular and Explorer previews (currently 1 or 3 options). */
    fun plans(options: List<RouteOption>): List<Plan> = options.take(3).map {
        Plan(it.name, sample(RoadDnaAnalysis.geometry(it.rawRouteJson), it.durationSeconds))
    }

    /** Include the latest selectable departure (+6h), the next hourly bucket
     * and UTC midnight rollover; keep the usual short-trip request unchanged. */
    internal fun forecastDays(plans: List<Plan>): Int {
        val duration = plans.maxOfOrNull { it.samples.lastOrNull()?.elapsed ?: 0L } ?: 0L
        return (ceil((duration + 7 * 3600L) / 86400.0).toInt() + 1).coerceIn(3, 8)
    }

    /** Precipitation and gust refer to the preceding hour: choose the hour ending
     * at or immediately after ETA. Never substitute missing data or extrapolate. */
    fun reading(location: JSONObject?, eta: Long): Reading? {
        val hourly = location?.optJSONObject("hourly") ?: return null
        val time = hourly.optJSONArray("time") ?: return null
        val target = Math.floorDiv(eta, 3600L) * 3600L + if (eta % 3600L == 0L) 0L else 3600L
        val i = (0 until time.length()).firstOrNull { time.optLong(it, Long.MIN_VALUE) == target } ?: return null
        fun value(key: String, range: ClosedFloatingPointRange<Double>): Double? {
            val v = hourly.optJSONArray(key)?.optDouble(i, Double.NaN) ?: return null
            return v.takeIf { it.isFinite() && it in range }
        }
        val temperature = value("temperature_2m", -100.0..70.0) ?: return null
        val probability = value("precipitation_probability", 0.0..100.0) ?: return null
        val precipitation = value("precipitation", 0.0..500.0) ?: return null
        val wind = value("wind_speed_10m", 0.0..400.0) ?: return null
        val gust = value("wind_gusts_10m", 0.0..500.0) ?: return null
        val direction = value("wind_direction_10m", 0.0..360.0) ?: return null
        val code = value("weather_code", 0.0..99.0)?.toInt() ?: return null
        val snowfall = value("snowfall", 0.0..500.0) ?: 0.0
        return Reading(
            temperature, probability, precipitation, wind, gust, direction, code,
            value("apparent_temperature", -120.0..90.0), snowfall
        )
    }

    /** Only compare complete forecasts; no recommendation when tied. Not a safety score. */
    fun leastPrecipitation(profiles: List<Profile>): Int? {
        if (profiles.size < 2 || profiles.any { !it.complete }) return null
        val sorted = profiles.indices.sortedBy { profiles[it].maxProbability ?: 101.0 }
        val best = sorted.first()
        return best.takeIf { profiles[best].maxProbability!! < profiles[sorted[1]].maxProbability!! }
    }

    private fun coordinates(points: List<Sample>, latitude: Boolean): String =
        points.joinToString(",") { String.format(Locale.US, "%.4f", if (latitude) it.lat else it.lon) }

    /**
     * Explicit on-demand Open-Meteo query with strict short timeout (default 3s) for AI routing
     * (`avoidBadWeather` candidate filtering and manual AI weather check). Never called unless
     * triggered explicitly by the user.
     */
    fun fetchQuickReadings(
        latLons: List<Pair<Double, Double>>,
        targetEpochs: List<Long>,
        timeoutMs: Int = 3_000
    ): List<List<Reading?>> {
        if (latLons.isEmpty() || targetEpochs.isEmpty()) return emptyList()
        val clampedLatLons = latLons.take(MAX_POINTS)
        val latParam = clampedLatLons.joinToString(",") { String.format(Locale.US, "%.4f", it.first) }
        val lonParam = clampedLatLons.joinToString(",") { String.format(Locale.US, "%.4f", it.second) }
        val url = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$latParam&longitude=$lonParam" +
                "&hourly=$VARIABLES&timezone=GMT&timeformat=unixtime&forecast_days=2&wind_speed_unit=kmh"
        )
        val conn = url.openConnection() as HttpURLConnection
        val rawBody = try {
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode !in 200..299) throw IOException("HTTP " + conn.responseCode)
            conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > MAX_BYTES) throw IOException("Risposta meteo troppo grande")
                    out.write(buffer, 0, n)
                }
                out.toString(Charsets.UTF_8.name())
            }
        } finally {
            conn.disconnect()
        }
        val trimmed = rawBody.trim()
        val locations = if (trimmed.startsWith("[")) {
            JSONArray(trimmed)
        } else {
            JSONArray().put(JSONObject(trimmed))
        }
        if (locations.length() != clampedLatLons.size) {
            throw IOException("Risposta meteo incompleta")
        }
        return (0 until locations.length()).map { idx ->
            val obj = locations.optJSONObject(idx)
            targetEpochs.map { eta -> reading(obj, eta) }
        }
    }

    /**
     * Evaluates a single weather reading against motorcycle safety thresholds:
     * - CRITICAL: snowfall > 0, WMO snow/freezing codes (56, 57, 66, 67, 71..77, 85, 86), or temp <= 2.0°C
     * - HIGH: precip probability >= 40%, precipitation > 0.2 mm, WMO rain/storm (51..65, 80..82, 95..99)
     * - HIGH: wind gusts >= 45 km/h or wind speed >= 35 km/h
     * - MEDIUM: fog WMO 45 or 48
     */
    fun assessReadingRisk(reading: Reading): RiskAssessment {
        val isSnowOrIceCode = reading.code in setOf(56, 57, 66, 67, 85, 86) || reading.code in 71..77
        val isSnow = reading.snowfall > 0.0 || reading.code in 71..77 || reading.code in setOf(85, 86)
        val isCritical = isSnowOrIceCode || reading.snowfall > 0.0 || reading.temperature <= 2.0

        val isStorm = reading.code in 95..99
        val isRain = reading.probability >= 40.0 || reading.precipitation > 0.2 ||
            reading.code in 51..65 || reading.code in 80..82 || isStorm
        val isStrongWind = reading.gust >= 45.0 || reading.wind >= 35.0
        val isFog = reading.code == 45 || reading.code == 48

        var score = 0
        if (isCritical) {
            val coldBonus = (5 - reading.temperature.roundToInt()).coerceAtLeast(1)
            val snowBonus = if (isSnow) 200 else 0
            score += 1_000 + snowBonus + coldBonus
        }
        if (isRain) {
            score += 200 + reading.probability.roundToInt() + if (isStorm) 80 else 0
        }
        if (isStrongWind) {
            val peakWind = maxOf(reading.gust, reading.wind).roundToInt()
            score += 150 + peakWind
        }
        if (isFog) {
            score += 30
        }

        val tempInt = reading.temperature.roundToInt()
        val warningLabel = when {
            isSnow -> "Rischio neve (${tempInt}°C)"
            isCritical -> "Rischio ghiaccio (${tempInt}°C)"
            isStorm -> "Attenzione: temporali (${reading.probability.roundToInt()}%)"
            isStrongWind && (!isRain || reading.gust >= 50.0) ->
                "Attenzione: vento forte (${maxOf(reading.gust, reading.wind).roundToInt()} km/h)"
            isRain -> "Attenzione: pioggia (${reading.probability.roundToInt()}%)"
            isStrongWind ->
                "Attenzione: vento forte (${maxOf(reading.gust, reading.wind).roundToInt()} km/h)"
            isFog -> "Attenzione: nebbia fitta"
            else -> null
        }

        val level = when {
            isCritical -> RiskLevel.CRITICAL
            isRain || isStrongWind -> RiskLevel.HIGH
            isFog -> RiskLevel.MEDIUM
            else -> RiskLevel.NONE
        }

        return RiskAssessment(riskLevel = level, riskScore = score, warningLabel = warningLabel)
    }

    fun assessWindowRisk(readings: List<Reading?>): RiskAssessment {
        if (readings.isEmpty() || readings.any { it == null }) {
            val knownWorst = readings.filterNotNull().map(::assessReadingRisk).maxByOrNull { it.riskScore }
            return RiskAssessment(RiskLevel.UNKNOWN, Int.MAX_VALUE,
                listOfNotNull("Meteo incompleto", knownWorst?.warningLabel).joinToString(" · "))
        }
        var maxScore = 0
        var worstAssessment = RiskAssessment(RiskLevel.NONE, 0, null)
        for (reading in readings.filterNotNull()) {
            val current = assessReadingRisk(reading)
            if (current.riskScore > maxScore) {
                maxScore = current.riskScore
                worstAssessment = current
            }
        }
        return worstAssessment
    }

    data class LoopWeatherRank(val index: Int, val risk: RiskAssessment, val maxProbability: Double?) {
        val notice: String get() = when (risk.riskLevel) {
            RiskLevel.NONE -> "Meteo campionato: nessuna criticità rilevata"
            RiskLevel.UNKNOWN -> "Meteo non verificato: " + (risk.warningLabel ?: "dati incompleti")
            else -> "Meteo campionato: " + (risk.warningLabel ?: "possibili criticità")
        }
    }

    /**
     * Compare at most six already-routable loops. Three interior route samples per
     * loop, plus a shared departure/return location, fit one 19-point request.
     * Each reading is selected at that route's estimated passage time.
     * Ranking is worst sampled risk, then precipitation probability, then the
     * incoming MotoScore order. Missing data never counts as benign conditions.
     */
    fun rankLoopWeather(
        plans: List<Plan>, origin: Pair<Double, Double>, departure: Long,
        fetch: (List<Pair<Double,Double>>, List<Long>) -> List<List<Reading?>>
    ): List<LoopWeatherRank> {
        require(plans.size <= 6)
        if (plans.isEmpty()) return emptyList()
        val points = mutableListOf(origin)
        val times = linkedSetOf(departure)
        val requests = plans.map { plan ->
            val samples = plan.samples
            if (samples.size < 5) emptyList() else {
                val interior = listOf(1,2,3).map { part ->
                    samples[(samples.lastIndex * part / 4.0).roundToInt()]
                }
                val checks = mutableListOf(0 to departure)
                for (sample in interior) {
                    val pointIndex = points.size
                    points.add(sample.lat to sample.lon)
                    val eta = departure + sample.elapsed
                    times.add(eta)
                    checks.add(pointIndex to eta)
                }
                val arrival = departure + samples.last().elapsed
                times.add(arrival)
                checks.add(0 to arrival)
                checks
            }
        }
        check(points.size <= MAX_POINTS)
        val epochs = times.toList()
        val timeIndices = epochs.withIndex().associate { it.value to it.index }
        val readings = if (points.size > 1) fetch(points, epochs) else emptyList()
        return requests.mapIndexed { index, checks ->
            val routeReadings = checks.map { (point, eta) ->
                readings.getOrNull(point)?.getOrNull(timeIndices.getValue(eta))
            }
            LoopWeatherRank(index, assessWindowRisk(routeReadings),
                routeReadings.filterNotNull().maxOfOrNull { it.probability })
        }.sortedWith(compareBy<LoopWeatherRank> { it.risk.riskLevel.rank }
            .thenBy { it.risk.riskScore }
            // Partial readings never favour an unverified route.
            .thenBy { if (it.risk.riskLevel == RiskLevel.UNKNOWN) Double.POSITIVE_INFINITY
                else it.maxProbability ?: Double.POSITIVE_INFINITY }
            .thenBy { it.index })
    }

    fun formatCompactPointSummary(label: String, reading: Reading?): String {
        if (reading == null) return "$label: n.d."
        val temp = reading.temperature.roundToInt()
        val rainPct = reading.probability.roundToInt()
        val windKmh = maxOf(reading.wind, reading.gust).roundToInt()
        return if (windKmh >= 20) {
            "$label: ${temp}°C, pioggia ${rainPct}%, vento $windKmh km/h"
        } else {
            "$label: ${temp}°C, pioggia ${rainPct}%"
        }
    }

    fun buildManualBriefingInput(
        departure: Reading?,
        midpoint: Reading?,
        arrival: Reading?
    ): String {
        val depText = formatCompactPointSummary("Partenza", departure)
        val midText = formatCompactPointSummary("Punto indicativo intermedio", midpoint)
        val arrText = formatCompactPointSummary("Punto indicativo finale", arrival)
        val available = listOfNotNull(departure, midpoint, arrival)
        if (available.isEmpty()) {
            return "$depText | $midText | $arrText"
        }
        val minTemp = available.minOf { it.temperature }.roundToInt()
        val maxGust = available.maxOf { maxOf(it.gust, it.wind) }.roundToInt()
        val hasSnow = available.any {
            it.snowfall > 0.0 || it.code in 71..77 || it.code in setOf(56, 57, 66, 67, 85, 86)
        }
        val hasFog = available.any { it.code == 45 || it.code == 48 }
        val extras = (if (available.size < 3) "Campioni parziali: " else "") +
            "Tmin ${minTemp}°C, raffiche max $maxGust km/h, " +
            "neve=${if (hasSnow) "si" else "no"}, nebbia=${if (hasFog) "si" else "no"}"
        return "$depText | $midText | $arrText | $extras"
    }

    /** Explicit preview only. One batched request for at most 63 samples.
     * One bounded cache entry, keyed to the exact ordered query coordinates.
     * Cache is not used across different routes or beyond its validity. */
    fun fetch(context: Context, plans: List<Plan>, force: Boolean = false): Forecast {
        val points = plans.flatMap { it.samples }
        require(plans.isNotEmpty() && plans.all { it.samples.isNotEmpty() } && points.size <= 63)
        val lat = coordinates(points, true)
        val lon = coordinates(points, false)
        val days = forecastDays(plans)
        // Keep short-route cache keys compatible with the earlier implementation.
        val keyPrefix = if (days == 3) "v1|" else "v1-days$days|"
        val key = MessageDigest.getInstance("SHA-256").digest((keyPrefix + lat + "|" + lon).toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val file = AtomicFile(File(context.cacheDir, "explorer-weather-v1.json"))
        val now = System.currentTimeMillis() / 1000
        val cached = try {
            if (file.baseFile.length() > MAX_BYTES + 4096) null else {
                val json = JSONObject(file.readFully().toString(Charsets.UTF_8))
                val stamp = json.getLong("fetched_at")
                val data = json.getJSONArray("locations")
                if (json.getString("key") == key && now - stamp in 0..MAX_CACHE_AGE &&
                    data.length() == points.size) Forecast(plans, data, stamp, true) else null
            }
        } catch (_: Exception) { null }
        if (!force && cached != null && now - cached.fetchedAt < FRESH_CACHE_AGE) return cached
        try {
            val url = URL("https://api.open-meteo.com/v1/forecast?latitude=" + lat +
                "&longitude=" + lon + "&hourly=" + VARIABLES +
                "&timezone=GMT&timeformat=unixtime&forecast_days=$days&wind_speed_unit=kmh")
            val conn = url.openConnection() as HttpURLConnection
            val data = try {
                conn.connectTimeout = 5000
                conn.readTimeout = 10000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Accept", "application/json")
                if (conn.responseCode !in 200..299) throw IOException("HTTP " + conn.responseCode)
                val bytes = conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (out.size() + n > MAX_BYTES) throw IOException("Risposta meteo troppo grande")
                        out.write(buffer, 0, n)
                    }
                    out.toByteArray()
                }
                JSONArray(bytes.toString(Charsets.UTF_8))
            } finally { conn.disconnect() }
            if (data.length() != points.size || (0 until data.length()).any {
                data.optJSONObject(it)?.optJSONObject("hourly")?.optJSONArray("time") == null
            }) throw IOException("Risposta meteo incompleta")
            val stamp = System.currentTimeMillis() / 1000
            try {
                val bytes = JSONObject().put("key", key).put("fetched_at", stamp)
                    .put("locations", data).toString().toByteArray(Charsets.UTF_8)
                val stream = file.startWrite()
                try { stream.write(bytes); file.finishWrite(stream) }
                catch (e: Exception) { file.failWrite(stream) }
            } catch (_: Exception) { /* Network result remains usable. */ }
            return Forecast(plans, data, stamp, false)
        } catch (e: Exception) {
            return cached ?: throw IOException("Previsioni non disponibili", e)
        }
    }
}
