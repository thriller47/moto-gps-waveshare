package com.motogps.android.ble

import com.motogps.android.jni.MotoBLEProtocolCodec
import com.motogps.android.jni.MotoBLEAcknowledgement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaypointCommandGateTest {
    private val codec = MotoBLEProtocolCodec()
    private val command = byteArrayOf(1,21,42,0,0,0,0,0,0,5,0,0,0)
    private fun frame(bytes: ByteArray, offset: Int, flags: Int, seq: Int = 123): ByteArray {
        val out = byteArrayOf(0x4d,1,0x20,flags.toByte(),seq.toByte(),(seq shr 8).toByte(),
            offset.toByte(),0,13,0) + bytes + byteArrayOf(0,0)
        out[0] = MotoBLEProtocolCodec.FRAME_MAGIC
        out[1] = MotoBLEProtocolCodec.PROTOCOL_VERSION
        val crc = MotoBLEProtocolCodec.crc16CcittFalse(out, out.size - 2)
        out[out.lastIndex-1] = crc.toByte()
        out[out.lastIndex] = (crc shr 8).toByte()
        return out
    }

    @Test fun duplicateAfterCompletedRerouteAcksButSkipsOnlyOnce() {
        for (size in listOf(20,64)) {
            val ptr = codec.nativeInit(size)
            try {
                val gate = WaypointCommandGate()
                gate.begin()
                val epoch = gate.epoch
                val pending = mutableListOf("A","B","C")
                for (i in 0..2) {
                    val t = 100L + i*750L
                    val inbound = if (size == 20) {
                        assertFalse(codec.nativePushDeviceFrame(ptr, frame(command.copyOfRange(0,8),0,13),t).complete)
                        codec.nativePushDeviceFrame(ptr, frame(command.copyOfRange(8,13),8,14),t+1)
                    } else codec.nativePushDeviceFrame(ptr, frame(command,0,15),t)
                    val cmd = requireNotNull(inbound.command)
                    assertTrue(cmd.ackReq)
                    val result = gate.receive(epoch,cmd)
                    if (result == WaypointCommandGate.Decision.DELIVER) pending.removeAt(0)
                    assertEquals(if (i==0) WaypointCommandGate.Decision.DELIVER else WaypointCommandGate.Decision.DUPLICATE,result)
                    val status = if (i==0) 0 else 4
                    val ack = codec.nativeEncodeAck(ptr,cmd.sequence,status,cmd.commandId).single()
                    assertEquals(0,ack[3].toInt() and MotoBLEProtocolCodec.ACK_REQUESTED)
                    assertEquals(MotoBLEAcknowledgement(123,status,42),
                        codec.nativePushDeviceFrame(ptr,ack,t+2).ack)
                }
                assertEquals(listOf("B","C"),pending)
                val cmd = requireNotNull(codec.nativePushDeviceFrame(ptr,frame(command,0,15),3000).command)
                assertEquals(WaypointCommandGate.Decision.DELIVER,gate.receive(epoch,cmd.copy(commandId=43)))
                gate.begin()
                assertEquals(WaypointCommandGate.Decision.STALE,gate.receive(epoch,cmd))
                assertEquals(WaypointCommandGate.Decision.DELIVER,gate.receive(gate.epoch,cmd))
            } finally { codec.nativeDestroy(ptr) }
        }
    }

    @Test fun rejectsInconsistentAckFlagAndRecovers() {
        val ptr = codec.nativeInit(20)
        try {
            codec.nativePushDeviceFrame(ptr,frame(command.copyOfRange(0,8),0,13),100)
            assertNull(codec.nativePushDeviceFrame(ptr,frame(command.copyOfRange(8,13),8,10),101).command)
            codec.nativePushDeviceFrame(ptr,frame(command.copyOfRange(0,8),0,13),200)
            assertTrue(codec.nativePushDeviceFrame(ptr,frame(command.copyOfRange(8,13),8,14),201).command!!.ackReq)
        } finally { codec.nativeDestroy(ptr) }
    }
}
