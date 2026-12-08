package com.motogps.android.ui

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.motogps.android.diagnostics.DiagnosticLog
import com.motogps.android.viewmodel.LocalRenderFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.StateFlow

internal data class FusedCameraHeading(val routeToken: Long,val routeGeneration: Long,
                                       val degrees: Double)

internal fun hasGameRotationSensor(context: Context): Boolean =
    (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)
        ?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)!=null

/**
 * This listener belongs exclusively to the visible Android navigation map.
 * Sensor callbacks, frame collection and watchdog are main-thread confined.
 * No update is sent to NavigationViewModel, routing or BLE.
 */
private class AndroidCameraHeadingController(
    private val publish: (FusedCameraHeading?) -> Unit
) : SensorEventListener {
    private val fusion=RelativeHeadingFusion()
    private var frame: LocalRenderFrame?=null
    private var moving=false
    private var active=false
    private var previous=FloatArray(9)
    private var current=FloatArray(9)
    private var hasMatrix=false
    private var lastSensorMs=0L
    private var sourceActive=false
    private var lastLogMs=0L
    private var sampleCount=0

    fun start() {
        active=true
        reset()
    }
    fun stop() {
        active=false
        frame=null
        reset()
    }
    private fun reset() {
        moving=false
        hasMatrix=false
        lastSensorMs=0L
        fusion.reset()
        output(null)
    }
    fun update(next: LocalRenderFrame?) {
        if(!active) return
        val old=frame
        frame=next
        val s=next?.snapshot
        val usable=s!=null && s.stateName=="navigating" &&
            s.hasFix && !s.gnssStale && !s.offRoute && s.speedDeciKPH>=72
        val changed=old?.snapshot?.routeToken!=s?.routeToken ||
            old?.snapshot?.routeGeneration!=s?.routeGeneration
        if(changed || !usable) reset()
        moving=usable
        if(moving) refresh()
    }
    private fun output(value: FusedCameraHeading?) {
        val valid=value!=null
        if(valid!=sourceActive) {
            sourceActive=valid
            DiagnosticLog.event("ANDROID_HEADING_SOURCE",
                if(valid) "game_vector_gps" else "gps_fallback")
        }
        publish(value)
    }
    fun refresh() {
        if(!active || !moving) return
        val f=frame ?: return
        val now=SystemClock.elapsedRealtime()
        f.courseFix?.let { fusion.anchor(it.elapsedMs,it.headingDeg,now) }
        val value=fusion.heading(now)
        output(value?.let { FusedCameraHeading(f.snapshot.routeToken,
            f.snapshot.routeGeneration,it) })
        if(now-lastLogMs>=5000L) {
            DiagnosticLog.event("ANDROID_HEADING",
                "source=${if(value!=null) "fusion" else "gps"} samples_5s=$sampleCount " +
                "course_age_ms=${f.courseFix?.let { now-it.elapsedMs } ?: -1L} " +
                "sensor_age_ms=${if(lastSensorMs>0) now-lastSensorMs else -1L}")
            lastLogMs=now
            sampleCount=0
        }
    }
    override fun onSensorChanged(event: SensorEvent) {
        if(!active || !moving || event.sensor.type!=Sensor.TYPE_GAME_ROTATION_VECTOR) return
        val ms=event.timestamp/1_000_000L
        if(ms<=lastSensorMs) return
        SensorManager.getRotationMatrixFromVector(current,event.values)
        if(current.any { !it.isFinite() }) {
            reset()
            return
        }
        val delta=if(hasMatrix) RelativeHeadingFusion.clockwiseYawDelta(previous,current) else 0.0
        lastSensorMs=ms
        val swap=previous
        previous=current
        current=swap
        hasMatrix=true
        fusion.sample(ms,delta)
        sampleCount++
        refresh()
    }
    override fun onAccuracyChanged(sensor: Sensor?,accuracy: Int) = Unit
}

@Composable
internal fun rememberAndroidCameraHeading(feed: StateFlow<LocalRenderFrame?>,
                                          enabled: Boolean): State<FusedCameraHeading?> {
    val context=LocalContext.current
    val owner=LocalLifecycleOwner.current
    val result=remember { mutableStateOf<FusedCameraHeading?>(null) }
    val controller=remember { AndroidCameraHeadingController { result.value=it } }
    val manager=remember(context) { context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager }
    val sensor=remember(manager) { manager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) }
    DisposableEffect(enabled,manager,sensor,owner,feed) {
        var registered=false
        fun stop() {
            if(registered) manager?.unregisterListener(controller)
            registered=false
            controller.stop()
        }
        fun start() {
            if(!enabled || manager==null || sensor==null || registered) return
            controller.start()
            registered=manager.registerListener(controller,sensor,10_000)
            if(registered) controller.update(feed.value)
            else controller.stop()
        }
        val observer=LifecycleEventObserver { _,event ->
            when(event) {
                Lifecycle.Event.ON_RESUME -> start()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> stop()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        if(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) start()
        onDispose {
            owner.lifecycle.removeObserver(observer)
            stop()
        }
    }
    LaunchedEffect(feed,enabled) {
        if(enabled) feed.collect { controller.update(it) }
    }
    LaunchedEffect(enabled) {
        if(enabled) while(isActive) {
            delay(100)
            controller.refresh()
        }
    }
    return result
}
