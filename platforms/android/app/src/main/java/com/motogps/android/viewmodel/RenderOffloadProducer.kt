package com.motogps.android.viewmodel

import com.motogps.android.jni.*
import kotlin.math.*

/**
 * E1c candidate builder, deliberately not connected to the GATT sender.
 * Uses the existing bounded ESP route/road windows, not the Android full
 * viewport. One owner thread. No routing, GPS matching or alert selection.
 *
 * Coverage proof must come from the caller: MapScene.radiusM is a requested
 * selection radius, NOT proof of complete coverage. Until the integration
 * can establish parity, a generated candidate is for shadow tests only.
 */
internal class RenderOffloadProducer {
    data class Coverage(val center:GeoPointE6,val radiusM:Double)
    data class Input(
        val session:Long,val epoch:Long,
        val frame:LocalRenderFrame,
        val route:MotoBLERouteGeometry,
        val roads:MotoBLEMapScene,
        val alert:MotoBLESpeedAlert,
        val coverage:Coverage,
        val zoom:Double,
        val nowMs:Long,
        val maneuverZoomActive:Boolean?=null
    )
    sealed interface Output {
        data class Candidate(val scene:RenderScene?,val camera:RenderCamera,
            val alertPoint:GeoPointE6?,val fixElapsedMs:Long):Output
        data class Legacy(val reason:String):Output
    }
    private data class Basis(val origin:GeoPointE6) {
        private val metresPerDegree=PI*6371000.0/180.0
        private val eastScale=metresPerDegree*cos(Math.toRadians(origin.latitudeE6/1e6))
        fun metric(p:GeoPointE6):Pair<Double,Double>? {
            if(abs(p.latitudeE6.toLong())>85000000L || abs(p.longitudeE6.toLong())>180000000L) return null
            val dx=p.longitudeE6.toLong()-origin.longitudeE6
            // No implicit wrap: legacy windows crossing the antimeridian
            // require a separate, verified coordinate convention.
            if(abs(dx)>180000000L) return null
            return dx/1e6*eastScale to
                (origin.latitudeE6.toLong()-p.latitudeE6)/1e6*metresPerDegree
        }
        fun point(p:GeoPointE6):RenderPoint? {
            val (x,y)=metric(p) ?: return null
            val a=(x*8).roundToInt();val b=(y*8).roundToInt()
            return if(a in -32768..32767 && b in -32768..32767) RenderPoint(a,b) else null
        }
    }
    private data class Key(val token:Long,val generation:Long,
        val route:List<GeoPointE6>,val roads:List<MotoBLEMapRoadPolyline>,
        val markers:List<MotoBLEWaypointMarker>,val alert:GeoPointE6?,
        val coverage:Coverage,val shadow:Boolean)
    private var session=0L
    private var epoch=0L
    private var revision=0L
    private var serial=0L
    private var basis:Basis?=null
    private var key:Key?=null
    private var scene:RenderScene?=null
    private val codec=MotoBLEProtocolCodec()
    private fun invalidate(reason:String):Output.Legacy {
        // Keep counters in this epoch, so no rejected scene can be reused
        // with an earlier revision. Integration must reset on fallback.
        basis=null;key=null;scene=null
        return Output.Legacy(reason)
    }
    fun build(i:Input):Output = buildInternal(i,false)

    /** Test transport with nominal legacy geometry. Its envelope is a motion
     * bound, not a coverage proof. These candidates may only be compared to
     * the authoritative legacy frame in bit20; never autonomous live render. */
    fun buildShadow(i:Input):Output = buildInternal(i,true)

    private fun buildInternal(i:Input,shadow:Boolean):Output {
        val s=i.frame.snapshot
        if(i.session !in 1L..0xffffffffL || i.epoch !in 1L..0xffffffffL)
            return invalidate("identity")
        if(session!=i.session || epoch!=i.epoch) {
            session=i.session;epoch=i.epoch;revision=0;serial=0
            basis=null;key=null;scene=null
        }
        if(s.stateName!="navigating" || !s.hasFix || s.gnssStale || s.offRoute ||
            s.routeRequestInFlight || !s.hasDestination) return invalidate("navigation")
        val age=i.nowMs-i.frame.positionFixElapsedMs
        if(i.frame.positionFixElapsedMs<=0 || age !in 0L..1500L) return invalidate("fix_age")
        if(!i.zoom.isFinite() || i.zoom !in 1.0..4.0 ||
            s.headingCentiDegrees !in 0..35999) return invalidate("camera")
        if(s.routeToken==0L || s.routeGeneration==0L ||
            i.route.routeToken!=s.routeToken || i.route.routeGeneration!=s.routeGeneration ||
            i.route.coordinateSystem!=i.roads.coordinateSystem ||
            i.route.chunkCount!=1 || i.route.chunkIndex!=0 ||
            i.route.firstPointIndex!=0 || i.route.totalPointCount!=i.route.points.size)
            return invalidate("route_identity")
        // The moving route window must start on the accepted progress leg,
        // not an arbitrary nearest point. Require a real progress match.
        if (!shadow) {
        val progress=i.frame.matchedShapeProgressM
        if(progress==null || !progress.isFinite() || progress<0 || i.frame.fullRoute.size<2)
            return invalidate("progress")
        // Recreate the authoritative legacy window from the current fix:
        // no reuse of a stale traveled prefix. Markers are checked separately.
        val expected=RouteGeometryWindow.around(i.route.copy(points=i.frame.fullRoute),
            i.frame.origin.latitudeE6/1e6,i.frame.origin.longitudeE6/1e6,progress)
        if(expected.points!=i.route.points || expected.viewOrigin!=i.route.viewOrigin)
            return invalidate("route_window")
        // The legacy window uses nearest-point matching with a progress hint.
        // Confirm its start against ordered chainage independently, so a
        // repeated/parallel leg cannot silently reintroduce a traveled prefix.
        var left=progress
        var cut:GeoPointE6?=null
        for(n in 1 until i.frame.fullRoute.size) {
            val a=i.frame.fullRoute[n-1];val b=i.frame.fullRoute[n]
            val length=hypot((b.latitudeE6.toLong()-a.latitudeE6)/1e6*111195.0,
                (b.longitudeE6.toLong()-a.longitudeE6)/1e6*111195.0*
                    cos(Math.toRadians((a.latitudeE6.toLong()+b.latitudeE6)/2e6)))
            if(length<=0.0) continue
            if(left<length) {
                val t=left/length
                cut=GeoPointE6((a.latitudeE6+(b.latitudeE6.toLong()-a.latitudeE6)*t).roundToInt(),
                    (a.longitudeE6+(b.longitudeE6.toLong()-a.longitudeE6)*t).roundToInt())
                break
            }
            left-=length
        }
        // Exact E6 cut (within rounding of interpolation) is conservative:
        // no approximation of traveled geometry is authorized here.
        val start=i.route.points.firstOrNull()
        if(cut==null || start==null ||
            abs(start.latitudeE6.toLong()-cut.latitudeE6)>1 ||
            abs(start.longitudeE6.toLong()-cut.longitudeE6)>1)
            return invalidate("progress_cut")
        }
        if(i.route.points.size !in 2..24 || i.roads.roads.size>24 ||
            i.roads.roads.sumOf { it.points.size }>192 || i.roads.buildings.isNotEmpty())
            return invalidate("geometry_budget")
        if(!i.coverage.radiusM.isFinite() || i.coverage.radiusM !in 1.0..4000.0 ||
            i.coverage.center!=i.roads.viewOrigin) return invalidate("coverage")
        // Conservative square envelope: viewport corner at 1x, any heading,
        // plus 12px stroke margin and 80m motion reserve. This deliberately
        // rejects insufficient source coverage instead of claiming parity.
        val ppm=0.44*466.0/360.0
        val anchorY=196.0*466.0/360.0
        val viewportRadius=hypot(233.0,max(anchorY,466-anchorY))/ppm
        val half=if(shadow) minOf(120.0,i.coverage.radiusM/2.0)
            else (i.coverage.radiusM-viewportRadius-12.0/ppm-80.0)/sqrt(2.0)
        if(half<5.0) return invalidate("coverage_guard")
        val alert=i.alert.point
        if(alert!=null && (i.alert.routeToken!=s.routeToken ||
            i.alert.routeGeneration!=s.routeGeneration || i.alert.distanceM !in 0..550 ||
            i.frame.speedAlertDistanceM!=i.alert.distanceM ||
            i.frame.markers.none { it.kind==LocalMarkerKind.CAMERA_ACTIVE && it.point==alert }))
            return invalidate("alert_identity")
        if(alert==null && i.frame.markers.any { it.kind==LocalMarkerKind.CAMERA_ACTIVE })
            return invalidate("alert_identity")
        val newKey=Key(s.routeToken,s.routeGeneration,i.route.points.toList(),
            i.roads.roads.map { it.copy(points=it.points.toList()) },
            i.route.waypointMarkers.toList(),alert,i.coverage,shadow)
        var replacement:RenderScene?=null
        if(newKey!=key || scene==null || basis==null) {
            if(revision>=0xffffffffL) return invalidate("revision_wrap")
            val b=Basis(i.coverage.center)
            val limit=floor(half*8).toInt()
            if(limit !in 1..32767) return invalidate("coverage_bounds")
            fun points(list:List<GeoPointE6>):List<RenderPoint>? {
                val out=ArrayList<RenderPoint>(list.size)
                for(p in list) out.add(b.point(p) ?: return null)
                return out
            }
            val route=points(newKey.route) ?: return invalidate("coordinate_range")
            val roadPoints=ArrayList<RenderPoint>()
            val spans=ArrayList<RenderSpan>()
            for(road in newKey.roads) {
                val line=points(road.points) ?: return invalidate("coordinate_range")
                spans.add(RenderSpan(roadPoints.size,line.size,road.roadClass))
                roadPoints.addAll(line)
            }
            val markers=ArrayList<RenderWaypoint>()
            for(m in newKey.markers)
                markers.add(RenderWaypoint(m.index,b.point(m.point) ?: return invalidate("coordinate_range")))
            val alerts=if(alert==null) emptyList() else listOf(b.point(alert) ?: return invalidate("coordinate_range"))
            val candidate=RenderScene(RenderIdentity(session,epoch,revision+1,s.routeToken,s.routeGeneration),
                1,RenderPoint(-limit,-limit),RenderPoint(limit,limit),route,roadPoints,spans,markers,alerts)
            if(codec.renderScenePayload(candidate)==null) return invalidate("scene_validation")
            basis=b;key=newKey;scene=candidate;revision++;replacement=candidate
        }
        val active=scene ?: return invalidate("scene")
        val center=basis?.point(i.frame.origin) ?: return invalidate("coordinate_range")
        if(center.x !in active.min.x..active.max.x || center.y !in active.min.y..active.max.y)
            return invalidate("coverage_exit")
        if(serial>=0xffffffffL) return invalidate("serial_wrap")
        val zoomFlag=if(i.maneuverZoomActive ?: (i.zoom>1.001)) 2 else 0
        val camera=RenderCamera(active.identity,serial+1,age.toInt(),center,
            s.headingCentiDegrees,(ppm*i.zoom*4096).roundToInt(),233*16,
            (anchorY*16).roundToInt(),0,1 or zoomFlag)
        if(codec.renderCameraPayload(camera)==null) return invalidate("camera_validation")
        serial++
        return Output.Candidate(replacement,camera,alert,i.frame.positionFixElapsedMs)
    }
}
