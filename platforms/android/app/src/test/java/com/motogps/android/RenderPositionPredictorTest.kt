package com.motogps.android

import com.motogps.android.ui.RenderCameraPose
import com.motogps.android.ui.RenderPositionPredictor
import org.junit.Assert.*
import org.junit.Test

class RenderPositionPredictorTest {
    private val origin=RenderCameraPose(44.0,7.0,0.0)
    @Test fun movesBetweenFixesWithoutResetOnSnapshots() {
        val p=RenderPositionPredictor()
        p.advance(origin,1000,1000,10.0,0.0,true)
        val a=p.advance(origin,1000,1250,10.0,0.0,true)
        val b=p.advance(origin,1000,1500,10.0,0.0,true)
        assertEquals(2.5,origin.distanceTo(a),0.01)
        assertEquals(5.0,origin.distanceTo(b),0.01)
    }
    @Test fun freshFixCorrectsSoftly() {
        val p=RenderPositionPredictor()
        p.advance(origin,1000,1000,10.0,0.0,true)
        val a=p.advance(origin,1000,1500,10.0,0.0,true)
        val newFix=origin.copy(lat=origin.lat+3.0/111195.0)
        val b=p.advance(newFix,1516,1516,10.0,0.0,true)
        assertTrue(a.distanceTo(b)<0.3)
    }
    @Test fun timeoutStopsPredictionAndRepeatedSnapshotsDoNotExtendIt() {
        val p=RenderPositionPredictor()
        p.advance(origin,1000,1000,10.0,0.0,true)
        var a=origin
        for(i in 1..16) a=p.advance(origin,1000,1000+i*100L,10.0,0.0,true)
        val b=p.advance(origin,1000,2800,10.0,0.0,true)
        assertEquals(16.0,origin.distanceTo(a),0.01)
        assertEquals(0.0,a.distanceTo(b),0.01)
        assertFalse(p.needsTick(2800,1000,10.0,true))
    }
    @Test fun fastMotionCannotCrossDiscontinuityGuard() {
        val p=RenderPositionPredictor()
        p.advance(origin,1000,1000,50.0,0.0,true)
        var a=origin
        for(i in 1..16) a=p.advance(origin,1000,1000+i*100L,50.0,0.0,true)
        assertTrue(origin.distanceTo(a) in 44.9..45.1)
        assertTrue(p.needsTick(2800,1000,50.0,false))
    }
    @Test fun stoppedBikeDoesNotDriftAndInvalidRouteResets() {
        val p=RenderPositionPredictor()
        p.advance(origin,1000,1000,0.0,0.0,true)
        assertEquals(origin,p.advance(origin,1000,1250,0.0,90.0,true))
        val moved=p.advance(origin,1000,1500,10.0,0.0,true)
        assertTrue(origin.distanceTo(moved)>0.0)
        assertEquals(origin,p.advance(origin,1000,1510,10.0,0.0,false))
    }
}
