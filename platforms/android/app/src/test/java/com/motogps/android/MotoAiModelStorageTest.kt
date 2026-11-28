package com.motogps.android

import com.motogps.android.ai.MotoAiModelStorage
import org.junit.Assert.*
import org.junit.Test

class MotoAiModelStorageTest {
    @Test fun freeSpaceCheckAccountsForExistingPartialDownload() {
        val threeGb = MotoAiModelStorage.MIN_REQUIRED_FREE_BYTES
        assertFalse(MotoAiModelStorage.hasEnoughStorageSpace(availableBytes = threeGb - 1L, existingTempBytes = 0L))
        assertTrue(MotoAiModelStorage.hasEnoughStorageSpace(availableBytes = threeGb, existingTempBytes = 0L))

        val twoGb = 2L * 1024L * 1024L * 1024L
        val oneGb = 1L * 1024L * 1024L * 1024L
        assertTrue(MotoAiModelStorage.hasEnoughStorageSpace(availableBytes = oneGb, existingTempBytes = twoGb))
        assertFalse(MotoAiModelStorage.hasEnoughStorageSpace(availableBytes = oneGb - 1L, existingTempBytes = twoGb))
    }

    @Test fun parsesPartialAndUnsatisfiedContentRangeHeaders() {
        val parsed = MotoAiModelStorage.parsePartialContentRange("bytes 1024-2047/4096")
        assertNotNull(parsed)
        assertEquals(1024L, parsed!!.startByte)
        assertEquals(2047L, parsed.endByte)
        assertEquals(4096L, parsed.totalBytes)

        val unknownTotal = MotoAiModelStorage.parsePartialContentRange("bytes 0-511/*")
        assertNotNull(unknownTotal)
        assertNull(unknownTotal!!.totalBytes)

        assertNull(MotoAiModelStorage.parsePartialContentRange("bytes 500-100/1000"))
        assertNull(MotoAiModelStorage.parsePartialContentRange("invalid"))

        assertEquals(2588147712L, MotoAiModelStorage.parseUnsatisfiedContentRangeTotal("bytes */2588147712"))
        assertNull(MotoAiModelStorage.parseUnsatisfiedContentRangeTotal("bytes 0-10/20"))
    }

    @Test fun validatesValhallaRouteJsonSchema() {
        val validRoundTrip = """
            {"destination":null,"avoid_highways":true,"curvy_level":"high","is_round_trip":true,"max_duration_min":120}
        """.trimIndent()
        assertTrue(MotoAiModelStorage.isValidRouteJson(validRoundTrip))

        val validDestination = """
            {"destination":"Passo dello Stelvio","avoid_highways":true,"curvy_level":"medium","is_round_trip":false,"max_duration_min":null}
        """.trimIndent()
        assertTrue(MotoAiModelStorage.isValidRouteJson(validDestination))

        assertFalse(MotoAiModelStorage.isValidRouteJson("```json\n$validDestination\n```"))
        assertFalse(MotoAiModelStorage.isValidRouteJson("""{"destination":"Stelvio","avoid_highways":true,"curvy_level":"extreme","is_round_trip":false,"max_duration_min":null}"""))
        assertFalse(MotoAiModelStorage.isValidRouteJson("""{"destination":"Stelvio"}"""))
    }
}
