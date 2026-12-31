package com.motogps.android.ble

import com.motogps.android.jni.MotoBLEConnectionStatus
import com.motogps.android.jni.MotoBLEProtocolCodec
import org.junit.Assert.*
import org.junit.Test

class Rc5BlePolicyTest {
    private val ready = MotoBLEConnectionStatus(2, 1, 1, 1, 19L, 123L, 182, 1000)

    @Test fun readyMustMatchTheCurrentSessionAndBothOffers() {
        assertTrue(BleReadyPolicy.valid(ready, 123L))
        assertTrue(BleReadyPolicy.matches(ready, ready.copy(), 123L))
        assertFalse(BleReadyPolicy.valid(ready, 124L))
        assertFalse(BleReadyPolicy.valid(ready.copy(minimumVersion = 2), 123L))
        assertFalse(BleReadyPolicy.valid(ready.copy(maxFrameSize = 12), 123L))
        assertFalse(BleReadyPolicy.valid(ready.copy(heartbeatIntervalMs = 0), 123L))
        assertFalse(BleReadyPolicy.matches(ready, ready.copy(capabilities = 3L), 123L))
        assertFalse(BleReadyPolicy.matches(ready, ready.copy(maxFrameSize = 20), 123L))
        assertFalse(BleReadyPolicy.matches(ready, ready.copy(heartbeatIntervalMs = 500), 123L))
        assertFalse(BleReadyPolicy.matches(ready, ready.copy(state = 2), 123L))
        assertFalse(BleReadyPolicy.matches(null, ready, 123L))
    }

    @Test fun displayProfileReferenceAndNineBitFlags() {
        val valid = { mhz: Int, flags: Int, page: Int -> MotoBLEProtocolCodec.validDisplayProfile(mhz, flags, page) }
        assertTrue(valid(30, 44, 0))
        assertTrue(valid(30, 256, 0))
        assertTrue(valid(30, 192, 0))
        assertFalse(valid(30, 32, 0))
        assertFalse(valid(30, 128, 0))
        assertFalse(valid(30, 272, 0))
        assertFalse(valid(30, 10, 0))
        assertFalse(valid(30, 512, 0))
        assertFalse(valid(40, 44, 0))
        assertFalse(valid(30, 44, 1))
    }

    @Test fun trafficWireNames() {
        val encode = { name: String -> MotoBLEProtocolCodec.trafficWireValue(name) }
        assertEquals(1, encode("free_flow"))
        assertEquals(1, encode("clear"))
        assertEquals(2, encode("slow"))
        assertEquals(3, encode("congested"))
        assertEquals(4, encode("severe"))
        assertEquals(0, encode("none"))
    }
}
