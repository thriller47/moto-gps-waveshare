package com.motogps.android.ble

import com.motogps.android.jni.*

/** E1b isolated sender policy. Single owner thread; not wired into GATT.
 * Caller must grant a logical-message boundary, allocate sequence there,
 * keep all fragments contiguous, and report final write or failure.
 * Times are monotonic milliseconds; callbacks from other connections ignored.
 */
internal class RenderTxPolicy {
    sealed interface Payload {
        data class Reset(val value:RenderReset):Payload
        data class Scene(val value:RenderScene):Payload
        data class Camera(val value:RenderCamera,val fixElapsedMs:Long?=null):Payload
    }
    data class Dispatch(val ticket:Long,val connection:Long,val payload:Payload,
        val queuedAt:Long?=null,val attempt:Int=1,val pairedCamera:Boolean=false)
    private data class Active(val dispatch:Dispatch,val attempt:Int,
        var sequence:Int=0,var writtenAt:Long?=null,var earlyStatus:Int?=null)
    private val validator=MotoBLEProtocolCodec()
    private var connection=0L
    private var session=0L
    private var epoch=0L
    private var serial=0L
    private var revision=0L
    private var committed:RenderIdentity?=null
    private var reset:Payload.Reset?=null
    private var scene:Payload.Scene?=null
    private var camera:Payload.Camera?=null
    // Keep the first matching camera for an in-flight scene separate from
    // the latest pending revision, so a newer offer cannot starve the pair.
    private var pairedCamera:Payload.Camera?=null
    private var pairedCameraQueuedAt:Long?=null
    private var active:Active?=null
    private var retry:Pair<Payload,Int>?=null
    private var nextTicket=0L
    private var ready=false
    private var stageCamera=false
    private var reuseRoads=false
    private var committedScene:RenderScene?=null
    private var sceneQueuedAt:Long?=null
    private var cameraQueuedAt:Long?=null
    var failure:String?=null
        private set

    fun connect(connection:Long,session:Long,mutualCapability:Boolean,frameSize:Int,stageCamera:Boolean=false,reuseRoads:Boolean=false) {
        disconnect()
        this.connection=connection
        this.session=session
        this.stageCamera=stageCamera
        this.reuseRoads=stageCamera && reuseRoads
        ready=connection>0 && session in 1L..0xffffffffL && mutualCapability && frameSize>=100
    }
    fun disconnect() {
        ready=false;stageCamera=false;reuseRoads=false;committedScene=null;connection=0;session=0;epoch=0;serial=0;revision=0
        committed=null;reset=null;scene=null;camera=null;active=null;retry=null;failure=null
        sceneQueuedAt=null;cameraQueuedAt=null;pairedCamera=null;pairedCameraQueuedAt=null
    }
    fun reset(value:RenderReset):Boolean {
        if(!ready || value.sessionId!=session || value.streamEpoch !in 1L..0xffffffffL ||
            value.streamEpoch<=epoch || value.reason !in 0..4) return false
        epoch=value.streamEpoch;revision=0;serial=0;committed=null;committedScene=null
        scene=null;camera=null;pairedCamera=null;pairedCameraQueuedAt=null;retry=null;reset=Payload.Reset(value)
        // Do not truncate an already dispatched message. Its completion
        // is drained, but cannot commit the now obsolete epoch.
        return true
    }
    fun scene(value:RenderScene,queuedAt:Long?=null):Boolean {
        val i=value.identity
        if(!ready || epoch==0L || i.sessionId!=session || i.streamEpoch!=epoch ||
            i.sceneRevision !in 1L..0xffffffffL || i.sceneRevision<=revision) return false
        if(value.mode!=1 || validator.renderScenePayload(value)==null) return false
        revision=i.sceneRevision
        // Copy caller-owned lists to prevent mutation while waiting for ACK.
        scene=Payload.Scene(value.copy(route=value.route.toList(),roads=value.roads.toList(),
            spans=value.spans.toList(),waypoints=value.waypoints.toList(),alerts=value.alerts.toList()))
        sceneQueuedAt=queuedAt
        camera=null
        return true
    }
    fun camera(value:RenderCamera,fixElapsedMs:Long?=null,queuedAt:Long?=null):Boolean {
        val pendingIdentity=scene?.value?.identity ?:
            (active?.dispatch?.payload as? Payload.Scene)?.value?.identity ?:
            (retry?.first as? Payload.Scene)?.value?.identity
        val identityAllowed=value.identity==committed ||
            (stageCamera && value.identity==pendingIdentity)
        if(!ready || !identityAllowed || value.identity.sceneRevision!=revision ||
            value.serial<=serial || validator.renderCameraPayload(value)==null) return false
        serial=value.serial
        val next=Payload.Camera(value,fixElapsedMs)
        val inFlight=(active?.dispatch?.payload as? Payload.Scene)?.value?.identity ?:
            (retry?.first as? Payload.Scene)?.value?.identity
        if(reuseRoads && (value.identity==inFlight || value.identity==pairedCamera?.value?.identity)) {
            pairedCamera=next;pairedCameraQueuedAt=queuedAt
        } else {
            camera=next;cameraQueuedAt=queuedAt
        }
        return true
    }
    private fun epochOf(p:Payload)=when(p) {
        is Payload.Reset->p.value.streamEpoch
        is Payload.Scene->p.value.identity.streamEpoch
        is Payload.Camera->p.value.identity.streamEpoch
    }
    private fun fail(reason:String) {
        failure=reason;ready=false;committed=null;committedScene=null;reset=null;scene=null;camera=null;pairedCamera=null;pairedCameraQueuedAt=null;active=null;retry=null
    }
    /** Side-effect-free hint for an idle GATT writer. ACK timeout/retry
     * is still driven by poll on the periodic watchdog. */
    fun hasImmediateWork():Boolean =
        ready && active==null && (reset!=null || retry!=null ||
            (reuseRoads && pairedCamera?.value?.identity?.let { it==committed }==true) ||
            scene!=null || camera?.value?.identity?.let { it==committed }==true)

    /** Call only when no legacy message is partially written. Legacy
     * heartbeat/control priority and fix-age-at-send belong to integration.
     */
    fun poll(now:Long,atBoundary:Boolean):Dispatch? {
        val a=active
        if(a!=null) {
            val written=a.writtenAt
            if(written!=null && now-written>=750) {
                active=null
                if(epochOf(a.dispatch.payload)==epoch) {
                    if(a.attempt>=2) fail("ack_timeout")
                    else retry=a.dispatch.payload to (a.attempt+1)
                }
            }
        }
        if(!ready || !atBoundary || active!=null) return null
        val pendingRetry=retry
        val p:Payload
        val attempt:Int
        var pairDispatch=false
        if(reset!=null) {p=reset!!;reset=null;attempt=1}
        else if(pendingRetry!=null) {p=pendingRetry.first;attempt=pendingRetry.second;retry=null}
        else if(reuseRoads && pairedCamera!=null && pairedCamera!!.value.identity==committed) {
            p=pairedCamera!!;pairedCamera=null;pairDispatch=true;attempt=1
        }
        else if(scene!=null) {
            val next=scene!!;p=next;scene=null;attempt=1
            if(reuseRoads) {
                pairedCamera=camera?.takeIf { it.value.identity==next.value.identity }
                pairedCameraQueuedAt=if(pairedCamera!=null) cameraQueuedAt else null
                if(pairedCamera!=null) camera=null
            }
        }
        else if(camera!=null && camera!!.value.identity==committed) {p=camera!!;camera=null;attempt=1}
        else return null
        val queuedAt=if(attempt!=1) null else when(p) {
            is Payload.Scene->sceneQueuedAt
            is Payload.Camera->if(pairDispatch) pairedCameraQueuedAt else cameraQueuedAt
            is Payload.Reset->null
        }
        val dispatch=Dispatch(++nextTicket,connection,p,queuedAt,attempt,pairDispatch)
        active=Active(dispatch,attempt)
        return dispatch
    }
    /** Compact only at dispatch against a fully ACKed immediate predecessor.
     * Pending/overwritten scenes never become a base. The payload kept by the
     * policy remains full, so a successful ACK commits the complete scene. */
    fun wireScene(dispatch:Dispatch):RenderScene? {
        val next=(dispatch.payload as? Payload.Scene)?.value ?: return null
        val prev=committedScene ?: return next
        if(!reuseRoads || prev.roads.isEmpty() || next.identity.sceneRevision<=1L ||
            prev.identity!=next.identity.copy(sceneRevision=next.identity.sceneRevision-1L) ||
            prev.min!=next.min || prev.max!=next.max || prev.roads!=next.roads || prev.spans!=next.spans)
            return next
        return next.copy(mode=3,roads=emptyList(),spans=emptyList())
    }
    fun discardUnencodedCamera(dispatch:Dispatch) {
        val a=active ?: return
        if(a.dispatch==dispatch && a.sequence==0 && dispatch.payload is Payload.Camera) active=null
    }
    fun encoded(dispatch:Dispatch,sequence:Int):Boolean {
        val a=active ?: return false
        if(a.dispatch!=dispatch || a.sequence!=0 || sequence !in 1..65535) return false
        a.sequence=sequence;return true
    }
    fun written(dispatch:Dispatch,success:Boolean,now:Long) {
        val a=active ?: return
        if(a.dispatch!=dispatch) return
        if(!success || a.sequence==0) {fail("write_failed");return}
        if(a.dispatch.payload is Payload.Camera || epochOf(a.dispatch.payload)!=epoch) {active=null;return}
        if(a.writtenAt!=null) return
        a.writtenAt=now
        a.earlyStatus?.let { if(it==0) complete(a) else fail("ack_rejected") }
    }
    fun ack(connection:Long,ack:MotoBLEAcknowledgement) {
        val a=active ?: return
        if(connection!=this.connection || a.sequence==0 || ack.acknowledgedSequence!=a.sequence ||
            ack.commandId!=0 || a.dispatch.payload is Payload.Camera) return
        if(epochOf(a.dispatch.payload)!=epoch) return
        if(a.writtenAt==null) {a.earlyStatus=ack.status;return}
        if(ack.status!=0) fail("ack_rejected") else complete(a)
    }
    private fun complete(a:Active) {
        val p=a.dispatch.payload
        if(p is Payload.Scene) { committed=p.value.identity;committedScene=p.value }
        active=null
    }
}
