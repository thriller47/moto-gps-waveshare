package com.motogps.android

import com.motogps.android.jni.MotoBLENavigationSnapshot
import com.motogps.android.ui.RenderZoomStabilizer
import org.junit.Assert.*
import org.junit.Test

class RenderZoomStabilizerTest {
    private fun s(progress: Long,distance: Long,maneuver: String="roundabout",id: Long=1L)=
        MotoBLENavigationSnapshot(stateName="navigating",networkName="online",
            displayPageName="navigation",maneuverName=maneuver,trafficName="clear",
            hasDestination=true,hasFix=true,gnssStale=false,offRoute=false,
            routeRequestInFlight=false,trafficRequestInFlight=false,routeToken=1L,
            routeGeneration=1L,maneuverID=id,distanceToManeuverM=distance,
            remainingDistanceM=1000L,remainingDurationS=120L,routeProgressM=progress,
            totalDistanceM=2000L,speedDeciKPH=300,speedLimitKPH=50,
            headingCentiDegrees=0,accuracyDecimeters=30,crossTrackDecimeters=0,
            roundaboutExit=2,instructionText="")
    @Test fun sameManeuverCannotZoomOutThenIn() {
        val z=RenderZoomStabilizer()
        val a=z.update(s(100,80),2.6)
        val b=z.update(s(110,90),1.0)
        val c=z.update(s(125,55),3.0)
        assertEquals(a,b,0.0001)
        assertTrue(c>=b)
    }
    @Test fun roundaboutExitHoldsThenReleasesByDistance() {
        val z=RenderZoomStabilizer()
        z.update(s(100,10),4.0)
        assertEquals(4.0,z.update(s(110,0,"continue",0),1.0),0.0001)
        assertEquals(4.0,z.update(s(150,0,"continue",0),1.0),0.0001)
        val release=z.update(s(190,0,"continue",0),1.0)
        assertTrue(release in 1.01..3.99)
        assertEquals(1.0,z.update(s(240,0,"continue",0),1.0),0.0001)
    }
    @Test fun newRouteAndStaleFixClearHold() {
        val z=RenderZoomStabilizer()
        z.update(s(100,10),4.0)
        assertEquals(1.0,z.update(s(100,0,"continue",0).copy(routeGeneration=2),1.0),0.0001)
        z.update(s(100,10),4.0)
        assertEquals(1.0,z.update(s(105,5).copy(gnssStale=true),4.0),0.0001)
    }
}
