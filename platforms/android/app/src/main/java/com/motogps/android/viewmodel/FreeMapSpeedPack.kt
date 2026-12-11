package com.motogps.android.viewmodel

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.map.MapRoadSegment
import org.json.JSONObject
import kotlin.math.*

/** Bounded free-map corridor, not an itinerary. Never join by proximity or
 * choose between plausible forward branches. Verify shared-node joins in Valhalla. */
internal class FreeMapSpeedPack {
    data class Result(val markers: List<LocalMapMarker> = emptyList(),
                      val distanceM: Int? = null,
                      val diagnostic: String = "",
                      val legs: List<Leg> = emptyList(),
                      val alerts: List<Active> = emptyList(),
                      val spotDiagnostics: List<String> = emptyList(),
                      val corridorDiagnostic: String = "")
    data class Leg(val a: GeoPointE6,val b: GeoPointE6,val start: Double,
                   val length: Double,val bearing: Double)
    data class Active(val index: Int,val label: String,val ahead: Double)
    private data class Step(val road: MapRoadSegment,val edge: Int,val forward: Boolean) {
        val a get()=road.points[if(forward) edge else edge+1]
        val b get()=road.points[if(forward) edge+1 else edge]
        val way get()=road.osmWayId ?: 0L
        val fromNode get()=road.nodeIds.getOrNull(if(forward) edge else edge+1)
        val toNode get()=road.nodeIds.getOrNull(if(forward) edge+1 else edge)
        fun key()=Triple(way,a,b)
    }
    private data class Corridor(val steps: List<Step>,val legs: List<Leg>,
                                val diagnostic: String = "")
    private data class Projection(val cross: Double,val fraction: Double)
    private data class Hit(val road: MapRoadSegment,val edge: Int,val cross: Double,
                           val fraction: Double,val bearing: Double)
    private data class Candidate(val raw: SpeedPackRouteMatcher.Evidence,
                                 val point: GeoPointE6,val ahead: Double?)
    private val verified=object: LinkedHashMap<Pair<List<Long>,List<GeoPointE6>>,Boolean>(32,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<List<Long>,List<GeoPointE6>>,Boolean>?): Boolean =
            size>128
    }
    // Session-local labels preserve the log's no-coordinates/no-road-names policy.
    private val labels=object: LinkedHashMap<String,String>(32,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,String>?): Boolean = size>512
    }
    private var serial=0L
    private fun label(prefix: String,key: String)=labels.getOrPut("$prefix:$key") { "$prefix${++serial}" }
    private fun key(record: SpeedPackRouteMatcher.Evidence)=record.source to record.id
    private fun cameraLabel(record: SpeedPackRouteMatcher.Evidence)=label("c","${record.source}:${record.id}")
    private fun wayLabel(way: Long?)=way?.takeIf { it>0 }?.let { label("w",it.toString()) } ?: "-"
    private var previousActive=emptySet<Pair<String,String>>()
    private var previousProven=emptyList<Triple<Long,GeoPointE6,GeoPointE6>>()
    private fun directedKey(hit: Hit,heading: Double)=
        Step(hit.road,hit.edge,angle(hit.bearing,heading)<=90.0).key()
    private var lastStrongFix=0L
    private var lastStrongHeading=Double.NaN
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
                      roads: List<MapRoadSegment>,accuracy: Double,fixMs: Long): Hit? {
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
        val competitors=aligned.filter { it.road.osmWayId!=way &&
            it.cross<=best.cross+maxOf(6.0,accuracy*0.6) }
        val index=previousProven.indexOf(directedKey(best,heading))
        // Two adjacent, already graph-verified legs at a way boundary are
        // one corridor, not two competing parallel roads. Any additional
        // unverified competitor remains ambiguous.
        val knownSeam=index>=0 && previousActive.isNotEmpty() &&
            fixMs-lastFix in 0L..3000L && competitors.isNotEmpty() &&
            competitors.all {
                val j=previousProven.indexOf(directedKey(it,heading))
                j>=0 && abs(j-index)==1
            }
        val other=competitors.minByOrNull { it.cross }
        if(other!=null && !knownSeam) {
            // Hold only a previously active camera on the still-best road,
            // for at most 1.8 s after an unambiguous fix. No new acquisition.
            if(way!=lastWay || consistent<2 || previousActive.isEmpty() ||
                fixMs-lastStrongFix !in 0L..1800L || !lastStrongHeading.isFinite() ||
                angle(heading,lastStrongHeading)>25.0 || best.cross>minOf(8.0,accuracy+3.0) ||
                other.cross<best.cross+2.0) return null
            riderReason="held"
            return best
        }
        riderReason="matched"
        lastStrongFix=fixMs
        lastStrongHeading=heading
        return best
    }
    private fun bearing(a: GeoPointE6,b: GeoPointE6): Double {
        val q=p(a);val r=p(b)
        return (Math.toDegrees(atan2((r.lon-q.lon)*cos(Math.toRadians(q.lat)),r.lat-q.lat))+360)%360
    }
    private fun project(q: SpeedPackRouteMatcher.Point,a: GeoPointE6,b: GeoPointE6): Projection? {
        val x=p(a);val y=p(b);val sx=111195.0*cos(Math.toRadians(q.lat))
        val ax=(x.lon-q.lon)*sx;val ay=(x.lat-q.lat)*111195.0
        val dx=(y.lon-x.lon)*sx;val dy=(y.lat-x.lat)*111195.0
        val sq=dx*dx+dy*dy
        if(sq<0.25) return null
        val f=(-(ax*dx+ay*dy)/sq).coerceIn(0.0,1.0)
        return Projection(hypot(ax+f*dx,ay+f*dy),f)
    }
    private fun corridor(hit: Hit,forward: Boolean,roads: List<MapRoadSegment>,
                         check: ()->Unit): Corridor {
        val incident=HashMap<Long,MutableList<Step>>()
        for(road in roads) {
            check()
            if(road.nodeIds.size!=road.points.size) continue
            for(i in 0 until road.points.lastIndex) for(f in listOf(true,false)) {
                val step=Step(road,i,f);val node=step.fromNode ?: continue
                if(node>0) incident.getOrPut(node){ mutableListOf() }.add(step)
            }
        }
        var step=Step(hit.road,hit.edge,forward)
        var start= -distance(p(step.a),p(step.b))*(if(forward) hit.fraction else 1-hit.fraction)
        val steps=ArrayList<Step>();val legs=ArrayList<Leg>()
        val visited=hashSetOf(step.a)
        var stop="edge_cap"
        var joins=0
        var curvedJoins=0
        var options=0
        var minAngle=-1
        var nextWayIds=emptyList<Long>()
        while(steps.size<128 && start<550.0) {
            check()
            options=0
            minAngle=-1
            nextWayIds=emptyList()
            val length=distance(p(step.a),p(step.b))
            if(length<0.5) { stop="short_edge";break }
            if(!visited.add(step.b)) { stop="loop";break }
            val direction=bearing(step.a,step.b)
            steps.add(step);legs.add(Leg(step.a,step.b,start,length,direction))
            start+=length
            if(start>=550.0) { stop="range";break }
            val nextIndex=step.edge+(if(step.forward) 1 else -1)
            val internal=if(nextIndex in 0 until step.road.points.lastIndex)
                Step(step.road,nextIndex,step.forward) else null
            val node=step.toNode?.takeIf { it>0 }
            val connected=node?.let { incident[it] }.orEmpty()
                .filter { it.b!=step.a && it.key()!=internal?.key() }.distinctBy { it.key() }
            val external=connected.filter { it.a==step.b }
            val aligned=external.filter { angle(bearing(it.a,it.b),direction)<=35.0 }
            options=external.size
            minAngle=external.minOfOrNull { angle(bearing(it.a,it.b),direction) }?.roundToInt() ?: -1
            nextWayIds=external.map { it.way }.distinct().take(6)
            val next=if(internal!=null) {
                if(aligned.isNotEmpty()) { stop="internal_fork";break }
                internal
            } else {
                if(node==null) { stop="no_node";break }
                if(connected.isEmpty()) { stop="no_connection";break }
                if(connected.size!=external.size) { stop="node_coordinate_mismatch";break }
                if(aligned.size>1) { stop="forward_fork";break }
                val continuation=if(aligned.size==1) aligned.single() else {
                    // A road split in a bend is not necessarily a turn.
                    // Extend past the former 35-degree cut only at a degree-2
                    // node, with the same road class and no other outgoing
                    // edge (even a side branch). The existing ordered
                    // Valhalla join verification still applies.
                    if(external.size!=1) { stop="curved_fork";break }
                    val candidate=external.single()
                    if(candidate.road.roadClass!=step.road.roadClass) {
                        stop="curve_class";break
                    }
                    if(angle(bearing(candidate.a,candidate.b),direction)>70.0) {
                        stop="curve_angle";break
                    }
                    candidate
                }
                if(step.road.junctionKind!=0 || continuation.road.junctionKind!=0) {
                    stop="roundabout";break
                }
                if(continuation.way<=0) { stop="no_way";break }
                if((step.road.layer ?: 0)!=(continuation.road.layer ?: 0)) {
                    stop="layer";break
                }
                joins++
                if(aligned.isEmpty()) curvedJoins++
                continuation
            }
            step=next
        }
        val endWay=steps.lastOrNull()?.way
        val nextWays=nextWayIds.joinToString(",") { wayLabel(it) }
        return Corridor(steps,legs,"stop=$stop end_way=${wayLabel(endWay)} " +
            "reach_m=${start.coerceIn(0.0,550.0).roundToInt()} legs=${steps.size} joins=$joins " +
            "curve_joins=$curvedJoins options=$options min_angle=$minAngle next=$nextWays")
    }

    /** Reproject a cached positive result on the latest real GPS fix. */
    fun displayAt(result: Result,center: SpeedPackRouteMatcher.Point,heading: Double,
                  accuracy: Double): Result {
        if(result.alerts.isEmpty()) return result
        val hits=if(accuracy.isFinite() && accuracy in 0.0..20.0 && heading.isFinite())
            result.legs.mapNotNull { leg ->
                val projection=project(center,leg.a,leg.b) ?: return@mapNotNull null
                val along=leg.start+projection.fraction*leg.length
                if(along !in -10.0..65.0 || projection.cross>minOf(15.0,accuracy+5.0) ||
                    angle(leg.bearing,heading)>35.0) null else projection.cross to along
            } else emptyList()
        val best=hits.minByOrNull { it.first }
        val progress=best?.takeUnless { b ->
            hits.any { it.first<=b.first+2.0 && abs(it.second-b.second)>15.0 }
        }?.second
        val active=if(progress==null) emptyList() else result.alerts.mapNotNull {
            val remaining=it.ahead-progress
            if(remaining>0 && remaining<=550.0) it.copy(ahead=remaining) else null
        }
        val indices=active.map { it.index }.toSet()
        return result.copy(markers=result.markers.mapIndexed { i,m ->
            if(m.kind==LocalMarkerKind.CAMERA_ACTIVE && i !in indices)
                m.copy(kind=LocalMarkerKind.CAMERA_CONTEXT) else m
        },distanceM=active.minOfOrNull { it.ahead }?.roundToInt()?.coerceAtLeast(1),alerts=active)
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
            rider(center,heading,roads,accuracy,fixMs) else null
        val way=hit?.road?.osmWayId
        val provenContinuation=hit!=null && heading!=null && previousActive.isNotEmpty() &&
            directedKey(hit,heading) in previousProven
        if(fixMs!=lastFix) {
            consistent=if(way!=null && (way==lastWay || provenContinuation) && fixMs-lastFix in 1L..3000L)
                consistent+1 else if(way!=null) 1 else 0
            lastWay=way
            lastFix=fixMs
        } else if(way!=lastWay) {
            consistent=0
            lastWay=null
        }
        val canActivate=hit!=null && way!=null && consistent>=2
        val forward=hit!=null && heading!=null && angle(hit.bearing,heading)<=90.0
        val path=if(canActivate) corridor(hit,forward,roads,check)
            else Corridor(emptyList(),emptyList())
        val ways=path.steps.map { it.way }.toSet()
        var traceBudget=4
        var exactCalls=0
        var snapCalls=0
        var evidenceCount=0
        var aheadCount=0
        var verifiedCount=0
        var graphRejected=0
        fun confirmed(points: List<GeoPointE6>,expected: List<Long>): Boolean {
            val key=expected to points
            if(verified[key]==true) return true
            if(traceBudget<=0) return false
            val input=points.map(::p)
            val lengths=input.zipWithNext().map { (x,y) -> distance(x,y) }
            if(lengths.any { it<1.0 } || lengths.sum()>400.0) return false
            check()
            traceBudget--;exactCalls++
            val response=trace(input)
            val exact=response?.let { SpeedPackWayVerifier.segmentWays(input,it) }
            if(exact!=null) {
                val ok=exact.toList()==expected && SpeedPackWayVerifier.italianWindow(response)
                if(ok) verified[key]=true else graphRejected++
                return ok
            }
            if(response?.optJSONArray("admins")?.let { admins ->
                (0 until admins.length()).any {
                    admins.optJSONObject(it)?.optString("country_code","")?.let { c -> c.isNotEmpty() && c!="IT" }==true
                }
            }==true) { graphRejected++;return false }
            if(snapTrace==null || traceBudget<=0) return false
            traceBudget--;snapCalls++
            val ok=snapTrace(input)?.let {
                if(expected.size==1) SpeedPackWayVerifier.snappedSegmentWay(input,it,expected.single())
                else SpeedPackWayVerifier.snappedTransition(input,it,expected[0],expected[1])
            }==true
            if(ok) verified[key]=true else graphRejected++
            return ok
        }
        fun confirmedStep(step: Step)=confirmed(step.road.points.subList(step.edge,step.edge+2).toList(),
            listOf(step.way))
        val spotDiagnostics=ArrayList<String>()
        var provenThrough=-1
        val candidates=raw.map { record ->
            check()
            var marker=geo(record.originalPoint)
            var ahead: Double?=null
            val allEvidence=data.evidenceForRecord(record)
            val evidence=allEvidence.filter {
                it.way in ways && !it.grade && it.sourceOffsetMeters?.let { d -> d in 0.0..15.0 }==true &&
                    it.directionState!="legacy_conflict"
            }
            var reason=if(!canActivate) riderReason else if(evidence.isEmpty()) "no_corridor_evidence" else "not_ahead"
            if(canActivate && path.steps.isNotEmpty() && (riderReason!="held" || key(record) in previousActive)) {
                evidenceCount+=evidence.size
                // Facing direction of the camera is deliberately not an exclusion.
                for(e in evidence) {
                    val projections=path.steps.indices.mapNotNull { i ->
                        val step=path.steps[i]
                        if(step.way!=e.way) null else project(e.point,step.a,step.b)?.let { i to it }
                    }
                    val best=projections.minByOrNull { it.second.cross } ?: continue
                    val i=best.first;val projection=best.second;val leg=path.legs[i]
                    val delta=leg.start+projection.fraction*leg.length
                    if(projection.cross>8.0 || delta<=0 || delta>550.0 ||
                        projections.any { (j,q) ->
                            q.cross<=projection.cross+1.0 &&
                                abs(path.legs[j].start+q.fraction*path.legs[j].length-delta)>15.0
                        }) continue
                    aheadCount++;reason="graph_pending"
                    val step=path.steps[i]
                    if(!confirmedStep(path.steps.first())) continue
                    if((0 until i).any { j ->
                        val x=path.steps[j];val y=path.steps[j+1]
                        x.road!=y.road && !confirmed(listOf(x.a,x.b,y.b),listOf(x.way,y.way))
                    } || !confirmedStep(step)) continue
                    verifiedCount++
                    provenThrough=maxOf(provenThrough,i)
                    marker=GeoPointE6((step.a.latitudeE6+(step.b.latitudeE6-step.a.latitudeE6)*projection.fraction).roundToInt(),
                        (step.a.longitudeE6+(step.b.longitudeE6-step.a.longitudeE6)*projection.fraction).roundToInt())
                    ahead=delta;reason="active";break
                }
            } else if(riderReason=="held") reason="hold_no_acquire"
            spotDiagnostics.add("id=${cameraLabel(record)} way=${wayLabel(way)} evidence=${allEvidence.size} " +
                "ew=${allEvidence.map { wayLabel(it.way) }.distinct().take(4).joinToString(",")} " +
                "state=$reason d_m=${ahead?.roundToInt() ?: -1}")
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
        previousActive=result.filter { it.ahead!=null }.map { key(it.raw) }.toSet()
        previousProven=if(previousActive.isEmpty()) emptyList()
            else path.steps.take(provenThrough+1).map { it.key() }
        val active=result.mapIndexedNotNull { i,c -> c.ahead?.let { Active(i,cameraLabel(c.raw),it) } }
        return Result(result.map { LocalMapMarker(it.point,
            if(it.ahead!=null) LocalMarkerKind.CAMERA_ACTIVE else LocalMarkerKind.CAMERA_CONTEXT) },
            active.minOfOrNull { it.ahead }?.roundToInt()?.coerceAtLeast(1),
            "reason=$riderReason fixes=$consistent roads=${roads.size} spots=${raw.size} evidence=$evidenceCount ahead=$aheadCount verified=$verifiedCount exact=$exactCalls snap=$snapCalls rejected=$graphRejected active=${active.size} way=${wayLabel(way)} corridor=${ways.size}",
            path.legs,active,spotDiagnostics.take(12),path.diagnostic)
    }
}
