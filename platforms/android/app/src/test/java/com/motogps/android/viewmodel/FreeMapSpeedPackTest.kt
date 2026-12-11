package com.motogps.android.viewmodel

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.map.MapRoadSegment
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FreeMapSpeedPackTest {
    private val center=SpeedPackRouteMatcher.Point(0.0,0.0)
    private val raw=SpeedPackRouteMatcher.Evidence("osm","1",0,
        SpeedPackRouteMatcher.Point(0.0,.00008),90.0,null)
    private val data=SpeedPackLocalData(listOf(raw),
        listOf(raw.copy(way=42L,sourceOffsetMeters=0.0)),emptySet())
    private val road=MapRoadSegment(2,50,0,0,0,100,
        listOf(GeoPointE6(0,0),GeoPointE6(0,100)),osmWayId=42L)
    private fun response(country: String="IT")=JSONObject()
        .put("shape","???gE")
        .put("edges",JSONArray().put(JSONObject().put("way_id",42)
            .put("begin_shape_index",0).put("end_shape_index",1)))
        .put("admins",JSONArray().put(JSONObject().put("country_code",country)))
    @Test fun requiresTwoFixesAndExactItalianWay() {
        val m=FreeMapSpeedPack()
        val a=m.evaluate(data,center,listOf(road),90.0,10.0,5.0,1000,true,{}) { response() }
        assertEquals(LocalMarkerKind.CAMERA_CONTEXT,a.markers.single().kind)
        assertNull(a.distanceM)
        val b=m.evaluate(data,center,listOf(road),90.0,10.0,5.0,2000,true,{}) { response() }
        assertEquals(LocalMarkerKind.CAMERA_ACTIVE,b.markers.single().kind)
        assertTrue(b.distanceM!! in 8..10)
    }
    @Test fun parallelWayAndForeignAdminDoNotActivate() {
        val parallel=road.copy(osmWayId=43L,minLatE6=30,maxLatE6=30,
            points=listOf(GeoPointE6(30,0),GeoPointE6(30,100)))
        val m=FreeMapSpeedPack()
        repeat(2) { i ->
            val a=m.evaluate(data,center,listOf(road,parallel),90.0,10.0,5.0,
                1000L+i*1000,true,{}) { error("ambiguous road must not trace") }
            assertNull(a.distanceM)
            assertEquals(LocalMarkerKind.CAMERA_CONTEXT,a.markers.single().kind)
        }
        repeat(2) { i ->
            val a=m.evaluate(data,center,listOf(road),90.0,10.0,5.0,
                4000L+i*1000,true,{}) { response("FR") }
            assertNull(a.distanceM)
        }
    }
    @Test fun fallbackStillRequiresGraphWayAndItalianAdmin() {
        val m=FreeMapSpeedPack()
        var snaps=0
        repeat(2) { i ->
            val a=m.evaluate(data,center,listOf(road),90.0,10.0,5.0,
                1000L+i*1000,true,{},snapTrace={ snaps++;response() }) { null }
            if(i==1) {
                assertEquals(LocalMarkerKind.CAMERA_ACTIVE,a.markers.single().kind)
                assertEquals(1,snaps) // rider and camera use same cached segment
            }
        }
        val wrong=FreeMapSpeedPack()
        repeat(2) { i ->
            val a=wrong.evaluate(data,center,listOf(road),90.0,10.0,5.0,
                1000L+i*1000,true,{},snapTrace={ response("FR") }) { null }
            assertNull(a.distanceM)
        }
    }

    @Test fun perpendicularJunctionDoesNotMaskAlignedRoad() {
        val cross=road.copy(osmWayId=43L,minLatE6=-100,maxLatE6=100,
            minLonE6=0,maxLonE6=0,points=listOf(GeoPointE6(-100,0),GeoPointE6(100,0)))
        val m=FreeMapSpeedPack()
        repeat(2) { i ->
            val a=m.evaluate(data,center,listOf(road,cross),90.0,10.0,5.0,
                1000L+i*1000,true,{}) { response() }
            if(i==1) assertEquals(LocalMarkerKind.CAMERA_ACTIVE,a.markers.single().kind)
        }
    }

    @Test fun snappedShapeRejectsOtherWaysAndIncompleteSpans() {
        val points=listOf(center,SpeedPackRouteMatcher.Point(0.0,.0001))
        assertTrue(SpeedPackWayVerifier.snappedSegmentWay(points,response(),42L))
        assertFalse(SpeedPackWayVerifier.snappedSegmentWay(points,response(),43L))
        assertFalse(SpeedPackWayVerifier.snappedSegmentWay(points,response("FR"),42L))
        assertFalse(SpeedPackWayVerifier.snappedSegmentWay(points,response().put("edges",JSONArray()),42L))
    }

    @Test fun disabledAlertsStillShowContext() {
        val a=FreeMapSpeedPack().evaluate(data,center,listOf(road),90.0,10.0,
            5.0,1000,false,{}) { error("disabled") }
        assertEquals(LocalMarkerKind.CAMERA_CONTEXT,a.markers.single().kind)
        assertNull(a.distanceM)
    }
    private fun graph(points: List<SpeedPackRouteMatcher.Point>,ways: List<Long>,
                      country: String="IT"): JSONObject {
        val encoded=StringBuilder()
        fun append(value: Int) {
            var n=if(value<0) (value shl 1).inv() else value shl 1
            while(n>=32) { encoded.append(((n and 31) or 32).plus(63).toChar());n=n ushr 5 }
            encoded.append((n+63).toChar())
        }
        var lat=0;var lon=0
        for(point in points) {
            val y=kotlin.math.round(point.lat*1e6).toInt()
            val x=kotlin.math.round(point.lon*1e6).toInt()
            append(y-lat);append(x-lon);lat=y;lon=x
        }
        val edges=JSONArray()
        ways.forEachIndexed { i,way -> edges.put(JSONObject().put("way_id",way)
            .put("begin_shape_index",i).put("end_shape_index",i+1)) }
        return JSONObject().put("shape",encoded.toString()).put("edges",edges)
            .put("admins",JSONArray().put(JSONObject().put("country_code",country)))
    }
    private val first=road.copy(maxLonE6=1500,points=listOf(GeoPointE6(0,0),GeoPointE6(0,1500)),
        nodeIds=listOf(100L,101L))
    private val second=road.copy(minLonE6=1500,maxLonE6=3000,
        points=listOf(GeoPointE6(0,1500),GeoPointE6(0,3000)),osmWayId=43L,
        nodeIds=listOf(101L,102L))
    private val furtherRaw=raw.copy(point=SpeedPackRouteMatcher.Point(0.0,.0027),
        originalPoint=SpeedPackRouteMatcher.Point(0.0,.0027))
    private val furtherData=SpeedPackLocalData(listOf(furtherRaw),
        listOf(furtherRaw.copy(way=43L,sourceOffsetMeters=0.0)),emptySet())
    private fun connectedGraph(points: List<SpeedPackRouteMatcher.Point>)=graph(points,
        points.zipWithNext().map { (a,b) -> if((a.lon+b.lon)/2<.0015) 42L else 43L })
    @Test fun connectedWayActivatesBeforeItsBoundaryAndReprojects() {
        val matcher=FreeMapSpeedPack()
        var b=FreeMapSpeedPack.Result()
        repeat(2) { i -> b=matcher.evaluate(furtherData,center,listOf(first,second),90.0,12.0,3.0,
            1000L+i*1000,true,{},trace=::connectedGraph) }
        assertTrue(b.distanceM!! in 299..302)
        assertEquals(LocalMarkerKind.CAMERA_ACTIVE,b.markers.single().kind)
        val newer=matcher.displayAt(b,SpeedPackRouteMatcher.Point(0.0,.0003),90.0,3.0)
        assertTrue(newer.distanceM!! in 265..269)
        assertNull(matcher.displayAt(b,center,270.0,3.0).distanceM)
    }
    @Test fun verifiedWayBoundaryKeepsExistingAlertAcrossAdjacentLegs() {
        val matcher=FreeMapSpeedPack()
        fun evaluate(lon: Double,t: Long)=matcher.evaluate(furtherData,
            SpeedPackRouteMatcher.Point(0.0,lon),listOf(first,second),90.0,12.0,3.0,
            t,true,{},trace=::connectedGraph)
        assertNull(evaluate(.0012,1000).distanceM)
        assertNotNull(evaluate(.0012,2000).distanceM)
        assertNotNull(evaluate(.00149,3000).distanceM)
        assertNotNull(evaluate(.00151,4000).distanceM)
    }
    @Test fun junctionWithoutSharedNodeOrWithForwardForkDoesNotActivate() {
        val fork=second.copy(osmWayId=44L,maxLatE6=500,
            points=listOf(GeoPointE6(0,1500),GeoPointE6(500,3000)),nodeIds=listOf(101L,103L))
        for(roads in listOf(listOf(first,second.copy(nodeIds=listOf(999L,102L))),
                            listOf(first,second,fork))) {
            val matcher=FreeMapSpeedPack()
            repeat(2) { i ->
                assertNull(matcher.evaluate(furtherData,center,roads,90.0,10.0,3.0,
                    1000L+i*1000,true,{}) { error("ambiguous or disconnected corridor must not trace") }.distanceM)
            }
        }
    }
    private val curved=second.copy(maxLatE6=1200,maxLonE6=2500,
        points=listOf(GeoPointE6(0,1500),GeoPointE6(1200,2500)))
    private val curvedRaw=raw.copy(point=SpeedPackRouteMatcher.Point(.00096,.0023),
        originalPoint=SpeedPackRouteMatcher.Point(.00096,.0023))
    private val curvedData=SpeedPackLocalData(listOf(curvedRaw),
        listOf(curvedRaw.copy(way=43L,sourceOffsetMeters=0.0)),emptySet())
    @Test fun uniqueSameClassCurveCanCrossWayBoundaryWithGraphProof() {
        val matcher=FreeMapSpeedPack()
        var b=FreeMapSpeedPack.Result()
        repeat(2) { i -> b=matcher.evaluate(curvedData,center,listOf(first,curved),90.0,12.0,3.0,
            1000L+i*1000,true,{},trace=::connectedGraph) }
        assertTrue(b.distanceM!! in 304..308)
        assertTrue(b.corridorDiagnostic.contains("curve_joins=1"))
        assertTrue(b.corridorDiagnostic.contains("stop=no_connection"))
    }
    @Test fun curvedJoinNeedsOrderedGraphProof() {
        val matcher=FreeMapSpeedPack()
        repeat(2) { i ->
            assertNull(matcher.evaluate(curvedData,center,listOf(first,curved),90.0,12.0,3.0,
                1000L+i*1000,true,{},trace={ p ->
                    if(p.size==3) graph(p,listOf(42L,44L)) else connectedGraph(p)
                }).distanceM)
        }
    }
    @Test fun curveWithSideBranchOrDifferentClassOrLayerStaysContext() {
        val side=second.copy(osmWayId=44L,minLatE6=-1200,maxLonE6=1700,
            points=listOf(GeoPointE6(0,1500),GeoPointE6(-1200,1700)),
            nodeIds=listOf(101L,103L))
        val cases=listOf(
            listOf(first,curved,side) to "curved_fork",
            listOf(first,curved.copy(roadClass=1)) to "curve_class",
            listOf(first,curved.copy(layer=1)) to "layer",
            listOf(first,curved.copy(junctionKind=1)) to "roundabout",
            listOf(first,curved.copy(nodeIds=listOf(999L,102L))) to "no_connection")
        for((roads,reason) in cases) {
            val matcher=FreeMapSpeedPack()
            var b=FreeMapSpeedPack.Result()
            repeat(2) { i -> b=matcher.evaluate(curvedData,center,roads,90.0,12.0,3.0,
                1000L+i*1000,true,{}) { error("unsafe join must not trace") } }
            assertNull(b.distanceM)
            assertTrue(b.corridorDiagnostic,b.corridorDiagnostic.contains("stop=$reason"))
        }
    }
    @Test fun nearRightAngleAtUniqueNodeRemainsContext() {
        val sharp=curved.copy(maxLatE6=1500,maxLonE6=1600,
            points=listOf(GeoPointE6(0,1500),GeoPointE6(1500,1600)))
        val matcher=FreeMapSpeedPack()
        var b=FreeMapSpeedPack.Result()
        repeat(2) { i -> b=matcher.evaluate(curvedData,center,listOf(first,sharp),90.0,12.0,3.0,
            1000L+i*1000,true,{}) { error("sharp turn must not trace") } }
        assertNull(b.distanceM)
        assertTrue(b.corridorDiagnostic.contains("stop=curve_angle"))
    }
    @Test fun joinedTraceRejectsWrongWayAndForeignAdmin() {
        val points=listOf(center,SpeedPackRouteMatcher.Point(0.0,.0015),SpeedPackRouteMatcher.Point(0.0,.003))
        assertTrue(SpeedPackWayVerifier.snappedTransition(points,graph(points,listOf(42L,43L)),42L,43L))
        assertFalse(SpeedPackWayVerifier.snappedTransition(points,graph(points,listOf(42L,44L)),42L,43L))
        assertFalse(SpeedPackWayVerifier.snappedTransition(points,graph(points,listOf(42L,43L),"FR"),42L,43L))
        val matcher=FreeMapSpeedPack()
        repeat(2) { i ->
            assertNull(matcher.evaluate(furtherData,center,listOf(first,second),90.0,10.0,3.0,
                1000L+i*1000,true,{}) { p -> if(p.size==3) graph(p,listOf(42L,44L)) else connectedGraph(p) }.distanceM)
        }
    }
    @Test fun snappedJoinRespectsSharedCallBudgetAndCachesSuccesses() {
        val matcher=FreeMapSpeedPack()
        var calls=0
        fun evaluate(t: Long): FreeMapSpeedPack.Result {
            calls=0
            return matcher.evaluate(furtherData,center,listOf(first,second),90.0,10.0,3.0,t,true,{},
                snapTrace={ points -> calls++;connectedGraph(points) }) { calls++;null }
        }
        assertNull(evaluate(1000).distanceM)
        assertNull(evaluate(2000).distanceM)
        assertEquals(4,calls)
        assertNotNull(evaluate(3000).distanceM)
        assertEquals(2,calls)
        assertNotNull(evaluate(4000).distanceM)
        assertEquals(0,calls)
    }
    @Test fun singleWeakAmbiguityMayHoldButNeverAcquireOrHoldIndefinitely() {
        val parallel=road.copy(osmWayId=43L,minLatE6=40,maxLatE6=40,
            points=listOf(GeoPointE6(40,0),GeoPointE6(40,100)))
        val matcher=FreeMapSpeedPack()
        fun evaluate(m: FreeMapSpeedPack,roads: List<MapRoadSegment>,t: Long)=
            m.evaluate(data,center,roads,90.0,10.0,5.0,t,true,{}) { response() }
        assertNull(evaluate(matcher,listOf(road),1000).distanceM)
        assertNotNull(evaluate(matcher,listOf(road),2000).distanceM)
        assertNotNull(evaluate(matcher,listOf(road,parallel),3000).distanceM)
        assertNull(evaluate(matcher,listOf(road,parallel),4000).distanceM)
        val cold=FreeMapSpeedPack()
        assertNull(evaluate(cold,listOf(road,parallel),1000).distanceM)
        assertNull(evaluate(cold,listOf(road,parallel),2000).distanceM)
    }
    @Test fun cachedAlertClearsWhenRealFixPassesCamera() {
        val matcher=FreeMapSpeedPack()
        matcher.evaluate(data,center,listOf(road),90.0,10.0,5.0,1000,true,{}) { response() }
        val positive=matcher.evaluate(data,center,listOf(road),90.0,10.0,5.0,2000,true,{}) { response() }
        assertNotNull(positive.distanceM)
        val passed=matcher.displayAt(positive,SpeedPackRouteMatcher.Point(0.0,.00009),90.0,5.0)
        assertNull(passed.distanceM)
        assertEquals(LocalMarkerKind.CAMERA_CONTEXT,passed.markers.single().kind)
    }
    @Test fun cameraBehindIsContextOnly() {
        val m=FreeMapSpeedPack()
        val q=SpeedPackRouteMatcher.Point(0.0,.00009)
        repeat(2) { i ->
            val a=m.evaluate(data,q,listOf(road),90.0,10.0,5.0,
                1000L+i*1000,true,{}) { response() }
            assertNull(a.distanceM)
        }
    }
}
