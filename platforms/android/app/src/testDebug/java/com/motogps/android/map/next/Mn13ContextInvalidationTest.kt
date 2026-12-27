package com.motogps.android.map.next

import com.motogps.android.viewmodel.AndroidRoadContextPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class Mn13ContextInvalidationTest {
    @Test fun lateAuditMismatchInvalidatesStationaryRenderAcrossBothSources() {
        val gate=Mn10Gate()
        assertEquals("next",gate.decide(0,true))
        assertTrue(AndroidRoadContextPolicy.visible(gate.blocked,0.0))
        // A temporary no-result does not call decide or latch a failure.
        assertTrue(AndroidRoadContextPolicy.visible(gate.blocked,0.0))
        assertEquals("cache_parity",gate.decide(1,false))
        assertFalse(AndroidRoadContextPolicy.visible(gate.blocked,0.0))
        assertEquals("blocked",gate.decide(0,true))
        assertFalse(AndroidRoadContextPolicy.visible(gate.blocked,0.0))
    }
}
