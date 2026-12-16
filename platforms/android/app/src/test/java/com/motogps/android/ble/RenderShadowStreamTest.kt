package com.motogps.android.ble

import com.motogps.android.jni.*
import com.motogps.android.viewmodel.LocalRenderFrame
import org.junit.Assert.*
import org.junit.Test

class RenderShadowStreamTest {
    private val point=GeoPointE6(44000000,7000000)
    private val points=listOf(point,GeoPointE6(44001000,7000000))
    private val route=MotoBLERouteGeometry(routeToken=4,routeGeneration=5,totalPointCount=2,
        viewOrigin=point,points=points)
    private val map=MotoBLEMapScene(viewOrigin=point,roads=listOf(MotoBLEMapRoadPolyline(3,points)))
    private val nav=MotoBLENavigationSnapshot("navigating","online","navigation","continue","clear",
        true,true,false,false,false,false,4,5,0,0,100,10,0,100,360,50,0,10,0,0,"")
    private val frame=LocalRenderFrame(nav,point,points,emptyList(),positionFixElapsedMs=1000)
    private val alert=MotoBLESpeedAlert(0,0)
    private fun stream(factor:Double=1.0)=RenderShadowStream {
        object:RenderStreamZoom {
            override fun update(frame:LocalRenderFrame,route:MotoBLERouteGeometry)=factor
            override fun close() {}
        }
    }
    private fun complete(s:RenderShadowStream,d:RenderTxPolicy.Dispatch,seq:Int,now:Long) {
        assertTrue(s.tx.encoded(d,seq))
        s.tx.written(d,true,now)
        s.tx.ack(2,MotoBLEAcknowledgement(seq,0,0))
    }
    @Test fun negotiatedShadowUsesRealFixAgeAndAckOrder() {
        val s=stream()
        s.connect(2,7,true,182)
        s.route(route);s.map(map)
        assertNull(s.offer(frame,alert,1100))
        val reset=s.tx.poll(1100,true)!!
        assertTrue(reset.payload is RenderTxPolicy.Payload.Reset)
        assertNull(s.tx.poll(1100,true))
        complete(s,reset,1,1100)
        val scene=s.tx.poll(1100,true)!!
        assertTrue(scene.payload is RenderTxPolicy.Payload.Scene)
        complete(s,scene,2,1100)
        assertNull(s.offer(frame,alert,1300))
        val camera=s.tx.poll(1300,true)!!
        assertTrue(camera.payload is RenderTxPolicy.Payload.Camera)
        val codec=MotoBLEProtocolCodec()
        val ptr=codec.nativeInit(182)
        try {
            val encoded=s.frames(codec,ptr,camera,1450)
            assertEquals(1,encoded.size)
            val bytes=encoded[0]
            // Header10 + payload revision1 + identity20 + serial4.
            val i=35
            assertEquals(450,(bytes[i].toInt() and 255) or ((bytes[i+1].toInt() and 255) shl 8))
            assertTrue(s.frames(codec,ptr,camera,2501).isEmpty())
        } finally {codec.nativeDestroy(ptr)}
    }
    @Test fun sharedPoseGeometryBypassesCameraThrottle() {
        val s=stream()
        s.connect(2,7,true,182,sharedPose=true)
        s.route(route);s.map(map)
        assertNull(s.offer(frame,alert,1100))
        complete(s,s.tx.poll(1100,true)!!,1,1100)
        complete(s,s.tx.poll(1100,true)!!,2,1100)
        val initial=s.tx.poll(1100,true)!!
        assertTrue(initial.payload is RenderTxPolicy.Payload.Camera)
        complete(s,initial,3,1100)
        val changed=route.copy(points=listOf(point,GeoPointE6(44000900,7000000)))
        s.route(changed)
        assertNull(s.offer(frame,alert,1150))
        val replacement=s.tx.poll(1150,true)!!
        assertEquals(2L,(replacement.payload as RenderTxPolicy.Payload.Scene).value.identity.sceneRevision)
        complete(s,replacement,4,1150)
        val camera=s.tx.poll(1150,true)!!.payload as RenderTxPolicy.Payload.Camera
        assertEquals(2L,camera.value.identity.sceneRevision)
    }
    @Test fun stalePairedCameraDoesNotBlockFreshSceneAtSameBoundary() {
        val s=stream()
        s.connect(2,7,true,182,sharedPose=true,reuseRoads=true)
        s.route(route);s.map(map)
        assertNull(s.offer(frame,alert,1100))
        complete(s,s.tx.poll(1100,true)!!,1,1100)
        val first=s.tx.poll(1100,true)!!
        s.route(route.copy(points=listOf(point,GeoPointE6(44000900,7000000))))
        assertNull(s.offer(frame.copy(positionFixElapsedMs=2300),alert,2400))
        complete(s,first,2,2450)
        val old=s.tx.poll(2501,true)!!
        assertTrue(old.pairedCamera)
        val codec=MotoBLEProtocolCodec()
        val ptr=codec.nativeInit(182)
        try {
            assertTrue(s.frames(codec,ptr,old,2501).isEmpty())
            s.tx.discardUnencodedCamera(old)
            assertTrue(s.tx.hasImmediateWork())
            val next=s.tx.poll(2501,true)!!
            assertTrue(s.frames(codec,ptr,next,2501).isNotEmpty())
            complete(s,next,3,2501)
            val camera=s.tx.poll(2501,true)!!
            assertTrue(camera.pairedCamera)
            assertTrue(s.frames(codec,ptr,camera,2501).isNotEmpty())
        } finally {codec.nativeDestroy(ptr)}
    }

    @Test fun dynamicZoomIsEncodedAndClosedOnDisconnect() {
        var closed=0
        val s=RenderShadowStream {
            object:RenderStreamZoom {
                override fun update(frame:LocalRenderFrame,route:MotoBLERouteGeometry):Double {
                    assertEquals(points,route.points)
                    return 3.58
                }
                override fun close() {closed++}
            }
        }
        s.connect(2,7,true,182)
        s.route(route);s.map(map)
        assertNull(s.offer(frame,alert,1100))
        complete(s,s.tx.poll(1100,true)!!,1,1100)
        complete(s,s.tx.poll(1100,true)!!,2,1100)
        assertNull(s.offer(frame,alert,1300))
        val value=(s.tx.poll(1300,true)!!.payload as RenderTxPolicy.Payload.Camera).value
        assertEquals(3,value.flags)
        assertEquals(kotlin.math.round(0.44*466.0/360.0*3.58*4096).toInt(),value.scaleQ12)
        assertEquals(3.58,s.lastZoom!!,0.0001)
        s.disconnect()
        assertEquals(1,closed)
        assertNull(s.lastZoom)
    }

    @Test fun nativeManeuverFlagIsPreservedEvenAtOneX() {
        val s=RenderShadowStream {
            object:RenderStreamZoom {
                override fun update(frame:LocalRenderFrame,route:MotoBLERouteGeometry)=1.0
                override val maneuverZoomActive=true
                override fun close() {}
            }
        }
        s.connect(2,7,true,182)
        s.route(route);s.map(map)
        assertNull(s.offer(frame,alert,1100))
        complete(s,s.tx.poll(1100,true)!!,1,1100)
        complete(s,s.tx.poll(1100,true)!!,2,1100)
        assertNull(s.offer(frame,alert,1300))
        val value=(s.tx.poll(1300,true)!!.payload as RenderTxPolicy.Payload.Camera).value
        assertEquals(3,value.flags)
        assertEquals(2333,value.scaleQ12)
    }

    @Test fun unavailableZoomDoesNotSendSceneOrPretendOneX() {
        val s=RenderShadowStream {
            object:RenderStreamZoom {
                override fun update(frame:LocalRenderFrame,route:MotoBLERouteGeometry):Double?=null
                override fun close() {}
            }
        }
        s.connect(2,7,true,182);s.route(route);s.map(map)
        assertEquals("zoom_unavailable",s.offer(frame,alert,1100))
        assertNull(s.tx.poll(1100,true))
    }

    @Test fun noCapabilityOrInsufficientMtuNoStream() {
        val s=stream()
        for((cap,mtu) in listOf(false to 182,true to 20)) {
            s.connect(2,7,cap,mtu)
            s.route(route);s.map(map);s.offer(frame,alert,1100)
            assertNull(s.tx.poll(1100,true))
        }
    }
    @Test fun outOfEnvelopeDoesNotResetRepeatedly() {
        val s=stream()
        s.connect(2,7,true,182);s.route(route);s.map(map)
        val distant=frame.copy(origin=GeoPointE6(44005000,7000000))
        assertEquals("coverage_exit",s.offer(distant,alert,1100))
        assertNull(s.tx.poll(1100,true))
        assertEquals("coverage_exit",s.offer(distant,alert,1300))
        assertNull(s.tx.poll(1300,true))
    }
}
