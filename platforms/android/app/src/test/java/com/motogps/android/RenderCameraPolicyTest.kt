package com.motogps.android

import com.motogps.android.jni.MotoBLENavigationSnapshot
import com.motogps.android.ui.RenderCameraPolicy
import org.junit.Assert.*
import org.junit.Test

class RenderCameraPolicyTest {
    private val navigating=MotoBLENavigationSnapshot(
        stateName="navigating",networkName="online",displayPageName="navigation",
        maneuverName="continue",trafficName="clear",hasDestination=true,hasFix=true,
        gnssStale=false,offRoute=false,routeRequestInFlight=false,trafficRequestInFlight=false,
        routeToken=1L,routeGeneration=1L,maneuverID=0L,distanceToManeuverM=0L,
        remainingDistanceM=100L,remainingDurationS=10L,routeProgressM=900L,
        totalDistanceM=1000L,speedDeciKPH=300,speedLimitKPH=50,
        headingCentiDegrees=0,accuracyDecimeters=30,crossTrackDecimeters=0,
        roundaboutExit=0,instructionText="")

    @Test fun arrivalDoesNotStopPositionOrHeadingTracking() {
        assertTrue(RenderCameraPolicy.canTrack(navigating))
        assertTrue(RenderCameraPolicy.canFuse(navigating))
        val arrived=navigating.copy(stateName="arrived",maneuverName="arrive",
            remainingDistanceM=0L,routeProgressM=1000L)
        assertTrue(RenderCameraPolicy.canTrack(arrived))
        assertTrue(RenderCameraPolicy.canFuse(arrived))
        assertTrue(RenderCameraPolicy.canTrack(arrived.copy(offRoute=true)))
        assertTrue(RenderCameraPolicy.canFuse(arrived.copy(offRoute=true)))
    }

    @Test fun freeMapNeedsNoRouteIdentityOrDestination() {
        val free=navigating.copy(stateName="free",hasDestination=false,
            routeToken=0L,routeGeneration=0L)
        assertTrue(RenderCameraPolicy.canTrack(free))
        assertTrue(RenderCameraPolicy.canFuse(free))
        assertFalse(RenderCameraPolicy.canTrack(free.copy(gnssStale=true)))
        assertFalse(RenderCameraPolicy.canFuse(free.copy(speedDeciKPH=0)))
    }

    @Test fun safetyGuardsRemainEffective() {
        val arrived=navigating.copy(stateName="arrived")
        assertFalse(RenderCameraPolicy.canTrack(arrived.copy(gnssStale=true)))
        assertFalse(RenderCameraPolicy.canFuse(arrived.copy(hasFix=false)))
        assertFalse(RenderCameraPolicy.canFuse(arrived.copy(speedDeciKPH=0)))
        assertFalse(RenderCameraPolicy.canTrack(navigating.copy(offRoute=true)))
        assertFalse(RenderCameraPolicy.canTrack(navigating.copy(stateName="rerouting")))
        assertFalse(RenderCameraPolicy.canTrack(navigating.copy(stateName="idle")))
    }
}
