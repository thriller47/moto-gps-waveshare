package com.motogps.android.map.next

import org.junit.Assert.*
import org.junit.Test

class Mn05dCodecTest {
    private val golden="04ffd3d4ab0180aaea55feffffffffffffffff0180a8a9d702ffd3d4ab01fbffffffffffffffff010000028daeebac01aa8ba256fcffffff3f"
    private fun hex(s: String)=s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun exactPythonGoldenVector() {
        assertEquals(listOf(
            MnPoint(-180000000,90000000,Long.MAX_VALUE),
            MnPoint(180000000,-90000000,1),
            MnPoint(180000000,-90000000,2),
            MnPoint(-1234567,456789,8589934592L)
        ),decodeMn05d(hex(golden)))
    }

    @Test fun packedAttributesPreserveAllFields() {
        for(cls in 0..3) for(speed in listOf(5,50,90,140)) for(known in 0..1)
            for(layer in -9..9) for(junction in 0..2) {
                val value=cls or (speed shl 2) or (known shl 10) or ((layer+9) shl 11) or (junction shl 16)
                assertEquals(MnAttrs(cls,speed,known==1,layer,junction,true),unpackMnAttrs(value,true))
                assertEquals(MnAttrs(cls,speed,known==1,layer,junction,false),unpackMnAttrs(value,false))
            }
    }

    @Test fun malformedGeometryFailsClosed() {
        val valid=hex(golden)
        for(bad in listOf(byteArrayOf(), valid.copyOf(valid.size-1), valid+byteArrayOf(0),
            hex("02000000000000"),hex("8200")+valid.copyOfRange(1,valid.size),
            hex("02ffffffffffffffffffff00000000000000000000"))) {
            assertTrue(runCatching { decodeMn05d(bad) }.isFailure)
        }
        for(bad in listOf(-1,0,1 shl 18,3 shl 16))
            assertTrue(runCatching { unpackMnAttrs(bad,false) }.isFailure)
    }
}
