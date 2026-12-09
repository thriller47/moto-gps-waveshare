package com.motogps.android

import com.motogps.android.ui.FreeMapZoom
import org.junit.Assert.*
import org.junit.Test

class FreeMapZoomTest {
    @Test fun scaleIsBoundedAndContinuousWithSpeed() {
        assertEquals(1.65,FreeMapZoom.target(0),1e-8)
        assertEquals(1.0,FreeMapZoom.target(1000),1e-8)
        assertEquals(1.65,FreeMapZoom.target(-1),1e-8)
        var previous=FreeMapZoom.target(0)
        for(i in 1..1200) {
            val next=FreeMapZoom.target(i)
            assertTrue(next<=previous)
            assertTrue(previous-next<=0.00101)
            previous=next
        }
    }
}
