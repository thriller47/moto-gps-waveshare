package com.motogps.android

import com.motogps.android.ui.RenderRouteCut
import org.junit.Assert.*
import org.junit.Test

class RenderRouteHeadTest {
    @Test fun predictedMotionTrimsInitialEdgesAndCap() {
        val s=floatArrayOf(0f,0f,0f,-10f,0f,-10f,0f,-40f,0f,-40f,0f,-80f)
        val cut=RenderRouteCut.find(s,0f,-15f,7f)
        assertEquals(4,cut.offset)
        assertEquals(12f/30f,cut.fraction,0.0001f)
    }

    @Test fun futureLoopIsNotRemovedByNearestPointTie() {
        val s=floatArrayOf(0f,0f,0f,-10f,0f,-10f,10f,-10f,
            10f,-10f,0f,0f,0f,0f,0f,60f)
        val cut=RenderRouteCut.find(s,0f,0f,2f)
        assertEquals(0,cut.offset)
        assertEquals(0.2f,cut.fraction,0.0001f)
    }

    @Test fun offscreenOrDisconnectedHeadCannotJumpToLaterLeg() {
        val s=floatArrayOf(40f,0f,40f,10f,0f,0f,0f,10f)
        assertEquals(RenderRouteCut(),RenderRouteCut.find(s,0f,0f,7f))
    }
}
