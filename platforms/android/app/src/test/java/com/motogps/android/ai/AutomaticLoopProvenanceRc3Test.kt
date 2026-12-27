package com.motogps.android.ai

import com.motogps.android.viewmodel.PlaceSearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticLoopProvenanceRc3Test {
    @Test fun serviceLoopBaseMarksOnlyGeneratedAnchors() {
        val origin=44.5 to 7.5
        val required=PlaceSearchResult("Alba","","",44.7,8.0)
        val automatic=MotoAiRouteMapper.buildCircularBaseStops(origin,100)
        assertTrue(automatic.isNotEmpty())
        assertTrue(automatic.all { it.automaticRouteHint })
        val constrained=MotoAiRouteMapper.buildCircularBaseStops(origin,100,mandatoryStops=listOf(required))
        assertEquals(required,constrained.first())
        assertFalse(constrained.first().automaticRouteHint)
        assertTrue(constrained.drop(1).isNotEmpty())
        assertTrue(constrained.drop(1).all { it.automaticRouteHint })
    }
}
