package com.motogps.android

import com.motogps.android.routing.RouteTimeProfile
import org.junit.Assert.*
import org.junit.Test

class RouteTimeProfileTest {
    @Test fun unequalStepSpeedsDoNotUseGlobalAverage() {
        val p=RouteTimeProfile.build(2000.0,180,listOf(
            RouteTimeProfile.Span(0.0,1000.0,120.0),
            RouteTimeProfile.Span(1000.0,2000.0,60.0)))
        assertEquals(180L,p.remainingSeconds(2000))
        assertEquals(120L,p.remainingSeconds(1500))
        assertEquals(60L,p.remainingSeconds(1000))
        assertEquals(30L,p.remainingSeconds(500))
        assertEquals(0L,p.remainingSeconds(0))
    }
    @Test fun repeatedUpdatesNeverDecayAtSamePosition() {
        val p=RouteTimeProfile.build(1000.0,120,emptyList())
        repeat(100) { assertEquals(60L,p.remainingSeconds(500)) }
        assertEquals(120L,p.remainingSeconds(1200))
        assertEquals(0L,p.remainingSeconds(-1))
    }
    @Test fun zeroLengthMarkersAndLegBoundaryDoNotDoubleCount() {
        val p=RouteTimeProfile.build(2000.0,200,listOf(
            RouteTimeProfile.Span(0.0,1000.0,75.0),
            RouteTimeProfile.Span(1000.0,1000.0,0.0),
            RouteTimeProfile.Span(1000.0,2000.0,25.0),
            RouteTimeProfile.Span(2000.0,2000.0,0.0)))
        assertEquals(200L,p.remainingSeconds(2000))
        assertEquals(50L,p.remainingSeconds(1000))
        assertEquals(25L,p.remainingSeconds(500))
    }
    @Test fun invalidCoverageFallsBackToOriginalTotal() {
        for(steps in listOf(
            listOf(RouteTimeProfile.Span(100.0,1000.0,20.0)),
            listOf(RouteTimeProfile.Span(0.0,800.0,60.0),
                RouteTimeProfile.Span(700.0,1000.0,10.0)),
            listOf(RouteTimeProfile.Span(0.0,1000.0,Double.NaN)),
            listOf(RouteTimeProfile.Span(0.0,1000.0,0.0)))) {
            assertEquals(50L,RouteTimeProfile.build(1000.0,100,steps).remainingSeconds(500))
        }
    }
    @Test fun recalculatedRouteHasIndependentTotalAndProgress() {
        val a=RouteTimeProfile.build(1000.0,100,emptyList())
        val b=RouteTimeProfile.build(2000.0,300,emptyList())
        assertEquals(20L,a.remainingSeconds(200))
        assertEquals(300L,b.remainingSeconds(2000))
        assertEquals(150L,b.remainingSeconds(1000))
    }
}
