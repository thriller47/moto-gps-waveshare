package com.motogps.android.viewmodel

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.map.MapRoadSegment
import org.junit.Assert.assertEquals
import org.junit.Test

class RoadSpeedLimitTest {
    private fun road(speed: Int, distance: Int, kind: Int = 0) = MapRoadSegment(kind,speed,
        0,0,0,0,listOf(GeoPointE6(distance,0),GeoPointE6(distance,1)))
    private fun select(vararg roads: MapRoadSegment) =
        RoadSpeedLimit.select(roads.toList()) { a, _ -> a.latitudeE6.toDouble() }
    @Test fun emptyAndUnknownResultsClearPreviousLimit() {
        assertEquals(90,select(road(90,10)))
        assertEquals(0,select())
        assertEquals(40,select(road(40,5)))
        assertEquals(0,select(road(0,5),road(90,15)))
    }
    @Test fun thresholdAndRoadClassRemainStrict() {
        assertEquals(50,select(road(50,50)))
        assertEquals(0,select(road(90,51)))
        assertEquals(0,select(road(90,0,4)))
        assertEquals(0,RoadSpeedLimit.select(listOf(road(90,0))) { _,_ -> Double.NaN })
    }
}
