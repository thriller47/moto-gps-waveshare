package com.motogps.android.viewmodel

import com.motogps.android.routing.ValhallaTurnGuidance
import com.motogps.android.routing.ValhallaRouteLocations
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import kotlin.math.*

enum class SmartStopKind(val label: String, val tourist: Set<String> = emptySet()) {
    FUEL("Benzina"), COFFEE("Caffè"), FOOD("Pranzo"), VIEWPOINT("Belvedere", setOf("belvedere")),
    HOTEL("Pernottamento"),
    LAKE("Lago", setOf("lago")), BEACH("Spiaggia", setOf("spiaggia")),
    CASTLE("Castello", setOf("castello")), WATERFALL("Cascata", setOf("cascata")),
    PEAK("Vetta", setOf("vetta")), PARK("Parco", setOf("parco")),
    RESERVE("Riserva", setOf("riserva")), GARDEN("Giardino", setOf("giardino")),
    MUSEUM("Museo", setOf("museo")), ARCHAEOLOGY("Archeologia", setOf("archeologia")),
    RUINS("Rovine", setOf("rovine")), MONUMENT("Monumento", setOf("monumento")),
    ATTRACTION("Attrazione", setOf("attrazione")),
    SPA("Terme", setOf("terme_naturali", "terme_stabilimento")),
    NATURE("Natura", setOf("riserva","parco","lago","cascata","vetta","giardino")),
    CULTURE("Cultura", setOf("museo","archeologia","monumento","attrazione")),
    PANORAMA("Panorami", setOf("belvedere","vetta","cascata")),
    RECOMMENDED("Consigliati", setOf("belvedere","cascata","castello","archeologia","rovine","riserva","lago","museo","attrazione","terme_naturali"))
}
enum class SmartStopWhen(val label: String) {
    SOON("Appena possibile"), TIME("Tra minuti"), DISTANCE("Tra km"), HALF("A metà percorso"), LOCATION("Località")
}
/** Centre obtained only from a unique offline locality. */
data class StopAnchor(val name: String, val latitude: Double, val longitude: Double) {
    val point get() = latitude to longitude
    init { require(name.isNotBlank() && SmartStopRoute.valid(point)) }
    fun waypoint() = PlaceSearchResult(name, "Centro località", "Photon", latitude, longitude)
    fun contains(p: Pair<Double,Double>, radiusKm: Int = 5) =
        SmartStopRoute.valid(p) && SmartStopRoute.metres(point,p) <= radiusKm * 1000.0
}

data class SmartStopRequest(
    val kind: SmartStopKind = SmartStopKind.COFFEE,
    val timing: SmartStopWhen = SmartStopWhen.TIME,
    val value: Int = 45,
    val maxExtraMinutes: Int = 10,
    val maxExtraKm: Int = 10,
    val anchor: StopAnchor? = null,
    val radiusKm: Int = 4,
    val fixedMinutes: Boolean = false,
    val fixedKm: Boolean = false
) {
    fun validate() {
        require(radiusKm in 1..20)
        require((timing == SmartStopWhen.LOCATION) == (anchor != null))
        require(anchor == null || value == 0)
        require(maxExtraMinutes in 1..60 && maxExtraKm in 1..50) { "Limiti di deviazione non validi" }
        require(timing != SmartStopWhen.TIME || value in 1..600) { "Tempo non valido" }
        require(timing != SmartStopWhen.DISTANCE || value in 1..500) { "Distanza non valida" }
    }
}

data class SmartStopCandidate(
    val place: PlaceSearchResult,
    val insertAt: Int,
    val arrivalDistanceM: Long,
    val arrivalSeconds: Long,
    val extraDistanceM: Long,
    val extraSeconds: Long,
    val routePoints: List<Pair<Double, Double>> = emptyList()
)
data class SmartStopResult(
    val candidates: List<SmartStopCandidate>,
    val tested: Int,
    val discovered: Int,
    val baselineDistanceM: Long,
    val baselineSeconds: Long,
    val baselinePoints: List<Pair<Double, Double>> = emptyList(),
    val centreOnly: SmartStopCandidate? = null,
    val radiusKm: Int? = null
)
data class SmartStopUiState(
    val loading: Boolean = false,
    val result: SmartStopResult? = null,
    val error: String? = null,
    val request: SmartStopRequest? = null
)

/** Road-only reference from a validated Valhalla response. No guessed
 * connectors or nearest waypoint on a self-intersecting route. */
internal class SmartStopRoute(
    val points: List<Pair<Double, Double>>,
    val legs: List<Leg>,
    val distanceM: Long,
    val seconds: Long,
    private val timing: ValhallaTurnGuidance.Plan? = null
) {
    data class Leg(val endIndex: Int, val distanceM: Long, val seconds: Long)
    val chainage = DoubleArray(points.size)
    init {
        require(points.size >= 2 && distanceM > 0 && seconds > 0 && legs.isNotEmpty())
        require(points.all { valid(it) })
        require(legs.last().endIndex == points.lastIndex &&
            legs.all { it.endIndex in 1..points.lastIndex && it.distanceM >= 0 && it.seconds >= 0 } &&
            legs.zipWithNext().all { (a,b) -> a.endIndex < b.endIndex })
        for (i in 1 until points.size) chainage[i] = chainage[i-1] + metres(points[i-1], points[i])
        require(chainage.last().isFinite() && chainage.last() > 0.0)
    }
    val shapeM: Double get() = chainage.last()
    fun legAt(m: Double): Int = legs.indexOfFirst { chainage[it.endIndex] >= m }.let {
        if (it < 0) legs.lastIndex else it
    }
    private fun metric(m: Double, value: (Leg) -> Long, total: Long): Double {
        val i = legAt(m)
        val begin = if (i == 0) 0.0 else chainage[legs[i-1].endIndex]
        val end = chainage[legs[i].endIndex]
        val fraction = if (end > begin) ((m-begin)/(end-begin)).coerceIn(0.0,1.0) else 0.0
        val sum = legs.sumOf(value)
        if (sum <= 0) return total * (m / shapeM).coerceIn(0.0,1.0)
        return (legs.take(i).sumOf(value) + value(legs[i])*fraction)*total/sum
    }
    fun distanceAt(m: Double): Double = metric(m, { it.distanceM }, distanceM)
    fun timeAt(m: Double): Double = timing?.remainingDurationS(
        (timing.totalShapeMeters * (1.0-m/shapeM).coerceIn(0.0,1.0)).roundToLong()
    )?.let { (seconds-it).coerceIn(0,seconds).toDouble() } ?: metric(m, { it.seconds }, seconds)

    fun shapeAt(value: Double, measure: (Double) -> Double): Double {
        var low=0.0; var high=shapeM
        repeat(30) {
            val mid=(low+high)/2
            if (measure(mid)<value) low=mid else high=mid
        }
        return (low+high)/2
    }
    fun pointAt(m: Double): Pair<Double,Double> {
        val pos=m.coerceIn(0.0,shapeM)
        var i=chainage.binarySearch(pos)
        if(i>=0) return points[i]
        i=(-i-1).coerceIn(1,points.lastIndex)
        val a=points[i-1]; val b=points[i]
        val f=((pos-chainage[i-1])/(chainage[i]-chainage[i-1])).coerceIn(0.0,1.0)
        return a.first+(b.first-a.first)*f to a.second+(b.second-a.second)*f
    }

    /** Search only the requested forward chainage band. Ties at a repeated
     * road prefer the requested position (or earliest for SOON). */
    fun project(point: Pair<Double,Double>, lo: Double, hi: Double, target: Double): Pair<Double,Double>? {
        val scale=111195.0*cos(Math.toRadians(point.first)).coerceAtLeast(0.02)
        var best: Pair<Double,Double>?=null
        val startAt = chainage.binarySearch(lo).let { if (it >= 0) it else -it-1 }
        for(i in max(1,startAt)..points.lastIndex) {
            val start=chainage[i-1]; val end=chainage[i]
            if(end<lo) continue
            if(start>hi) break
            if(end<=start) continue
            val a=points[i-1];val b=points[i]
            // This release supports local/regional routes, not date-line crossings.
            if(abs(b.second-a.second)>180) continue
            val ax=(a.second-point.second)*scale;val ay=(a.first-point.first)*111195.0
            val dx=(b.second-a.second)*scale;val dy=(b.first-a.first)*111195.0
            val sq=dx*dx+dy*dy
            if(sq<=0) continue
            val t=(-(ax*dx+ay*dy)/sq).coerceIn(
                ((lo-start)/(end-start)).coerceIn(0.0,1.0),
                ((hi-start)/(end-start)).coerceIn(0.0,1.0))
            val m=start+t*(end-start)
            val cross=hypot(ax+t*dx,ay+t*dy)
            val old=best
            if(old==null || cross<old.second-1.0 ||
                (abs(cross-old.second)<=1.0 && abs(m-target)<abs(old.first-target)))
                best=m to cross
        }
        return best
    }

    companion object {
        fun valid(p: Pair<Double,Double>)=p.first.isFinite() && p.second.isFinite() &&
            p.first in -90.0..90.0 && p.second in -180.0..180.0
        fun metres(a: Pair<Double,Double>, b: Pair<Double,Double>): Double =
            OfflinePoiCategorySearch.haversineMeters(a.first,a.second,b.first,b.second)
        fun fromJson(route: JSONObject, expectedLegs: Int): SmartStopRoute {
            val raw=route.getJSONArray("geometry_gcj02")
            val points=(0 until raw.length()).map {
                val p=raw.getJSONObject(it)
                p.getDouble("latitude_deg") to p.getDouble("longitude_deg")
            }
            val summaries=route.getJSONArray("leg_summaries")
            require(summaries.length()==expectedLegs) { "Tratte Valhalla incomplete" }
            val legs=(0 until summaries.length()).map {
                val l=summaries.getJSONObject(it)
                Leg(l.getInt("end_point_index"),l.getLong("distance_m"),l.getLong("duration_s"))
            }
            return SmartStopRoute(points,legs,route.getLong("total_distance_m"),
                route.getLong("estimated_duration_s"),ValhallaTurnGuidance.fromRoute(route))
        }
    }
}

/** Bounded shortlist, then full offline routes with ordered breaks. The
 * baseline is recomputed with the same origin/preferences/stops, so delta
 * measures the whole revised route, not a straight-line or guaranteed same-road detour. */
internal object SmartStopPlanner {
    const val MAX_ROUTE_TESTS=8
    const val TOTAL_TESTS=16
    private const val QUERY_RADIUS_KM=4
    private data class Shortlist(val place: PlaceSearchResult,val m: Double,val cross: Double,val score: Double)

    // Choose the insertion leg once. Both alternatives replace the same slot,
    // preserving the order of every existing waypoint.
    private suspend fun named(
        request: SmartStopRequest, destination: PlaceSearchResult, pending: List<PlaceSearchResult>,
        route: suspend (List<PlaceSearchResult>) -> SmartStopRoute,
        expanded: Boolean,
        lookup: suspend (SmartStopKind, Pair<Double,Double>, Int, SmartStopRoute) -> List<PlaceSearchResult>
    ): SmartStopResult {
        val centre = requireNotNull(request.anchor)
        val index = if (pending.isEmpty()) 0 else {
            val original = route(pending)
            require(original.legs.size == pending.size + 1)
            val projected = requireNotNull(original.project(centre.point,0.0,original.shapeM,0.0))
            original.legAt(projected.first)
        }
        fun withStop(place: PlaceSearchResult) = pending.toMutableList().apply { add(index,place) }
        val town = centre.waypoint()
        val via = route(withStop(town))
        require(via.legs.size == pending.size + 2 && SmartStopBudget.centreReached(via,index,centre)) {
            "Centro della località non raggiungibile su strada"
        }
        val tried = mutableListOf<PlaceSearchResult>()
        val seen = mutableSetOf<Pair<Double,Double>>()
        val found = mutableListOf<SmartStopCandidate>()
        val fixed = pending + destination
        for ((radius, cap) in listOf(1 to 3, 3 to 6, 5 to MAX_ROUTE_TESTS)) {
            currentCoroutineContext().ensureActive()
            val candidates = lookup(request.kind,centre.point,radius,via).take(60).filter { p ->
                val point = p.latitude to p.longitude
                !p.requiresRoadAccess && centre.contains(point,radius) &&
                    fixed.none { SmartStopRoute.metres(it.latitude to it.longitude,point) < 50 }
            }.sortedBy { SmartStopRoute.metres(centre.point,it.latitude to it.longitude) }
            for (p in candidates) {
                val point = p.latitude to p.longitude
                seen.add(point)
                if (tried.size >= cap || tried.any { SmartStopRoute.metres(it.latitude to it.longitude,point) < 35 }) continue
                currentCoroutineContext().ensureActive()
                tried.add(p)
                val alternative = try { route(withStop(p)) } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { continue }
                SmartStopBudget.evaluate(request,via,alternative,index,p)?.let(found::add)
            }
            if (found.isNotEmpty() && (!expanded || radius == 5)) {
                val ranked = found.sortedWith(compareBy<SmartStopCandidate> { it.extraSeconds }
                    .thenBy { it.extraDistanceM }.thenBy { it.place.name })
                return SmartStopResult(if(expanded) ranked else ranked.take(5),tried.size,seen.size,via.distanceM,via.seconds,
                    via.points,radiusKm=radius)
            }
        }
        val before = via.legs.take(index+1)
        val fallback = SmartStopCandidate(town,index,before.sumOf { it.distanceM },
            before.sumOf { it.seconds },0,0,via.points)
        return SmartStopResult(emptyList(),tried.size,seen.size,via.distanceM,via.seconds,via.points,
            centreOnly=fallback,radiusKm=5)
    }

    suspend fun search(
        request: SmartStopRequest,
        destination: PlaceSearchResult,
        pending: List<PlaceSearchResult>,
        route: suspend (List<PlaceSearchResult>) -> SmartStopRoute,
        lookup: suspend (SmartStopKind, Pair<Double,Double>, Int) -> List<PlaceSearchResult>
    ): SmartStopResult {
        return searchAlongRoute(request,destination,pending,route) { kind, centre, radius, _ ->
            lookup(kind,centre,radius)
        }
    }

    suspend fun searchAlongRoute(
        request: SmartStopRequest,
        destination: PlaceSearchResult,
        pending: List<PlaceSearchResult>,
        route: suspend (List<PlaceSearchResult>) -> SmartStopRoute,
        previous: List<PlaceSearchResult>? = null,
        corridor: (suspend (SmartStopRoute,Double,Double,Int) -> List<PlaceSearchResult>)? = null,
        lookup: suspend (SmartStopKind, Pair<Double,Double>, Int, SmartStopRoute) -> List<PlaceSearchResult>
    ): SmartStopResult {
        request.validate()
        require(pending.size < ValhallaRouteLocations.MAX_STOPS) { "Non ci sono posti liberi per nuove tappe" }
        val expanded = previous != null
        if (request.anchor != null) return named(request,destination,pending,route,expanded,lookup)
        val baseline=route(pending)
        require(baseline.legs.size==pending.size+1)
        val desired=when(request.timing) {
            SmartStopWhen.LOCATION -> error("Missing centre")
            SmartStopWhen.SOON -> 0.0
            SmartStopWhen.TIME -> request.value*60.0
            SmartStopWhen.DISTANCE -> request.value*1000.0
            SmartStopWhen.HALF -> baseline.distanceM/2.0
        }
        val measure: (Double)->Double = if(request.timing==SmartStopWhen.TIME) baseline::timeAt else baseline::distanceAt
        val total=if(request.timing==SmartStopWhen.TIME) baseline.seconds.toDouble()
            else baseline.distanceM.toDouble()
        require(desired<total || request.timing==SmartStopWhen.SOON) { "La sosta richiesta è oltre l'arrivo" }
        // Time requests use estimated driving time along maneuvers, not
        // uniform km/h. Search window +-25% with a 10min/8km floor.
        val tolerance=if(request.timing==SmartStopWhen.TIME) max(600.0,desired*0.25)
            else max(8000.0,desired*0.25)
        val lo=if(request.timing==SmartStopWhen.SOON) 0.0 else baseline.shapeAt(max(0.0,desired-tolerance),measure)
        val hi=baseline.shapeAt(min(total,if(request.timing==SmartStopWhen.SOON) 30000.0 else desired+tolerance),measure)
        val target=if(request.timing==SmartStopWhen.SOON) 0.0 else baseline.shapeAt(desired,measure)
        val found=mutableListOf<SmartStopCandidate>()
        val crossByPlace=mutableMapOf<PlaceSearchResult,Double>()
        val tried=mutableSetOf<PlaceSearchResult>()
        val places=linkedMapOf<Pair<Double,Double>,PlaceSearchResult>()
        val fixed=pending+destination
        for (radius in listOf(min(QUERY_RADIUS_KM,request.radiusKm),request.radiusKm).distinct()) {
            currentCoroutineContext().ensureActive()
            val rows = if (corridor != null) corridor(baseline,lo,hi,radius) else {
                // Point-provider adapter. The SQLite implementation uses complete segment envelopes.
                val count = max(1,ceil((hi-lo)/(radius*1000.0)).toInt())
                val centers = (0..count).map { lo+(hi-lo)*it/count } + target
                centers.distinct().flatMap { m ->
                    currentCoroutineContext().ensureActive()
                    lookup(request.kind,baseline.pointAt(m),radius,baseline)
                }
            }
            for(p in rows) {
                val point=p.latitude to p.longitude
                if(!SmartStopRoute.valid(point) || p.requiresRoadAccess) continue
                if(fixed.any { SmartStopRoute.metres(it.latitude to it.longitude,point)<50 }) continue
                places.putIfAbsent(point,p)
            }
            val shortlist=places.values.mapNotNull { p ->
                currentCoroutineContext().ensureActive()
                val (m,cross)=baseline.project(p.latitude to p.longitude,lo,hi,target) ?: return@mapNotNull null
                if(p in tried || cross>radius*1000) return@mapNotNull null
                val position=abs(measure(m)-desired)/max(tolerance,1.0)
                Shortlist(p,m,cross,position+cross/4000.0)
            }.sortedWith(compareBy<Shortlist> { it.score }.thenBy { it.place.name })
            val limit = min(MAX_ROUTE_TESTS, TOTAL_TESTS-tried.size)
            val candidates = mutableListOf<Shortlist>()
            fun takeDistinct(rows: List<Shortlist>, cap: Int) {
                for (row in rows) {
                    if (candidates.size>=cap) break
                    val point=row.place.latitude to row.place.longitude
                    if (tried.any { SmartStopRoute.metres(it.latitude to it.longitude,point)<35 } ||
                        candidates.any { SmartStopRoute.metres(it.place.latitude to it.place.longitude,point)<35 }) continue
                    candidates.add(row)
                }
            }
            if (expanded) {
                // Recheck previous winners against the fresh reference. Reserve room for new alternatives.
                takeDistinct(shortlist.filter { row -> previous.orEmpty().any {
                    it.latitude == row.place.latitude && it.longitude == row.place.longitude
                } },limit)
                if (radius>QUERY_RADIUS_KM)
                    takeDistinct(shortlist.filter { it.cross>QUERY_RADIUS_KM*1000 },min(limit,candidates.size+3))
            }
            takeDistinct(SmartStopPriority.shortlist(shortlist,limit) { it.cross },limit)
            takeDistinct(shortlist,limit)
            crossByPlace.putAll(candidates.associate { it.place to it.cross })
            for(candidate in candidates) {
                currentCoroutineContext().ensureActive()
                val index=baseline.legAt(candidate.m)
                val stops=pending.toMutableList().apply { add(index,candidate.place) }
                tried.add(candidate.place)
                val alternative=try { route(stops) } catch(e: CancellationException) { throw e }
                    catch(_: Exception) { continue }
                if(alternative.legs.size!=stops.size+1) continue
                SmartStopBudget.evaluate(request, baseline, alternative, index, candidate.place)?.let(found::add)
            }
            if(tried.size>=TOTAL_TESTS || (found.isNotEmpty() && !expanded)) break
        }
        fun score(c: SmartStopCandidate): Double {
            val position=when(request.timing) {
                SmartStopWhen.LOCATION -> 0.0
                SmartStopWhen.SOON -> c.arrivalSeconds/600.0
                SmartStopWhen.TIME -> abs(c.arrivalSeconds-desired)/max(tolerance,1.0)
                else -> abs(c.arrivalDistanceM-desired)/max(tolerance,1.0)
            }
            return position + max(0L,c.extraSeconds)/ (request.maxExtraMinutes*60.0) +
                max(0L,c.extraDistanceM)/(request.maxExtraKm*1000.0)
        }
        return SmartStopResult(found.sortedWith(compareBy<SmartStopCandidate>{ SmartStopPriority.tier(crossByPlace[it.place] ?: Double.POSITIVE_INFINITY) }.thenBy {score(it)}
            .thenBy {it.extraSeconds}.thenBy {it.place.name}).take(if(expanded) TOTAL_TESTS else 5),tried.size,places.size,
            baseline.distanceM,baseline.seconds,baseline.points)
    }
}

