package com.motogps.android.ble
import com.motogps.android.jni.*
import org.junit.Assert.*
import org.junit.Test

class RenderTxPolicyTest {
    private val id=RenderIdentity(7,1,1,9,1)
    private val scene=RenderScene(id,1,RenderPoint(-10,-10),RenderPoint(10,10),
        listOf(RenderPoint(0,0),RenderPoint(1,1)),emptyList(),emptyList())
    private fun start()=RenderTxPolicy().apply {connect(2,7,true,182);assertTrue(reset(RenderReset(7,1,3)))}
    private fun finish(p:RenderTxPolicy,d:RenderTxPolicy.Dispatch,seq:Int) {
        assertTrue(p.encoded(d,seq));p.written(d,true,0);p.ack(2,MotoBLEAcknowledgement(seq,0,0))
    }
    @Test fun gateAndOrdering() {
        val p=start();assertTrue(p.scene(scene));assertNull(p.poll(0,false))
        val r=p.poll(0,true)!!;assertTrue(r.payload is RenderTxPolicy.Payload.Reset)
        assertNull(p.poll(0,true));finish(p,r,1)
        val s=p.poll(0,true)!!;assertTrue(s.payload is RenderTxPolicy.Payload.Scene)
        finish(p,s,2)
        val c=RenderCamera(id,1,0,RenderPoint(0,0),0,4096,3728,4059)
        assertTrue(p.camera(c));assertTrue(p.camera(c.copy(serial=2)))
        assertEquals(2L,(p.poll(0,true)!!.payload as RenderTxPolicy.Payload.Camera).value.serial)
    }
    @Test fun sharedPoseStagesLatestCameraUntilMatchingAck() {
        val p=RenderTxPolicy()
        p.connect(2,7,true,182,stageCamera=true)
        assertTrue(p.reset(RenderReset(7,1,3)))
        assertTrue(p.scene(scene))
        val c=RenderCamera(id,1,0,RenderPoint(0,0),0,4096,3728,4059)
        assertTrue(p.camera(c,1000))
        finish(p,p.poll(0,true)!!,1)
        val old=p.poll(0,true)!!
        assertTrue(old.payload is RenderTxPolicy.Payload.Scene)
        val nextId=id.copy(sceneRevision=2)
        assertTrue(p.scene(scene.copy(identity=nextId)))
        assertFalse(p.camera(c.copy(serial=2)))
        assertTrue(p.camera(c.copy(identity=nextId,serial=3),1100))
        finish(p,old,2)
        val next=p.poll(0,true)!!
        assertEquals(nextId,(next.payload as RenderTxPolicy.Payload.Scene).value.identity)
        assertNull(p.poll(0,true))
        finish(p,next,3)
        val camera=p.poll(0,true)!!.payload as RenderTxPolicy.Payload.Camera
        assertEquals(nextId,camera.value.identity)
        assertEquals(1100L,camera.fixElapsedMs)
    }
    @Test fun routeOnlyRequiresAckedConsecutiveIdenticalRoads() {
        val p=RenderTxPolicy()
        p.connect(2,7,true,182,stageCamera=true,reuseRoads=true)
        assertTrue(p.reset(RenderReset(7,1,3)))
        val full=scene.copy(roads=scene.route,spans=listOf(RenderSpan(0,2,3)))
        assertTrue(p.scene(full))
        finish(p,p.poll(0,true)!!,1)
        val first=p.poll(0,true)!!
        assertEquals(1,p.wireScene(first)!!.mode)
        finish(p,first,2)
        val second=full.copy(identity=id.copy(sceneRevision=2),route=listOf(RenderPoint(0,0),RenderPoint(2,2)))
        assertTrue(p.scene(second))
        val d=p.poll(0,true)!!
        assertEquals(3,p.wireScene(d)!!.mode)
        assertTrue(p.wireScene(d)!!.roads.isEmpty())
        finish(p,d,3)
        assertTrue(p.scene(second.copy(identity=id.copy(sceneRevision=4))))
        val gap=p.poll(0,true)!!
        assertEquals(1,p.wireScene(gap)!!.mode)
        finish(p,gap,4)
        assertTrue(p.scene(second.copy(identity=id.copy(sceneRevision=5),
            roads=listOf(RenderPoint(0,0),RenderPoint(3,3)))))
        assertEquals(1,p.wireScene(p.poll(0,true)!!)!!.mode)
    }
    @Test fun pairedCameraWinsOverNewerSceneOnlyAfterAck() {
        val p=RenderTxPolicy()
        p.connect(2,7,true,182,stageCamera=true,reuseRoads=true)
        assertTrue(p.reset(RenderReset(7,1,3)))
        val c=RenderCamera(id,1,0,RenderPoint(0,0),0,4096,3728,4059)
        assertTrue(p.scene(scene));assertTrue(p.camera(c,1000,1010))
        finish(p,p.poll(0,true)!!,1)
        val first=p.poll(0,true)!!
        val nextId=id.copy(sceneRevision=2)
        assertTrue(p.scene(scene.copy(identity=nextId)))
        assertTrue(p.camera(c.copy(identity=nextId,serial=2),1100))
        assertNull(p.poll(0,true)) // no camera before scene ACK
        finish(p,first,2)
        val paired=p.poll(0,true)!!
        assertEquals(id,(paired.payload as RenderTxPolicy.Payload.Camera).value.identity)
        assertEquals(1010L,paired.queuedAt)
        assertTrue(paired.pairedCamera)
        finish(p,paired,3)
        val second=p.poll(0,true)!!
        assertEquals(nextId,(second.payload as RenderTxPolicy.Payload.Scene).value.identity)
        finish(p,second,4)
        val next=p.poll(0,true)!!
        assertEquals(nextId,(next.payload as RenderTxPolicy.Payload.Camera).value.identity)
    }
    @Test fun pairedCameraSurvivesSceneAckRetry() {
        val p=RenderTxPolicy()
        p.connect(2,7,true,182,stageCamera=true,reuseRoads=true)
        assertTrue(p.reset(RenderReset(7,1,3)))
        val c=RenderCamera(id,1,0,RenderPoint(0,0),0,4096,3728,4059)
        assertTrue(p.scene(scene));assertTrue(p.camera(c,1000))
        finish(p,p.poll(0,true)!!,1)
        val first=p.poll(0,true)!!
        assertTrue(p.encoded(first,2));p.written(first,true,0)
        val retry=p.poll(750,true)!!
        assertEquals(first.payload,retry.payload)
        val nextId=id.copy(sceneRevision=2)
        assertTrue(p.scene(scene.copy(identity=nextId)))
        assertTrue(p.camera(c.copy(identity=nextId,serial=2),1100))
        assertTrue(p.encoded(retry,3));p.written(retry,true,750)
        p.ack(2,MotoBLEAcknowledgement(2,0,0))
        assertNull(p.poll(750,true))
        p.ack(2,MotoBLEAcknowledgement(3,0,0))
        val pair=p.poll(750,true)!!
        assertTrue(pair.pairedCamera)
        assertEquals(id,(pair.payload as RenderTxPolicy.Payload.Camera).value.identity)
    }
    @Test fun pairedCameraDiscardAndResetDoNotBlockNewScenes() {
        val p=RenderTxPolicy()
        p.connect(2,7,true,182,stageCamera=true,reuseRoads=true)
        assertTrue(p.reset(RenderReset(7,1,3)))
        val c=RenderCamera(id,1,0,RenderPoint(0,0),0,4096,3728,4059)
        assertTrue(p.scene(scene));assertTrue(p.camera(c,1000))
        finish(p,p.poll(0,true)!!,1)
        finish(p,p.poll(0,true)!!,2)
        val stale=p.poll(0,true)!!
        p.discardUnencodedCamera(stale)
        val nextId=id.copy(sceneRevision=2)
        assertTrue(p.scene(scene.copy(identity=nextId)))
        assertTrue(p.camera(c.copy(identity=nextId,serial=2),2000))
        finish(p,p.poll(0,true)!!,3)
        assertTrue(p.reset(RenderReset(7,2,3)))
        finish(p,p.poll(0,true)!!,4)
        assertNull(p.poll(0,true))
    }
    @Test fun immediateWorkOnlyAfterMatchingAckAndNeverDuringActiveWrite() {
        val p=RenderTxPolicy()
        p.connect(2,7,true,182,stageCamera=true,reuseRoads=true)
        assertFalse(p.hasImmediateWork())
        assertTrue(p.reset(RenderReset(7,1,3)))
        assertTrue(p.scene(scene))
        val c=RenderCamera(id,1,0,RenderPoint(0,0),0,4096,3728,4059)
        assertTrue(p.camera(c,1000))
        assertTrue(p.hasImmediateWork())
        finish(p,p.poll(0,true)!!,1)
        assertTrue(p.hasImmediateWork())
        val first=p.poll(0,true)!!
        assertFalse(p.hasImmediateWork())
        assertTrue(p.encoded(first,2))
        p.ack(2,MotoBLEAcknowledgement(2,0,0)) // early ACK
        assertFalse(p.hasImmediateWork())
        p.written(first,true,20)
        assertTrue(p.hasImmediateWork())
        val nextId=id.copy(sceneRevision=2)
        assertTrue(p.scene(scene.copy(identity=nextId)))
        assertTrue(p.camera(c.copy(identity=nextId,serial=2),2000))
        val stale=p.poll(2501,true)!!
        assertTrue(stale.pairedCamera)
        assertFalse(p.hasImmediateWork())
        p.discardUnencodedCamera(stale)
        assertTrue(p.hasImmediateWork())
        val next=p.poll(2501,true)!!
        assertEquals(nextId,(next.payload as RenderTxPolicy.Payload.Scene).value.identity)
        assertFalse(p.hasImmediateWork())
        p.disconnect()
        assertFalse(p.hasImmediateWork())
    }
    @Test fun immediateWorkWaitsForLateAckWithoutChangingRetryDeadline() {
        val p=start()
        val reset=p.poll(0,true)!!
        assertTrue(p.encoded(reset,1))
        p.written(reset,true,50)
        assertTrue(p.scene(scene))
        assertFalse(p.hasImmediateWork())
        p.ack(3,MotoBLEAcknowledgement(1,0,0))
        assertFalse(p.hasImmediateWork())
        assertNull(p.poll(799,true))
        p.ack(2,MotoBLEAcknowledgement(1,0,0))
        assertTrue(p.hasImmediateWork())
    }
    @Test fun timeoutAndOldAck() {
        val p=start();val r=p.poll(0,true)!!;assertTrue(p.encoded(r,1));p.written(r,true,0)
        assertNull(p.poll(749,true));val retry=p.poll(750,true)!!
        assertEquals(r.payload,retry.payload);assertTrue(p.encoded(retry,2))
        p.ack(2,MotoBLEAcknowledgement(1,0,0));p.written(retry,true,750)
        assertNull(p.poll(1500,true));assertEquals("ack_timeout",p.failure)
    }
    @Test fun legacyAndDisconnect() {
        val p=RenderTxPolicy();p.connect(2,7,false,182)
        assertFalse(p.reset(RenderReset(7,1,3)));assertNull(p.poll(0,true))
        p.connect(2,7,true,20);assertFalse(p.reset(RenderReset(7,1,3)))
        p.connect(2,7,true,182);assertTrue(p.reset(RenderReset(7,1,3)))
        val old=p.poll(0,true)!!;p.disconnect();p.written(old,false,0)
        assertNull(p.failure);assertNull(p.poll(0,true))
    }
    @Test fun resetDrainsActiveAndRejectsDuplicateAck() {
        val p=start();val r=p.poll(0,true)!!;assertTrue(p.encoded(r,1))
        assertTrue(p.reset(RenderReset(7,2,3)));assertNull(p.poll(0,true))
        p.written(r,true,0);val next=p.poll(0,true)!!
        assertTrue(p.encoded(next,2));p.written(next,true,0)
        p.ack(2,MotoBLEAcknowledgement(2,4,0));assertEquals("ack_rejected",p.failure)
    }
}
