package com.motogps.android

import com.motogps.android.ui.RelativeHeadingFusion
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class RelativeHeadingFusionTest {
    @Test fun noAbsoluteHeadingBeforeGpsAnchor() {
        val f=RelativeHeadingFusion()
        f.sample(1000,0.0)
        f.sample(1010,0.3)
        assertNull(f.heading(1010))
    }

    @Test fun delayedFixCorrectsPastHeadingNotCurrentTurn() {
        val f=RelativeHeadingFusion()
        f.sample(1000,0.0)
        repeat(50) { f.sample(1010+it*10L,0.4) }
        assertTrue(f.anchor(1000,350.0,1500))
        assertEquals(10.0,f.heading(1500)!!,1e-8)
        assertTrue(f.anchor(1250,0.0,1500))
        assertFalse(f.anchor(1250,90.0,1500)) // repeated snapshot
        assertEquals(10.0,f.heading(1500)!!,1e-8)
    }

    @Test fun sensorAndGpsAgeCauseFallback() {
        val f=RelativeHeadingFusion()
        f.sample(1000,0.0)
        assertTrue(f.anchor(1000,90.0,1000))
        assertNull(f.heading(1251))
        repeat(260) { f.sample(1010+it*10L,0.0) }
        assertNull(f.heading(3600))
    }

    @Test fun discontinuityInvalidatesAbsoluteReference() {
        val f=RelativeHeadingFusion()
        f.sample(1000,0.0)
        f.anchor(1000,90.0,1000)
        assertFalse(f.sample(1010,90.0))
        assertNull(f.heading(1010))
        assertFalse(f.anchor(1000,90.0,1010))
        assertTrue(f.anchor(1010,100.0,1010))
        assertEquals(100.0,f.heading(1010)!!,1e-8)
    }

    @Test fun verticalYawHasCompassSignAndWorksWithUprightPhone() {
        val previous=floatArrayOf(1f,0f,0f,0f,0f,-1f,0f,1f,0f)
        val a=Math.toRadians(-10.0)
        val c=cos(a).toFloat()
        val s=sin(a).toFloat()
        // World-Z clockwise rotation applied to upright device.
        val current=floatArrayOf(c,0f,s,s,0f,-c,0f,1f,0f)
        assertEquals(10.0,RelativeHeadingFusion.clockwiseYawDelta(previous,current),1e-5)
    }

    @Test fun pureRollOrPitchDoesNotBecomeYaw() {
        val p=floatArrayOf(1f,0f,0f,0f,1f,0f,0f,0f,1f)
        val a=Math.toRadians(30.0)
        val c=cos(a).toFloat();val s=sin(a).toFloat()
        val roll=floatArrayOf(1f,0f,0f,0f,c,-s,0f,s,c)
        assertEquals(0.0,RelativeHeadingFusion.clockwiseYawDelta(p,roll),1e-8)
    }
}
