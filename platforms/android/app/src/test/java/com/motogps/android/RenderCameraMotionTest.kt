package com.motogps.android

import com.motogps.android.ui.RenderCameraPose
import org.junit.Assert.*
import org.junit.Test

class RenderCameraMotionTest {
    @Test fun headingWrapUsesShortArc() {
        val a = RenderCameraPose(44.0, 7.0, 359.0)
        val b = a.copy(heading = 1.0)
        assertEquals(0.0, a.interpolate(b, 0.5).heading, 1e-8)
        assertEquals(-2f, a.correctionTo(b).rotation, 1e-5f)
        assertEquals(2f, b.correctionTo(a).rotation, 1e-5f)
    }

    @Test fun positionStopsAtAcceptedFix() {
        val a = RenderCameraPose(44.0, 7.0, 0.0)
        val b = a.copy(lat = 44.0001)
        assertEquals(44.00005, a.interpolate(b, 0.5).lat, 1e-9)
        assertEquals(b, a.interpolate(b, 2.0))
        assertEquals(a, a.interpolate(b, 0.0))
        assertTrue(a.distanceTo(b) in 11.0..11.2)
    }

    @Test fun displacementMatchesHeadingUpProjection() {
        val a = RenderCameraPose(44.0, 7.0, 0.0)
        val b = a.copy(lat = 44.0001)
        val north = a.correctionTo(b)
        assertEquals(0f, north.dx, 1e-4f)
        assertTrue(north.dy in -11.2f..-11.0f)
        val eastHeading = a.copy(heading = 90.0)
        val c = eastHeading.correctionTo(b.copy(heading = 90.0))
        assertTrue(c.dx in -11.2f..-11.0f)
        assertEquals(0f, c.dy, 1e-4f)
    }

    @Test fun unchangedPoseHasIdentityTransform() {
        val a = RenderCameraPose(44.0, 7.0, 179.0)
        val c = a.correctionTo(a)
        assertEquals(0f, c.dx, 0f)
        assertEquals(0f, c.dy, 0f)
        assertEquals(0f, c.rotation, 0f)
    }

    @Test fun gpsJumpIsDetectable() {
        val a = RenderCameraPose(44.0, 7.0, 0.0)
        assertTrue(a.distanceTo(a.copy(lat = 44.001)) > RenderCameraPose.RESET_DISTANCE_M)
    }
}
