package com.motogps.android.jni

import org.junit.Assert.*
import org.junit.Test

class RenderOffloadCodecTest {
    private val id=RenderIdentity(0x12345678,2,3,4,5)
    private val scene=RenderScene(id,1,RenderPoint(-800,-400),RenderPoint(800,400),
        listOf(RenderPoint(-8,0),RenderPoint(8,16)),
        listOf(RenderPoint(-32768,32767),RenderPoint(10,-20)),
        listOf(RenderSpan(0,2,3)),listOf(RenderWaypoint(0,RenderPoint(8,16))),listOf(RenderPoint(20,-30)))
    private val camera=RenderCamera(id,6,250,RenderPoint(-8,16),35999,4096,3728,4059,0,3)
    private val reset=RenderReset(0x12345678,2,3)
    private fun hex(b:ByteArray)=b.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun frames(b:Array<ByteArray>)=b.joinToString(";") { hex(it) }
    @Test fun goldenPayloadsAndFrames() {
        val c=MotoBLEProtocolCodec()
        assertEquals("01785634120200000003000000040000000500000001e0fc70fe200390010202010101f8ff0000080010000080ff7f0a00ecff00020300080010001400e2ff",hex(c.renderScenePayload(scene)!!))
        assertEquals("b7011607010000003f0001785634120200000003000000040000000500000001e0fc70fe200390010202010101f8ff0000080010000080ff7f0a00ecff00020300080010001400e2ffd332",frames(c.encodeRenderScene(c.nativeInit(182),scene)))
        assertEquals("b7011605010000003f0001785634120200003aa3;b7011604010008003f00000300000004000001a2;b7011604010010003f00000500000001e0fc0dfa;b7011604010018003f0070fe2003900102025a50;b7011604010020003f00010101f8ff000008899e;b7011604010028003f000010000080ff7f0aee54;b7011604010030003f0000ecff00020300081ccf;b7011606010038003f000010001400e2ffe58b",frames(c.encodeRenderScene(c.nativeInit(20),scene)))
        assertEquals("01785634120200000003000000040000000500000006000000fa00f8ff10009f8c0010900edb0f0003",hex(c.renderCameraPayload(camera)!!))
        assertEquals("b701170301000000290001785634120200000003000000040000000500000006000000fa00f8ff10009f8c0010900edb0f00037c79",frames(c.encodeRenderCamera(c.nativeInit(182),camera)))
        assertEquals("b701170101000000290001785634120200008577;b70117000100080029000003000000040000be76;b701170001001000290000050000000600000395;b701170001001800290000fa00f8ff10009f97de;b70117000100200029008c0010900edb0f00cdf0;b7011702010028002900032513",frames(c.encodeRenderCamera(c.nativeInit(20),camera)))
        assertEquals("01785634120200000003",hex(c.renderResetPayload(reset)!!))
        assertEquals("b7011807010000000a00017856341202000000034968",frames(c.encodeRenderReset(c.nativeInit(182),reset)))
        assertEquals("b7011805010000000a000178563412020000ef1d;b7011806010008000a000003a631",frames(c.encodeRenderReset(c.nativeInit(20),reset)))
    }
    @Test fun modeCapabilitiesAreSeparateAndLegacyUnchanged() {
        val c=MotoBLEProtocolCodec()
        val ptr=c.nativeInit(182)
        try {
            fun caps(frame:ByteArray):Long {
                // Header10 + revision, role, state, min/max version.
                return (0..3).fold(0L) { v,i -> v or
                    ((frame[15+i].toLong() and 255L) shl (8*i)) }
            }
            for(mode in 0..2) {
                val expected=19L or when(mode) {
                    1 -> MotoBLEProtocolCodec.CAPABILITY_RENDER_SHADOW
                    2 -> MotoBLEProtocolCodec.CAPABILITY_RENDER_PARITY_TRIAL or MotoBLEProtocolCodec.CAPABILITY_RENDER_ROAD_REUSE
                    else -> 0L
                }
                assertEquals(expected,caps(c.nativeEncodePhoneStarting(ptr,7,mode==1,mode==2).single()))
                assertEquals(expected,caps(c.nativeEncodePhoneReady(ptr,7,mode==1,mode==2).single()))
                assertEquals(0L,expected and MotoBLEProtocolCodec.CAPABILITY_RENDER_OFFLOAD_V1)
            }
        } finally { c.nativeDestroy(ptr) }
    }
    @Test fun strictBounds() {
        val c=MotoBLEProtocolCodec()
        val full=scene.copy(route=List(24){RenderPoint(0,0)},roads=List(192){RenderPoint(0,0)},
            spans=List(24){RenderSpan(it*8,8,3)},waypoints=List(9){RenderWaypoint(it,RenderPoint(0,0))})
        assertEquals(1020,c.renderScenePayload(full)!!.size)
        assertNull(c.renderScenePayload(full.copy(roads=full.roads+RenderPoint(0,0))))
        assertNull(c.renderScenePayload(scene.copy(spans=listOf(RenderSpan(1,2,3)))))
        assertNull(c.renderScenePayload(scene.copy(min=scene.max)))
        assertNull(c.renderScenePayload(scene.copy(mode=2)))
        assertNull(c.renderScenePayload(scene.copy(mode=3)))
        val delta=scene.copy(mode=3,roads=emptyList(),spans=emptyList())
        assertNotNull(c.renderScenePayload(delta))
        assertEquals(4*scene.roads.size+3*scene.spans.size,
            c.renderScenePayload(scene)!!.size-c.renderScenePayload(delta)!!.size)
        assertNull(c.renderScenePayload(delta.copy(route=emptyList())))
        assertNull(c.renderScenePayload(scene.copy(waypoints=scene.waypoints+scene.waypoints)))
        assertNull(c.renderScenePayload(scene.copy(route=listOf(RenderPoint(32768,0),RenderPoint(0,0)))))
        assertNull(c.renderCameraPayload(camera.copy(flags=4)))
        assertNull(c.renderCameraPayload(camera.copy(fixAgeMs=1501)))
        assertNull(c.renderResetPayload(reset.copy(streamEpoch=0)))
    }
}
