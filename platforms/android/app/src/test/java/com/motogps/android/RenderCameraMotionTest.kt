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

    @Test fun repeatedTargetsConvergeWithoutRestartOrOvershoot() {
        val start=RenderCameraPose(44.0,7.0,350.0)
        val target=RenderCameraPose(44.0001,7.0,10.0)
        var pose=start
        repeat(12) { pose=pose.follow(target,1.0/60.0) }
        assertTrue(pose.distanceTo(target)<0.4)
        assertTrue(pose.heading in 0.0..10.0)
        assertNotEquals(target.heading,pose.heading)
        repeat(120) { pose=pose.follow(target,1.0/60.0) }
        assertEquals(target,pose)
    }

    @Test fun headingFollowerIsIndependentOfRefreshRate() {
        val start=RenderCameraPose(44.0,7.0,0.0)
        val target=start.copy(heading=90.0)
        var a=start
        var b=start
        repeat(12) { a=a.follow(target,1.0/60.0) }
        repeat(24) { b=b.follow(target,1.0/120.0) }
        assertEquals(a.heading,b.heading,1e-8)
        assertTrue(a.heading in 0.0..90.0)
    }

    @Test fun zoomApproachAndReleaseAreMonotonicAndRateLimited() {
        var zoom=1.0
        val dt=1.0/60.0
        repeat(240) {
            val next=RenderCameraPose.followZoom(zoom,4.0,dt)
            assertTrue(next in zoom..4.0)
            assertTrue(kotlin.math.ln(next/zoom)<=RenderCameraPose.ZOOM_IN_MAX_LOG_RATE*dt+1e-8)
            zoom=next
        }
        assertEquals(4.0,zoom,0.002)
        repeat(360) {
            val next=RenderCameraPose.followZoom(zoom,1.0,dt)
            assertTrue(next in 1.0..zoom)
            assertTrue(kotlin.math.ln(zoom/next)<=RenderCameraPose.ZOOM_OUT_MAX_LOG_RATE*dt+1e-8)
            zoom=next
        }
        assertEquals(1.0,zoom,0.002)
    }

    @Test fun zoomResponseIsFrameRateIndependentForSmallChanges() {
        var a=2.0
        var b=2.0
        repeat(12) { a=RenderCameraPose.followZoom(a,2.4,1.0/60.0) }
        repeat(24) { b=RenderCameraPose.followZoom(b,2.4,1.0/120.0) }
        assertEquals(a,b,1e-8)
    }

    @Test fun gpsJumpIsDetectable() {
        val a = RenderCameraPose(44.0, 7.0, 0.0)
        assertTrue(a.distanceTo(a.copy(lat = 44.001)) > RenderCameraPose.RESET_DISTANCE_M)
    }
}
