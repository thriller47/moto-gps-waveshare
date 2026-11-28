package com.motogps.android.ai

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class MotoAudioRecorderTest {
    @Test fun wrapsPcmBytesWithCanonical44ByteWavHeader() {
        val pcm = ByteArray(3200) { (it % 127).toByte() }
        val wav = MotoAudioRecorder.wrapPcmAsWav(pcm)

        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(36 + pcm.size, buf.getInt(4))
        assertEquals(16, buf.getInt(16)) // fmt chunk size
        assertEquals(1.toShort(), buf.getShort(20)) // PCM format
        assertEquals(1.toShort(), buf.getShort(22)) // mono
        assertEquals(16000, buf.getInt(24)) // sample rate
        assertEquals(32000, buf.getInt(28)) // byte rate = 16000 * 1 * 2
        assertEquals(2.toShort(), buf.getShort(32)) // block align
        assertEquals(16.toShort(), buf.getShort(34)) // bits per sample
        assertEquals(pcm.size, buf.getInt(40)) // data subchunk size

        for (i in pcm.indices) {
            assertEquals(pcm[i], wav[44 + i])
        }
    }

    @Test fun limitsMaxPcmBytesTo25SecondsAt16kHzMono16Bit() {
        assertEquals(25, MotoAudioRecorder.MAX_DURATION_SECONDS)
        assertEquals(16_000 * 2 * 25, MotoAudioRecorder.MAX_PCM_BYTES)
    }
}
