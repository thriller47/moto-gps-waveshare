package com.motogps.android.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.motogps.android.jni.GeoPointE6
import com.motogps.android.jni.MotoRenderScene
import com.motogps.android.map.MapRoadSegment
import com.motogps.android.viewmodel.LocalRenderFrame
import com.motogps.android.viewmodel.LocalMapMarker
import com.motogps.android.viewmodel.LocalMarkerKind
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first

private data class MetricLayer(val segments: FloatArray, val path: Path)
private data class MetricScene(val route: MetricLayer, val roads: List<MetricLayer>)

/** Scratch arrays are draw-thread owned and grown only when necessary.
 * Group by perspective width to avoid one Canvas command per segment. */
private class ScreenLineScratch {
    private var projected=FloatArray(0)
    private var bins=Array(4) { FloatArray(0) }
    private val counts=IntArray(4)
    private val widths=floatArrayOf(0.25f,0.50f,0.85f,1.25f)
    private val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap=android.graphics.Paint.Cap.ROUND
        style=android.graphics.Paint.Style.STROKE
    }
    fun draw(canvas: android.graphics.Canvas, layer: MetricLayer,
             correction: RenderCameraCorrection, ppm: Float, viewport: RenderViewport,
             optics: FloatArray, color: Int, stroke: Float,
             cut: RenderRouteCut = RenderRouteCut()) {
        val n=layer.segments.size
        if(n==0 || cut.offset>=n) return
        if(projected.size<n/4*5) projected=FloatArray(n/4*5)
        if(bins[0].size<n) bins=Array(4) { FloatArray(n) }
        counts.fill(0)
        val count=MotoRenderScene.screenSegments(layer.segments,projected,
            correction.dx,correction.dy,correction.rotation,ppm,
            viewport.anchorX,viewport.anchorY,viewport.width.toFloat(),viewport.height.toFloat(),
            maxOf(12f,stroke*2f),optics,cut.offset,cut.fraction)
        for(i in 0 until count step 5) {
            val weight=projected[i+4]
            val bin=when {
                weight<0.375f -> 0
                weight<0.675f -> 1
                weight<1.05f -> 2
                else -> 3
            }
            val offset=counts[bin]
            projected.copyInto(bins[bin],offset,i,i+4)
            counts[bin]=offset+4
        }
        paint.color=color
        for(i in widths.indices) {
            if(counts[i]==0) continue
            paint.strokeWidth=maxOf(1f,stroke*widths[i])
            canvas.drawLines(bins[i],0,counts[i],paint)
        }
    }
}
/** Small upright badges; draw after roads/route and before the rider. */
private class MapMarkerPainter {
    private val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textAlign=android.graphics.Paint.Align.CENTER
        typeface=android.graphics.Typeface.DEFAULT_BOLD
    }
    private val camera=android.graphics.Path()
    fun draw(canvas: android.graphics.Canvas,marker: LocalMapMarker,
             p: RenderMapMarkerProjection.Point,density: Float) {
        val isCamera=marker.kind==LocalMarkerKind.CAMERA_ACTIVE ||
            marker.kind==LocalMarkerKind.CAMERA_CONTEXT
        val r=(if(isCamera) 12f else 14f)*density*p.scale
        val x=p.x;val y=p.y
        paint.style=android.graphics.Paint.Style.FILL
        paint.color=0xFF303539.toInt()
        canvas.drawCircle(x,y,r+1.3f*density,paint)
        paint.color=when(marker.kind) {
            LocalMarkerKind.ARRIVAL -> 0xFF2D8CF0.toInt()
            LocalMarkerKind.CAMERA_CONTEXT -> 0xFF79C6E8.toInt()
            else -> 0xFFE6C84F.toInt()
        }
        canvas.drawCircle(x,y,r,paint)
        paint.color=if(marker.kind==LocalMarkerKind.ARRIVAL) 0xFFFFFFFF.toInt() else 0xFF161A1C.toInt()
        if(isCamera) {
            canvas.drawRoundRect(x-r*0.60f,y-r*0.36f,x+r*0.18f,y+r*0.36f,
                r*0.12f,r*0.12f,paint)
            camera.reset()
            camera.moveTo(x+r*0.12f,y-r*0.16f)
            camera.lineTo(x+r*0.58f,y-r*0.43f)
            camera.lineTo(x+r*0.58f,y+r*0.43f)
            camera.lineTo(x+r*0.12f,y+r*0.16f)
            camera.close()
            canvas.drawPath(camera,paint)
        } else {
            paint.textSize=r*1.25f
            val baseline=y-(paint.ascent()+paint.descent())*0.5f
            canvas.drawText(marker.label,x,baseline,paint)
        }
    }
}

private data class ProjectedFrame(val input: LocalRenderFrame, val scene: MetricScene?,
                                  val viewport: RenderViewport, val zoom: Double = 1.0) {
    val pose = RenderCameraPose(input.origin.latitudeE6 / 1e6,
        input.origin.longitudeE6 / 1e6, input.snapshot.headingCentiDegrees / 100.0)
    fun sameRoute(other: ProjectedFrame): Boolean =
        input.snapshot.routeToken == other.input.snapshot.routeToken &&
            input.snapshot.routeGeneration == other.input.snapshot.routeGeneration
}
private data class AnimatedRenderFrame(val projected: ProjectedFrame, val pose: RenderCameraPose,
                                       val zoom: Double = projected.zoom)

private fun RenderGeometryIndex.layer(pose: RenderCameraPose, radius: Double,
                                      fromProgressM: Double = 0.0): MetricLayer? {
    val segments = MotoRenderScene.projectMetricSegments(pose.lat,pose.lon,
        pose.heading,radius,candidates(pose,radius,fromProgressM)) ?: return null
    if (segments.size % 4 != 0) return null
    return MetricLayer(segments,Path().apply {
        for (i in segments.indices step 4) {
            moveTo(segments[i],segments[i+1])
            lineTo(segments[i+2],segments[i+3])
        }
    })
}

@Composable
fun LiveRenderOffload(feed: StateFlow<LocalRenderFrame?>, modifier: Modifier = Modifier,
                      night: Boolean = true, fullScreen: Boolean = false,
                      perspectivePercent: Int = 0, gyroHeading: Boolean = true) {
    val background = if (night) Color(0xFF141719) else Color(0xFFF4F3EF)
    val roadColor = if (night) Color(0xFF555B60) else Color(0xFFB4B8BA)
    val foreground = if (night) Color.White else Color(0xFF182020)
    val input by feed.collectAsState()
    val fusedHeading = rememberAndroidCameraHeading(feed,gyroHeading)
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val viewport = remember(bounds,fullScreen) { RenderViewport(bounds.width,bounds.height,fullScreen) }
    // The branch's 2.5D homography is applied after D1 pose correction, so
    // curved/rotated geometry stays aligned and the rider remains fixed.
    val optics = remember(viewport, perspectivePercent) {
        if (perspectivePercent == 0 || viewport.width <= 0 || viewport.height <= 0) null
        else try {
            MotoRenderScene.perspective(viewport.shortSide, viewport.anchorY,
                viewport.height.toFloat(), perspectivePercent)?.takeIf { it.size == 3 && it[0] > 0f }
        } catch (e: LinkageError) { null }
    }
    val scratch = remember { ScreenLineScratch() }
    val markerPainter=remember { MapMarkerPainter() }
    val routePaint=remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color=0xFF39D675.toInt()
        strokeCap=android.graphics.Paint.Cap.ROUND
        style=android.graphics.Paint.Style.STROKE
    } }
    val projected by produceState<ProjectedFrame?>(null, feed, viewport, perspectivePercent) {
        value = null
        if (viewport.width <= 0 || viewport.height <= 0) return@produceState
        var routeSource: List<GeoPointE6>? = null
        var roadsSource: List<MapRoadSegment>? = null
        var routeIndex = RenderGeometryIndex.build(emptyList())
        var roadIndexes = List(4) { RenderGeometryIndex.build(emptyList()) }
        val zoomSession = try { MotoRenderScene.ZoomSession() } catch (e: LinkageError) { null }
        val zoomStabilizer=RenderZoomStabilizer()
        try {
        feed.collect { frame ->
            value = if (frame == null) {
                null
            } else withContext(Dispatchers.Default) {
                val snapshot = frame.snapshot
                val pose = RenderCameraPose(frame.origin.latitudeE6 / 1e6,
                    frame.origin.longitudeE6 / 1e6, snapshot.headingCentiDegrees / 100.0)
                val free=snapshot.stateName=="free"
                val zoom = if(free) FreeMapZoom.target(snapshot.speedDeciKPH)
                    else zoomStabilizer.update(snapshot,
                        zoomSession?.update(snapshot,frame.origin,frame.zoomWindow) ?: 1.0)
                val scene = if (!snapshot.hasFix || snapshot.gnssStale ||
                    (!free && frame.fullRoute.size < 2)) null
                else {
                    if (routeSource !== frame.fullRoute) {
                        routeIndex = RenderGeometryIndex.build(listOf(frame.fullRoute))
                        routeSource = frame.fullRoute
                    }
                    if (roadsSource !== frame.roads) {
                        val grouped = frame.roads.groupBy { it.roadClass }
                        roadIndexes = List(4) { cls ->
                            RenderGeometryIndex.build(grouped[cls].orEmpty().map { it.points })
                        }
                        roadsSource = frame.roads
                    }
                    // Full route, not the BLE lookahead: retain up to 6 km
                    // for the compressed far field even at 250%.
                    val radius = if (perspectivePercent > 0) maxOf(viewport.queryRadiusM,6000.0)
                        else viewport.queryRadiusM
                    try {
                        val from=if(snapshot.stateName=="arrived" || free) Double.POSITIVE_INFINITY
                            else frame.matchedShapeProgressM ?: 0.0
                        val route = routeIndex.layer(pose,radius,from)
                        val roads = roadIndexes.map { it.layer(pose,radius) }
                        if (route == null || roads.any { it == null }) null
                        else MetricScene(route, roads.filterNotNull())
                    } catch (e: LinkageError) {
                        null
                    }
                }
                ProjectedFrame(frame,scene,viewport,zoom)
            }
        }
        } finally { zoomSession?.close() }
    }
    val frame = projected
    val current = input
    val sameRoute = frame != null && current != null &&
        frame.input.snapshot.routeToken == current.snapshot.routeToken &&
        frame.input.snapshot.routeGeneration == current.snapshot.routeGeneration
    val scene = if (sameRoute && current.snapshot.hasFix &&
        !current.snapshot.gnssStale && frame.viewport == viewport) frame.scene else null
    val motion = remember { mutableStateOf<AnimatedRenderFrame?>(null) }
    val usable = scene != null
    val latestTarget = rememberUpdatedState(if (usable) frame else null)
    // One display-clock follower. Geometry refreshes rebase the cached
    // scene without restarting the camera animation or freezing its heading.
    LaunchedEffect(perspectivePercent) {
        com.motogps.android.diagnostics.DiagnosticLog.event("RENDER_ANDROID_MODE","perspective_percent=$perspectivePercent")
    }
    LaunchedEffect(viewport,perspectivePercent,gyroHeading) {
        fun fusedFor(target: ProjectedFrame): Double? = fusedHeading.value?.takeIf {
            gyroHeading &&
            it.routeToken==target.input.snapshot.routeToken &&
                it.routeGeneration==target.input.snapshot.routeGeneration &&
                RenderCameraPolicy.canFuse(target.input.snapshot)
        }?.degrees
        val predictor=RenderPositionPredictor()
        fun speed(target: ProjectedFrame)=target.input.snapshot.speedDeciKPH/36.0
        fun canPredict(target: ProjectedFrame): Boolean =
            RenderCameraPolicy.canTrack(target.input.snapshot)
        var lastNs=0L
        while(isActive) {
            val next=latestTarget.value
            val previous=motion.value
            if(next==null) {
                motion.value=null
                predictor.reset()
                lastNs=0L
                snapshotFlow { latestTarget.value }.first { it!=null }
                continue
            }
            val nextPose=next.pose.copy(heading=fusedFor(next) ?: next.pose.heading)
            if(previous==null || !previous.projected.sameRoute(next) ||
                previous.projected.viewport!=next.viewport ||
                previous.pose.distanceTo(next.pose)>RenderCameraPose.RESET_DISTANCE_M) {
                predictor.reset()
                predictor.advance(next.pose,next.input.positionFixElapsedMs,SystemClock.elapsedRealtime(),
                    speed(next),nextPose.heading,canPredict(next))
                motion.value=AnimatedRenderFrame(next,nextPose)
                lastNs=0L
                continue
            }
            val needsPositionTick=predictor.needsTick(SystemClock.elapsedRealtime(),
                next.input.positionFixElapsedMs,speed(next),canPredict(next))
            // After a bounded GPS outage, keep the last predicted position
            // rather than springing backwards to the old measured fix.
            if(!needsPositionTick && previous.pose.heading==nextPose.heading && previous.zoom==next.zoom) {
                if(previous.projected!==next) motion.value=AnimatedRenderFrame(next,previous.pose,previous.zoom)
                lastNs=0L
                val initialHeading=fusedFor(next)
                snapshotFlow { latestTarget.value to fusedFor(next) }
                    .first { (newTarget,newHeading) -> newTarget!==next || newHeading!=initialHeading }
                continue
            }
            val now=withFrameNanos { it }
            val target=latestTarget.value ?: continue
            val fused=fusedFor(target)
            val targetPose=target.pose.copy(heading=fused ?: target.pose.heading)
            val dt=if(lastNs==0L) 1.0/60.0 else (now-lastNs)/1e9
            lastNs=now
            if(!previous.projected.sameRoute(target) ||
                previous.projected.viewport!=target.viewport ||
                previous.pose.distanceTo(target.pose)>RenderCameraPose.RESET_DISTANCE_M) {
                predictor.reset()
                predictor.advance(target.pose,target.input.positionFixElapsedMs,SystemClock.elapsedRealtime(),
                    speed(target),targetPose.heading,canPredict(target))
                motion.value=AnimatedRenderFrame(target,targetPose)
                lastNs=0L
            } else {
                val followed=previous.pose.follow(targetPose,dt)
                val displayHeading=fused ?: followed.heading
                val predicted=predictor.advance(target.pose,target.input.positionFixElapsedMs,
                    SystemClock.elapsedRealtime(),speed(target),displayHeading,canPredict(target))
                // Position prediction is display-only, and heading fusion
                // remains independent of the geometry worker.
                motion.value=AnimatedRenderFrame(target,predicted.copy(heading=displayHeading),
                    RenderCameraPose.followZoom(previous.zoom,target.zoom,dt))
            }
        }
    }
    Box(modifier.background(background).clipToBounds().onSizeChanged { bounds = it },
        contentAlignment = Alignment.Center) {
        if (scene == null) {
            // During a viewport or route change never draw the previous geometry.
            // Delay only the transient geometry label. Actual GPS warnings stay immediate.
            val stale = current?.snapshot?.gnssStale == true
            val noFix = current?.snapshot?.hasFix == false
            if (stale || noFix) {
                Text(if (stale) "GPS non aggiornato" else "Attesa GPS", color = foreground)
            } else {
                var showWait by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    kotlinx.coroutines.delay(250L)
                    showWait = true
                }
                if (showWait) Text("Attesa geometrie GPS", color = foreground)
            }
        } else {
            Canvas(Modifier.fillMaxSize()) {
                val latest = requireNotNull(frame)
                val displayed = motion.value?.takeIf {
                    it.projected.sameRoute(latest) && it.projected.viewport == viewport
                } ?: AnimatedRenderFrame(latest,latest.pose)
                val source = displayed.projected
                val active = source.scene ?: scene
                val correction = source.pose.correctionTo(displayed.pose)
                val x = viewport.anchorX
                val y = viewport.anchorY
                val zoom = displayed.zoom.toFloat()
                val ppm = viewport.pixelsPerMetre * zoom
                val showRoute=current?.snapshot?.stateName=="navigating"
                val routeCut=if(showRoute && source.input.matchedShapeProgressM!=null &&
                    !source.input.snapshot.offRoute)
                    RenderRouteCut.find(active.route.segments,correction.dx,correction.dy,7f/zoom)
                    else RenderRouteCut()
                if(optics!=null) {
                    // Clip each segment before the projective divide. Draw
                    // bounded 2D lines, never a projective stroked Path.
                    drawIntoCanvas { canvas ->
                        val native=canvas.nativeCanvas
                        val save=native.save()
                        try {
                            native.clipRect(0f,0f,size.width,size.height)
                            for(cls in 3 downTo 0) {
                                scratch.draw(native,active.roads[cls],correction,ppm,viewport,optics,
                                    roadColor.toArgb(),(if(cls<=2) 10.5f else 5.3f)*viewport.pixelsPerMetre)
                            }
                            if(showRoute) scratch.draw(native,active.route,correction,ppm,viewport,optics,
                                Color(0xFF39D675).toArgb(),12.3f*viewport.pixelsPerMetre,routeCut)
                        } finally { native.restoreToCount(save) }
                    }
                } else {
                    translate(x,y) {
                        rotate(correction.rotation,pivot=Offset.Zero) {
                            scale(ppm,ppm,pivot=Offset.Zero) {
                                translate(-correction.dx,-correction.dy) {
                                    for(cls in 3 downTo 0) {
                                        drawPath(active.roads[cls].path,roadColor,
                                            style=Stroke(width=(if(cls<=2) 10.5f else 5.3f)/zoom,
                                                cap=StrokeCap.Round,join=StrokeJoin.Round))
                                    }
                                    if(showRoute) {
                                        val segments=active.route.segments
                                        val i=routeCut.offset
                                        if(i<segments.size) {
                                            routePaint.strokeWidth=12.3f/zoom
                                            drawIntoCanvas { canvas ->
                                                val native=canvas.nativeCanvas
                                                val t=routeCut.fraction
                                                native.drawLine(segments[i]+(segments[i+2]-segments[i])*t,
                                                    segments[i+1]+(segments[i+3]-segments[i+1])*t,
                                                    segments[i+2],segments[i+3],routePaint)
                                                if(i+4<segments.size) native.drawLines(segments,i+4,
                                                    segments.size-i-4,routePaint)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                // Use the newest marker list on the same route, not a stale
                // projected snapshot (completed stops/disabled alerts disappear).
                // Context cameras go under active badges; rider stays on top.
                drawIntoCanvas { canvas ->
                    val markers=current?.markers.orEmpty()
                    for(contextPass in listOf(true,false)) for(m in markers) {
                        if((m.kind==LocalMarkerKind.CAMERA_CONTEXT)!=contextPass) continue
                        val point=RenderMapMarkerProjection.project(m.point,source.pose,
                            correction,ppm,viewport,optics) ?: continue
                        markerPainter.draw(canvas.nativeCanvas,m,point,density)
                    }
                }
                val marker = viewport.shortSide
                drawPath(Path().apply {
                    moveTo(x,y-marker*0.0386f)
                    lineTo(x-marker*0.0258f,y)
                    lineTo(x,y-marker*0.0086f)
                    lineTo(x+marker*0.0258f,y)
                    close()
                },foreground)
            }
            if (!fullScreen) Column(Modifier.align(Alignment.TopCenter).padding(10.dp)) {
                val s = current?.snapshot
                Text("Android · navigazione sperimentale",color = foreground)
                if (s != null) {
                    Text(s.instructionText,color = foreground)
                    Text("All’arrivo: ${s.remainingDistanceM / 1000.0} km",color = foreground)
                }
            }
        }
    }
}
