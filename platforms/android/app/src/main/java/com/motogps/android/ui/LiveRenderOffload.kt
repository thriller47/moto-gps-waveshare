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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import com.motogps.android.jni.MotoRenderScene
import com.motogps.android.viewmodel.LocalRenderFrame
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class ProjectedFrame(val input: LocalRenderFrame, val scene: MotoRenderScene.Scene?,
                                  val fullSegments: FloatArray? = null) {
    val pose = RenderCameraPose(input.origin.latitudeE6 / 1e6,
        input.origin.longitudeE6 / 1e6, input.snapshot.headingCentiDegrees / 100.0)

    fun sameRoute(other: ProjectedFrame): Boolean =
        input.snapshot.routeToken == other.input.snapshot.routeToken &&
            input.snapshot.routeGeneration == other.input.snapshot.routeGeneration
}

private data class AnimatedRenderFrame(val projected: ProjectedFrame, val pose: RenderCameraPose)

@Composable
fun LiveRenderOffload(feed: StateFlow<LocalRenderFrame?>, modifier: Modifier = Modifier,
                      night: Boolean = true, fullScreen: Boolean = false) {
    val background = if (night) Color(0xFF141719) else Color(0xFFF4F3EF)
    val roadColor = if (night) Color(0xFF555B60) else Color(0xFFB4B8BA)
    val foreground = if (night) Color.White else Color(0xFF182020)
    val input by feed.collectAsState()
    // A latest-only, lifecycle-bound worker: never project inside Canvas.
    val projected by produceState<ProjectedFrame?>(null, feed) {
        var cachedRoute: List<com.motogps.android.jni.GeoPointE6>? = null
        var packed = IntArray(0)
        feed.collect { frame ->
            value = if (frame == null) null else withContext(Dispatchers.Default) {
                val s = frame.snapshot
                val scene = if (!s.hasFix || s.gnssStale || frame.route.size !in 2..24) null
                    else try {
                        MotoRenderScene.project(frame.origin, s.headingCentiDegrees / 100.0,
                            frame.route, frame.roads)
                    } catch (e: IllegalArgumentException) { null }
                    catch (e: LinkageError) { null }
                val segments = if (scene == null) null else try {
                    if (cachedRoute !== frame.fullRoute) {
                        packed = MotoRenderScene.packFullRoute(frame.fullRoute)
                        cachedRoute = frame.fullRoute
                    }
                    MotoRenderScene.projectFullRoute(frame.origin, s.headingCentiDegrees / 100.0, packed)
                } catch (e: LinkageError) { null }
                ProjectedFrame(frame, scene, segments)
            }
        }
    }
    val frame = projected
    val current = input
    val sameRoute = frame != null && current != null &&
        frame.input.snapshot.routeToken == current.snapshot.routeToken &&
        frame.input.snapshot.routeGeneration == current.snapshot.routeGeneration
    val scene = if (sameRoute && current?.snapshot?.hasFix == true &&
        !current.snapshot.gnssStale) frame?.scene else null
    // The projected scene is rebased to each accepted snapshot. Preserve the
    // displayed camera when rebasing; animate only its inexpensive transform.
    // Read motion state inside Canvas so 60Hz updates invalidate drawing, not UI.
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
            previous.pose.distanceTo(target) > RenderCameraPose.RESET_DISTANCE_M ||
            previous.pose == target) {
            motion.value = AnimatedRenderFrame(next, target)
            return@LaunchedEffect
        }
        val from = previous.pose
        motion.value = AnimatedRenderFrame(next, from)
        val start = withFrameNanos { it }
        do {
            val elapsed = withFrameNanos { it - start }
            val fraction = (elapsed.toDouble() / RenderCameraPose.TRANSITION_NS).coerceIn(0.0, 1.0)
            motion.value = AnimatedRenderFrame(next, from.interpolate(target, fraction))
        } while (fraction < 1.0)
    }
    Box(modifier.background(background).clipToBounds(), contentAlignment = Alignment.Center) {
        if (scene == null) {
            Text(if (current?.snapshot?.gnssStale == true) "GPS non aggiornato"
                else "Attesa geometrie GPS", color = foreground)
        } else {
            Canvas(Modifier.fillMaxSize()) {
                val scale = minOf(size.width, size.height) / 466f
                val ox = (size.width - 466f * scale) / 2f
                val riderFraction = if (size.width > size.height) 0.65f else 0.72f
                val oy = if (fullScreen) size.height * riderFraction - (196f*466f/360f)*scale
                    else (size.height - 466f * scale) / 2f
                val x = ox + 233f*scale
                val y = oy + (196f*466f/360f)*scale
                val anchor = Offset(x, y)
                val latest = requireNotNull(frame)
                val displayed = motion.value?.takeIf { it.projected.sameRoute(latest) }
                    ?: AnimatedRenderFrame(latest, latest.pose)
                val source = displayed.projected
                val activeScene = source.scene ?: scene
                val correction = source.pose.correctionTo(displayed.pose)
                fun xy(p: MotoRenderScene.Pixel) = Offset(ox + p.x * scale, oy + p.y * scale)
                rotate(correction.rotation, pivot = anchor) {
                    translate(-correction.dx * scale, -correction.dy * scale) {
                activeScene.roads.forEach { road ->
                    for (i in 1 until road.points.size) {
                        drawLine(roadColor, xy(road.points[i-1]), xy(road.points[i]),
                            strokeWidth=(if (road.roadClass <= 2) 6f else 3f)*scale,
                            cap=StrokeCap.Round)
                    }
                }
                val segments = source.fullSegments
                if (segments != null) {
                    for (i in segments.indices step 4) {
                        drawLine(Color(0xFF39D675),
                            Offset(ox+segments[i]*scale, oy+segments[i+1]*scale),
                            Offset(ox+segments[i+2]*scale, oy+segments[i+3]*scale),
                            7f*scale, StrokeCap.Round)
                    }
                } else for (i in 1 until activeScene.route.size) {
                    drawLine(Color(0xFF39D675), xy(activeScene.route[i-1]),
                        xy(activeScene.route[i]), 7f*scale, StrokeCap.Round)
                }
                    }
                }
                // The rider is fixed; only the map is transformed.
                drawPath(Path().apply {
                    moveTo(x, y-18f*scale)
                    lineTo(x-12f*scale, y)
                    lineTo(x, y-4f*scale)
                    lineTo(x+12f*scale, y)
                    close()
                }, foreground)
            }
            if (!fullScreen) Column(Modifier.align(Alignment.TopCenter).padding(10.dp)) {
                val s = current?.snapshot
                Text("Android · navigazione sperimentale", color = Color.White)
                if (s != null) {
                    Text(s.instructionText, color = Color.White)
                    Text("All’arrivo: ${s.remainingDistanceM / 1000.0} km", color = Color.White)
                }
            }
        }
    }
}
