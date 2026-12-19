package com.motogps.android.map.next

import org.junit.Assert.*
import com.motogps.android.map.MapRoadSegment
import com.motogps.android.jni.GeoPointE6
import org.junit.Test

class Mn08ShadowTest {
    @Test fun legacyExactComparisonExcludesUnidentifiedAndInvalid() {
        val road=MapRoadSegment(roadClass=2,maxSpeedKph=50,minLatE6=0,minLonE6=-100,
            maxLatE6=0,maxLonE6=100,points=listOf(GeoPointE6(0,-100),GeoPointE6(0,100)),
            osmWayId=42L,layer=0,nodeIds=listOf(10L,11L))
        val reverse=road.copy(points=road.points.reversed(),nodeIds=road.nodeIds.reversed())
        val box=MnBox(-10,-10,10,10)
        val r=mn08Legacy(listOf(road,reverse,road.copy(osmWayId=null),road.copy(maxSpeedKph=200)),box)
        assertEquals(1,r.keys.size)
        assertEquals(1,r.unidentified)
        assertEquals(1,r.invalid)
        assertEquals(v4Keys(listOf(road,reverse),box),canonicalKeys(r.keys))
        assertTrue(mn08Legacy(listOf(road),MnBox(101,-10,110,10)).keys.isEmpty())
    }

    @Test fun noQueueAndIndependentThrottle() {
        val s=Mn08Slot()
        assertTrue(s.acquire(0,0))
        assertFalse(s.acquire(1,1))
        s.release()
        assertFalse(s.acquire(0,999999999))
        assertTrue(s.acquire(1,999999999))
        s.release()
        assertTrue(s.acquire(0,1000000000))
        s.release()
        assertEquals(1L,s.droppedBusy.get())
        assertEquals(1L,s.droppedThrottle.get())
    }
}
