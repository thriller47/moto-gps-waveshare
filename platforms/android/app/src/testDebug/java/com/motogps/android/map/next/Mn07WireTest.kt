package com.motogps.android.map.next

import org.junit.Assert.*
import org.junit.Test

class Mn07WireTest {
    private fun hex(s: String)=s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val wire=hex("4d4e3037010000000100000000000000020000000200000002000000000000000300000000000000ffffffff0200000003000000fcffffff")

    @Test fun exactCppVector() {
        val records=parseMnBinary(wire)
        assertEquals(1,records.size)
        assertEquals(1L,records[0].way)
        assertEquals(listOf(MnPoint(-1,2,2),MnPoint(3,-4,3)),records[0].points())
        assertEquals("1\t2,3,\t-1,2\t3,-4\n",mnBinaryToText(wire))
        assertEquals(parseMnText(mnBinaryToText(wire))[0].points(),records[0].points())
    }
    @Test fun unalignedIdsRemainReadableUntilSelection() {
        val unaligned=hex("4d4e3037010000002a0000000000000003000000020000000000000000000000ffffffffffffffff1100000000000000fbfffffffeffffff0500000002000000")
        assertEquals("42\t0,18446744073709551615,17,\t-5,-2\t5,2\n",mnBinaryToText(unaligned))
        assertEquals(42L,parseMnBinary(unaligned)[0].way)
        assertTrue(runCatching { parseMnBinary(unaligned)[0].points() }.isFailure)
        assertTrue(parseMnBinary(hex("4d4e303700000000")).isEmpty())
    }
    @Test fun malformedWireFailsClosed() {
        for(bad in listOf(byteArrayOf(),wire.copyOf(wire.size-1),wire+byteArrayOf(0),
            wire.copyOf().apply { this[0]=0 },
            wire.copyOf().apply { this[4]=127;this[5]=127 },
            wire.copyOf().apply { this[16]=(-1).toByte();this[17]=(-1).toByte();this[18]=(-1).toByte();this[19]=(-1).toByte() }))
            assertTrue(runCatching { parseMnBinary(bad) }.isFailure)
    }
}
