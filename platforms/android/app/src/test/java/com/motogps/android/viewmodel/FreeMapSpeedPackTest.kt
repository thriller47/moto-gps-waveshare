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
