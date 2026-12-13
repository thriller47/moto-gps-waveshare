package com.motogps.android.ble

import com.motogps.android.jni.*
import com.motogps.android.viewmodel.LocalRenderFrame
import com.motogps.android.viewmodel.RenderOffloadProducer

/** Experimental transport for bit19 shadow or bit20 frame parity trial.
 * All calls are serialized by the manager's write queue monitor. Legacy
 * messages always win at logical-message boundaries. These candidates have
 * NO geographic proof or autonomous renderer authorization. Bit20 permits
 * display only after an independent receiver-side full-frame comparison.
 */
internal interface RenderStreamZoom : AutoCloseable {
    fun update(frame:LocalRenderFrame,route:MotoBLERouteGeometry):Double?
    val maneuverZoomActive:Boolean? get()=null
}

private class NativeRenderStreamZoom : RenderStreamZoom {
    private val session=MotoRenderScene.ZoomSession(geometryAware=false)
    override fun update(frame:LocalRenderFrame,route:MotoBLERouteGeometry):Double? {
        if(!session.available || route.points.size !in 2..24) return null
        // Use the same measured origin and bounded route window as the
        // legacy geometry message. Keep the actual camera centre separate.
        // Neither the Android-only local-bend detector nor the screen's
        // extra stabilizer belongs to the qualified ESP32 zoom profile.
        // Local IMU/prediction can still differ: receiver parity stays strict.
        return session.update(frame.snapshot,route.viewOrigin,route.points)
            .takeIf { it.isFinite() && it in 1.0..4.0 }
    }
    override val maneuverZoomActive:Boolean get()=session.maneuverZoomActive
    override fun close()=session.close()
}

internal class RenderShadowStream(
    private val zoomFactory:()->RenderStreamZoom = { NativeRenderStreamZoom() }
) {
    private var zoom:RenderStreamZoom?=null
    private var zoomUnavailable=false

    private fun releaseZoom() {
        val old=zoom
        zoom=null
        try {old?.close()} catch (_:LinkageError) { /* experimental JNI unavailable */ }
    }
    private fun zoomFor(frame:LocalRenderFrame,route:MotoBLERouteGeometry):Double? {
        if(zoomUnavailable) return null
        return try {
            val engine=zoom ?: zoomFactory().also { zoom=it }
            engine.update(frame,route)?.takeIf {it.isFinite() && it in 1.0..4.0}?.also {
                lastZoomActive=engine.maneuverZoomActive
            }
        } catch (_:LinkageError) {
            releaseZoom()
            zoomUnavailable=true
            null
        }
    }
    var lastBuildUs:Long?=null
        private set
    var lastZoom:Double?=null
        private set
    private var lastZoomActive:Boolean?=null
    val tx=RenderTxPolicy()
    private var producer=RenderOffloadProducer()
    private var session=0L
    private var epoch=0L
    private var armed=false
    private var token=0L
    private var generation=0L
    private var lastOffer=Long.MIN_VALUE
    private var sharedPose=false
    private var geometryDirty=false
    private var route:MotoBLERouteGeometry?=null
    private var map:MotoBLEMapScene?=null
    var enabled=false
        private set

    fun connect(connection:Long,session:Long,capability:Boolean,frameSize:Int,sharedPose:Boolean=false,reuseRoads:Boolean=false) {
        disconnect()
        enabled=capability && frameSize>=100 && session in 1L..0xffffffffL
        this.session=session
        this.sharedPose=sharedPose
        tx.connect(connection,session,enabled,frameSize,stageCamera=sharedPose,reuseRoads=reuseRoads)
    }
    fun disconnect() {
        releaseZoom();zoomUnavailable=false;lastZoom=null;lastZoomActive=null
        tx.disconnect();producer=RenderOffloadProducer();enabled=false;session=0;epoch=0
        armed=false;token=0;generation=0;lastOffer=Long.MIN_VALUE;route=null;map=null
        sharedPose=false;geometryDirty=false
    }
    fun route(value:MotoBLERouteGeometry) {
        if(enabled) {
            val old=route
            if(old==null || old.routeToken!=value.routeToken || old.routeGeneration!=value.routeGeneration ||
                old.coordinateSystem!=value.coordinateSystem || old.points!=value.points ||
                old.waypointMarkers!=value.waypointMarkers) geometryDirty=true
            route=value
        }
    }
    fun map(value:MotoBLEMapScene) {
        if(enabled) {
            val old=map
            if(old==null || old.viewOrigin!=value.viewOrigin || old.radiusM!=value.radiusM ||
                old.coordinateSystem!=value.coordinateSystem || old.roads!=value.roads ||
                old.buildings!=value.buildings) geometryDirty=true
            map=value
        }
    }

    private fun reset(reason:Int):Boolean {
        if(epoch>=0xffffffffL) {enabled=false;return false}
        epoch++
        return tx.reset(RenderReset(session,epoch,reason))
    }
    private fun invalidate(reason:Int):String? {
        releaseZoom();lastZoom=null;lastZoomActive=null
        if(!armed) return null
        armed=false
        return if(reset(reason)) "reset_$reason" else "reset_failed"
    }

    /** Called after the corresponding legacy snapshot and alert were queued.
     * Dynamic native shared zoom, computed at the bounded camera offer rate.
     * Use only bounded legacy windows; no fake coverage or itinerary.
     */
    fun offer(frame:LocalRenderFrame?,alert:MotoBLESpeedAlert,now:Long):String? {
        lastBuildUs=null
        if(!enabled || tx.failure!=null) return null
        val f=frame ?: return invalidate(0)
        val s=f.snapshot
        if(s.stateName!="navigating" || !s.hasFix || s.gnssStale ||
            s.offRoute || s.routeRequestInFlight || !s.hasDestination) return invalidate(0)
        if(armed && (s.routeToken!=token || s.routeGeneration!=generation)) {
            invalidate(1)
            route=route?.takeIf { it.routeToken==s.routeToken && it.routeGeneration==s.routeGeneration }
        }
        if(lastOffer!=Long.MIN_VALUE && now-lastOffer<200 && !(sharedPose && geometryDirty)) return null
        lastOffer=now
        val r=route?.takeIf { it.routeToken==s.routeToken && it.routeGeneration==s.routeGeneration }
            ?: return invalidate(4)
        val m=map ?: return invalidate(4)
        val factor=zoomFor(f,r)
        if(factor==null) {
            invalidate(4)
            return "zoom_unavailable"
        }
        lastZoom=factor
        // Do not repeatedly reset an empty or out-of-envelope stream.
        // Build against the next epoch first, then arm only on success.
        val nextEpoch=if(armed) epoch else epoch+1
        val buildStart=System.nanoTime()
        val result=producer.buildShadow(RenderOffloadProducer.Input(session,nextEpoch,
            f,r,m,alert,RenderOffloadProducer.Coverage(m.viewOrigin,m.radiusM.toDouble()),factor,now,lastZoomActive))
        lastBuildUs=(System.nanoTime()-buildStart)/1000L
        return when(result) {
            is RenderOffloadProducer.Output.Legacy -> {
                // Coverage here is only the diagnostic position envelope.
                invalidate(4)
                result.reason
            }
            is RenderOffloadProducer.Output.Candidate -> {
                if(!armed) {
                    if(!reset(3)) return "reset_failed"
                    token=s.routeToken;generation=s.routeGeneration;armed=true
                }
                result.scene?.let {
                    if(!tx.scene(it,now)) {invalidate(4);return "scene_rejected"}
                }
                geometryDirty=false
                // Bit20 stages the newest camera immediately, but the sender
                // still waits for the matching scene ACK before dispatch.
                tx.camera(result.camera,result.fixElapsedMs,now)
                null
            }
        }
    }

    fun frames(codec:MotoBLEProtocolCodec,ptr:Long,d:RenderTxPolicy.Dispatch,now:Long):Array<ByteArray> =
        when(val p=d.payload) {
            is RenderTxPolicy.Payload.Reset -> codec.encodeRenderReset(ptr,p.value)
            is RenderTxPolicy.Payload.Scene -> codec.encodeRenderScene(ptr,tx.wireScene(d) ?: p.value)
            is RenderTxPolicy.Payload.Camera -> {
                val age=p.fixElapsedMs?.let { now-it } ?: -1L
                if(age !in 0L..1500L) emptyArray()
                else codec.encodeRenderCamera(ptr,p.value.copy(fixAgeMs=age.toInt()))
            }
        }
}
