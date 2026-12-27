package com.motogps.android.map

import org.json.JSONObject
import kotlin.math.*

/** Evidence along the actual route, not a certificate for every corridor tile.
 * Bound sampling and wall time; missing/uncertain are deliberately distinct. */
internal object NextRouteCoverage {
    enum class State { COVERED_SAMPLES, MISSING_SAMPLE, UNKNOWN }
    data class Point(val lat: Double,val lon: Double)
    data class Box(val w:Int,val s:Int,val e:Int,val n:Int)
    private const val STEP_METRES=1000.0
    private const val MAX_SAMPLES=96
    private const val MAX_WALL_NS=4_000_000_000L

    private fun distance(a:Point,b:Point)=hypot((b.lat-a.lat)*111195.0,
        (b.lon-a.lon)*111195.0*cos(Math.toRadians(a.lat)))
    fun samples(route:JSONObject):List<Point>? {
        val geom=route.optJSONArray("geometry_gcj02") ?: route.optJSONArray("polyline")
            ?: route.optJSONArray("coordinates") ?: return null
        if(geom.length()<2 || geom.length()>100000) return null
        val out=ArrayList<Point>()
        var prev:Point?=null
        var remaining=STEP_METRES
        for(i in 0 until geom.length()){
            val obj=geom.optJSONObject(i)
            val arr=geom.optJSONArray(i)
            val lat=obj?.optDouble("latitude_deg",obj.optDouble("latitude",Double.NaN))
                ?: arr?.optDouble(1,Double.NaN) ?: Double.NaN
            val lon=obj?.optDouble("longitude_deg",obj.optDouble("longitude",Double.NaN))
                ?: arr?.optDouble(0,Double.NaN) ?: Double.NaN
            if(!lat.isFinite() || !lon.isFinite() || lat !in -85.0..85.0 || lon !in -180.0..180.0) return null
            val p=Point(lat,lon)
            var a=prev
            if(a==null) out.add(p)
            else {
                if(abs(p.lon-a.lon)>180) return null
                var len=distance(a,p)
                while(len>=remaining && len>0){
                    val f=remaining/len
                    val next=Point(a!!.lat+(p.lat-a.lat)*f,a.lon+(p.lon-a.lon)*f)
                    out.add(next)
                    if(out.size>=MAX_SAMPLES) return null
                    a=next;len=distance(a,p);remaining=STEP_METRES
                }
                remaining-=len
            }
            prev=p
        }
        if(prev!=out.last()) out.add(checkNotNull(prev))
        return out.takeIf { it.size in 2..MAX_SAMPLES }
    }

    fun box(point:Point):Box {
        val dy=280.0/111195*1e6
        val dx=dy/cos(Math.toRadians(point.lat))
        return Box(floor(point.lon*1e6-dx).toInt(),floor(point.lat*1e6-dy).toInt(),
            ceil(point.lon*1e6+dx).toInt(),ceil(point.lat*1e6+dy).toInt())
    }
    fun hasNearRoad(point:Point,roads:List<MapRoadSegment>):Boolean {
        val sx=111195.0*cos(Math.toRadians(point.lat))
        return roads.any { road -> road.points.zipWithNext().any { (a,b) ->
            val ax=(a.longitudeE6/1e6-point.lon)*sx
            val ay=(a.latitudeE6/1e6-point.lat)*111195.0
            val bx=(b.longitudeE6/1e6-point.lon)*sx
            val by=(b.latitudeE6/1e6-point.lat)*111195.0
            val dx=bx-ax; val dy=by-ay
            val squared=dx*dx+dy*dy
            if(squared<=0.0) false else {
                val t=(-(ax*dx+ay*dy)/squared).coerceIn(0.0,1.0)
                hypot(ax+t*dx,ay+t*dy)<=100.0
            }
        } }
    }
    fun check(route:JSONObject,now:()->Long=System::nanoTime,
              probe:(Box)->List<MapRoadSegment>?):State {
        val points=samples(route) ?: return State.UNKNOWN
        val started=now()
        for(p in points) {
            if(now()-started>=MAX_WALL_NS || Thread.currentThread().isInterrupted) return State.UNKNOWN
            val roads=probe(box(p)) ?: return State.UNKNOWN
            if(!hasNearRoad(p,roads)) return State.MISSING_SAMPLE
        }
        return if(now()-started>=MAX_WALL_NS) State.UNKNOWN else State.COVERED_SAMPLES
    }
}
