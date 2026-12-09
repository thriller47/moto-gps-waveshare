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
