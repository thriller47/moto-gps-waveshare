package com.motogps.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class MetricScene(val route: Path, val roads: List<Path>)
private data class ProjectedFrame(val input: LocalRenderFrame, val scene: MetricScene?,
                                  val viewport: RenderViewport) {
    val pose = RenderCameraPose(input.origin.latitudeE6 / 1e6,
        input.origin.longitudeE6 / 1e6, input.snapshot.headingCentiDegrees / 100.0)
    fun sameRoute(other: ProjectedFrame): Boolean =
        input.snapshot.routeToken == other.input.snapshot.routeToken &&
            input.snapshot.routeGeneration == other.input.snapshot.routeGeneration
}
private data class AnimatedRenderFrame(val projected: ProjectedFrame, val pose: RenderCameraPose)

private fun RenderGeometryIndex.path(pose: RenderCameraPose, radius: Double): Path? {
    val segments = MotoRenderScene.projectMetricSegments(pose.lat,pose.lon,
        pose.heading,radius,candidates(pose,radius)) ?: return null
    if (segments.size % 4 != 0) return null
    return Path().apply {
        for (i in segments.indices step 4) {
            moveTo(segments[i],segments[i+1])
            lineTo(segments[i+2],segments[i+3])
        }
    }
}

@Composable
fun LiveRenderOffload(feed: StateFlow<LocalRenderFrame?>, modifier: Modifier = Modifier,
                      night: Boolean = true, fullScreen: Boolean = false) {
    val background = if (night) Color(0xFF141719) else Color(0xFFF4F3EF)
    val roadColor = if (night) Color(0xFF555B60) else Color(0xFFB4B8BA)
    val foreground = if (night) Color.White else Color(0xFF182020)
    val input by feed.collectAsState()
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val viewport = remember(bounds,fullScreen) { RenderViewport(bounds.width,bounds.height,fullScreen) }
    val projected by produceState<ProjectedFrame?>(null, feed, viewport) {
        value = null
        if (viewport.width <= 0 || viewport.height <= 0) return@produceState
        var routeSource: List<GeoPointE6>? = null
        var roadsSource: List<MapRoadSegment>? = null
        var routeIndex = RenderGeometryIndex.build(emptyList())
        var roadIndexes = List(4) { RenderGeometryIndex.build(emptyList()) }
        feed.collect { frame ->
            value = if (frame == null) null else withContext(Dispatchers.Default) {
                val snapshot = frame.snapshot
                val pose = RenderCameraPose(frame.origin.latitudeE6 / 1e6,
                    frame.origin.longitudeE6 / 1e6, snapshot.headingCentiDegrees / 100.0)
                val scene = if (!snapshot.hasFix || snapshot.gnssStale || frame.fullRoute.size < 2) null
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
                    val radius = viewport.queryRadiusM
                    try {
                        val route = routeIndex.path(pose,radius)
                        val roads = roadIndexes.map { it.path(pose,radius) }
                        if (route == null || roads.any { it == null }) null
                        else MetricScene(route, roads.filterNotNull())
                    } catch (e: LinkageError) {
                        null
                    }
                }
                ProjectedFrame(frame,scene,viewport)
            }
        }
    }
    val frame = projected
    val current = input
    val sameRoute = frame != null && current != null &&
        frame.input.snapshot.routeToken == current.snapshot.routeToken &&
        frame.input.snapshot.routeGeneration == current.snapshot.routeGeneration
    val scene = if (sameRoute && current?.snapshot?.hasFix == true &&
        !current.snapshot.gnssStale && frame?.viewport == viewport) frame?.scene else null
    val motion = remember { mutableStateOf<AnimatedRenderFrame?>(null) }
    val usable = scene != null
    LaunchedEffect(frame, usable) {
        val next = frame
        if (!usable || next == null) {
            motion.value = null
            return@LaunchedEffect
        }
        val previous = motion.value
        val target = next.pose
        if (previous == null || !previous.projected.sameRoute(next) ||
            previous.projected.viewport != next.viewport ||
            previous.pose.distanceTo(target) > RenderCameraPose.RESET_DISTANCE_M ||
            previous.pose == target) {
            motion.value = AnimatedRenderFrame(next,target)
            return@LaunchedEffect
        }
        val from = previous.pose
        motion.value = AnimatedRenderFrame(next,from)
        val start = withFrameNanos { it }
        do {
            val elapsed = withFrameNanos { it-start }
            val fraction = (elapsed.toDouble()/RenderCameraPose.TRANSITION_NS).coerceIn(0.0,1.0)
            motion.value = AnimatedRenderFrame(next,from.interpolate(target,fraction))
        } while (fraction < 1.0)
    }
    Box(modifier.background(background).clipToBounds().onSizeChanged { bounds = it },
        contentAlignment = Alignment.Center) {
        if (scene == null) {
            Text(if (current?.snapshot?.gnssStale == true) "GPS non aggiornato"
                else "Attesa geometrie GPS", color = foreground)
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
                val ppm = viewport.pixelsPerMetre
                translate(x,y) {
                    rotate(correction.rotation,pivot = Offset.Zero) {
                        scale(ppm,ppm,pivot = Offset.Zero) {
                            translate(-correction.dx,-correction.dy) {
                                // Minor roads first; use metric stroke sizes so
                                // future zoom can change the camera independently.
                                for (cls in 3 downTo 0) {
                                    drawPath(active.roads[cls],roadColor,
                                        style = Stroke(width = if (cls <= 2) 10.5f else 5.3f,
                                            cap = StrokeCap.Round, join = StrokeJoin.Round))
                                }
                                drawPath(active.route,Color(0xFF39D675),
                                    style = Stroke(width = 12.3f,cap = StrokeCap.Round,join = StrokeJoin.Round))
                            }
                        }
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
