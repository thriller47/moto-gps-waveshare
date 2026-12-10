package com.motogps.android.viewmodel

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.map.MapRoadSegment
import org.json.JSONObject
import kotlin.math.*

/** Local matching only; never infer a path through a junction or tile gap.
 * An active warning requires a confident rider match and a camera ahead
 * on the same ordered way fragment, verified with Italian graph evidence. */
internal class FreeMapSpeedPack {
    data class Result(val markers: List<LocalMapMarker> = emptyList(),
                      val distanceM: Int? = null,
                      val diagnostic: String = "")
    private data class Hit(val road: MapRoadSegment,val edge: Int,val cross: Double,
                           val fraction: Double,val bearing: Double)
    private data class Candidate(val raw: SpeedPackRouteMatcher.Evidence,
                                 val point: GeoPointE6,val ahead: Double?)
    private val verified=object: LinkedHashMap<Pair<Long,List<GeoPointE6>>,Boolean>(32,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Long,List<GeoPointE6>>,Boolean>?): Boolean =
            size>96
    }
    private var lastWay: Long?=null
    private var lastFix=0L
    private var consistent=0
    private var riderReason="none"
    private fun p(g: GeoPointE6)=SpeedPackRouteMatcher.Point(g.latitudeE6/1e6,g.longitudeE6/1e6)
    private fun geo(p: SpeedPackRouteMatcher.Point)=GeoPointE6(
        (p.lat*1e6).roundToInt(),(p.lon*1e6).roundToInt())
    private fun distance(a: SpeedPackRouteMatcher.Point,b: SpeedPackRouteMatcher.Point)=
        hypot((b.lat-a.lat)*111195.0,(b.lon-a.lon)*111195.0*cos(Math.toRadians((a.lat+b.lat)/2)))
    private fun angle(a: Double,b: Double)=abs(((a-b+540.0)%360.0)-180.0)
    private fun nearest(q: SpeedPackRouteMatcher.Point,road: MapRoadSegment): Hit? {
        var best: Hit?=null
        val sx=111195.0*cos(Math.toRadians(q.lat))
        for(i in 0 until road.points.lastIndex) {
            val a=p(road.points[i]);val b=p(road.points[i+1])
            val ax=(a.lon-q.lon)*sx;val ay=(a.lat-q.lat)*111195.0
            val dx=(b.lon-a.lon)*sx;val dy=(b.lat-a.lat)*111195.0
            val sq=dx*dx+dy*dy
            if(sq<0.25) continue
            val t=(-(ax*dx+ay*dy)/sq).coerceIn(0.0,1.0)
            val h=Hit(road,i,hypot(ax+t*dx,ay+t*dy),t,
                (Math.toDegrees(atan2(dx,dy))+360)%360)
            if(best==null || h.cross<best.cross) best=h
        }
        return best
    }
    private fun rider(q: SpeedPackRouteMatcher.Point,heading: Double,
                      roads: List<MapRoadSegment>,accuracy: Double): Hit? {
        riderReason="accuracy"
        if(!heading.isFinite() || !accuracy.isFinite() || accuracy !in 0.0..20.0) return null
        val candidates=roads.asSequence().filter {
            q.lat*1e6 in (it.minLatE6-300.0)..(it.maxLatE6+300.0) &&
            q.lon*1e6 in (it.minLonE6-500.0)..(it.maxLonE6+500.0)
        }.mapNotNull { nearest(q,it) }.filter { it.cross<=25.0 }.toList()
        // A crossing perpendicular road is not a competing travel axis.
        // Parallel/overlapping candidates still fail closed.
        val aligned=candidates.filter { minOf(angle(it.bearing,heading),
            180-angle(it.bearing,heading))<=35.0 }
        riderReason="no_aligned_road"
        val best=aligned.minByOrNull { it.cross } ?: return null
        riderReason="no_way"
        val way=best.road.osmWayId ?: return null
        if(way<=0) return null
        riderReason="cross_track"
        if(best.cross>minOf(15.0,accuracy+5.0)) return null
        riderReason="ambiguous"
        if(aligned.any { it.road.osmWayId!=way &&
            it.cross<=best.cross+maxOf(6.0,accuracy*0.6) }) return null
        riderReason="matched"
        return best
    }
    private fun chainage(hit: Hit): Double {
        val road=hit.road.points
        var total=0.0
        for(i in 0 until hit.edge) total+=distance(p(road[i]),p(road[i+1]))
        return total+hit.fraction*distance(p(road[hit.edge]),p(road[hit.edge+1]))
    }
    fun evaluate(data: SpeedPackLocalData,center: SpeedPackRouteMatcher.Point,
                 roads: List<MapRoadSegment>,heading: Double?,speedMs: Double,accuracy: Double,
                 fixMs: Long,alertsEnabled: Boolean,check: ()->Unit,
                 snapTrace: ((List<SpeedPackRouteMatcher.Point>)->JSONObject?)? = null,
                 trace: (List<SpeedPackRouteMatcher.Point>)->JSONObject?): Result {
        val raw=data.nearby(center,1500.0)
        riderReason=when {
            !alertsEnabled -> "disabled"
            heading==null -> "no_course"
            speedMs<3.0 -> "slow"
            raw.isEmpty() -> "no_cameras"
            else -> "no_road"
        }
        val hit=if(alertsEnabled && heading!=null && speedMs>=3.0 && raw.isNotEmpty())
            rider(center,heading,roads,accuracy) else null
        val way=hit?.road?.osmWayId
        if(fixMs!=lastFix) {
            consistent=if(way!=null && way==lastWay && fixMs-lastFix in 1L..3000L)
                consistent+1 else if(way!=null) 1 else 0
            lastWay=way
            lastFix=fixMs
        } else if(way!=lastWay) {
            consistent=0
            lastWay=null
        }
        val canActivate=hit!=null && way!=null && consistent>=2
        val riderProgress=if(hit!=null) chainage(hit) else 0.0
        val forward=hit!=null && heading!=null && angle(hit.bearing,heading)<=90.0
        var traceBudget=4
        var exactCalls=0
        var snapCalls=0
        var evidenceCount=0
        var aheadCount=0
        var verifiedCount=0
        var graphRejected=0
        fun confirmed(h: Hit): Boolean {
            val id=h.road.osmWayId ?: return false
            val points=h.road.points.subList(h.edge,h.edge+2).toList()
            val key=id to points
            if(verified[key]==true) return true
            if(traceBudget<=0) return false
            val input=points.map(::p)
            if(distance(input[0],input[1]) !in 1.0..400.0) return false
            traceBudget--
            exactCalls++
            val response=trace(input)
            val exact=response?.let { SpeedPackWayVerifier.segmentWays(input,it)?.singleOrNull() }
            // Never override a different way or a known foreign country.
            if(exact!=null) {
                val ok=exact==id && response?.let { SpeedPackWayVerifier.italianWindow(it) }==true
                if(ok) verified[key]=true else graphRejected++
                return ok
            }
            if(response?.optJSONArray("admins")?.let { admins ->
                (0 until admins.length()).any {
                    admins.optJSONObject(it)?.optString("country_code","")?.let { c -> c.isNotEmpty() && c!="IT" }==true
                }
            }==true) { graphRejected++;return false }
            if(snapTrace==null || traceBudget<=0) { graphRejected++;return false }
            traceBudget--
            snapCalls++
            val snapped=snapTrace(input)
            val ok=snapped?.let { SpeedPackWayVerifier.snappedSegmentWay(input,it,id) }==true
            if(ok) verified[key]=true else graphRejected++
            return ok
        }
        val candidates=raw.map { record ->
            check()
            var marker=geo(record.originalPoint)
            var ahead: Double?=null
            if(canActivate && hit!=null && way!=null) {
                val evidence=data.evidenceForRecord(record).filter {
                    it.way==way && !it.grade && it.sourceOffsetMeters?.let { d -> d in 0.0..15.0 }==true &&
                        it.directionState!="legacy_conflict"
                }
                evidenceCount+=evidence.size
                // Camera facing direction is deliberately not an exclusion.
                for(e in evidence) {
                    val camera=nearest(e.point,hit.road) ?: continue
                    if(camera.cross>8.0) continue
                    val delta=(chainage(camera)-riderProgress)*(if(forward) 1 else -1)
                    if(delta !in 0.0..550.0) continue
                    aheadCount++
                    if(!confirmed(hit) || !confirmed(camera)) continue
                    verifiedCount++
                    val a=hit.road.points[camera.edge];val b=hit.road.points[camera.edge+1]
                    marker=GeoPointE6((a.latitudeE6+(b.latitudeE6-a.latitudeE6)*camera.fraction).roundToInt(),
                        (a.longitudeE6+(b.longitudeE6-a.longitudeE6)*camera.fraction).roundToInt())
                    ahead=delta
                    break
                }
            }
            Candidate(record,marker,ahead)
        }
        // Only existing reciprocal duplicate hints, never merge arbitrary
        // nearby cameras on parallel roads. Prefer an active representative.
        val used=HashSet<Pair<String,String>>()
        val byKey=candidates.associateBy { it.raw.source to it.raw.id }
        val byOsm=data.hints.groupBy { it.osmId }
        val byAtlas=data.hints.groupBy { it.atlasId }
        val result=ArrayList<Candidate>()
        for(c in candidates.sortedWith(compareBy<Candidate>{ it.ahead==null }.thenBy { it.ahead ?: Double.MAX_VALUE })) {
            if(!used.add(c.raw.source to c.raw.id)) continue
            val other=if(c.raw.source=="osm") byOsm[c.raw.id].orEmpty()
                .mapNotNull { byKey["mapatlas" to it.atlasId] }
                else byAtlas[c.raw.id].orEmpty().mapNotNull { byKey["osm" to it.osmId] }
            for(o in other) if(distance(c.raw.originalPoint,o.raw.originalPoint)<=20.0)
                used.add(o.raw.source to o.raw.id)
            result.add(c)
        }
        return Result(result.map { LocalMapMarker(it.point,
            if(it.ahead!=null) LocalMarkerKind.CAMERA_ACTIVE else LocalMarkerKind.CAMERA_CONTEXT) },
            result.mapNotNull { it.ahead }.minOrNull()?.roundToInt(),
            "reason=$riderReason fixes=$consistent roads=${roads.size} spots=${raw.size} evidence=$evidenceCount ahead=$aheadCount verified=$verifiedCount exact=$exactCalls snap=$snapCalls rejected=$graphRejected active=${result.count { it.ahead!=null }}")
    }
}
