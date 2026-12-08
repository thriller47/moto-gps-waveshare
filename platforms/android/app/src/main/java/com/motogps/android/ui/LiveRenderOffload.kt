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
import androidx.compose.ui.unit.dp
import com.motogps.android.jni.MotoRenderScene
import com.motogps.android.viewmodel.LocalRenderFrame
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class ProjectedFrame(val input: LocalRenderFrame, val scene: MotoRenderScene.Scene?,
                                  val fullSegments: FloatArray? = null)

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
    Box(modifier.background(background), contentAlignment = Alignment.Center) {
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
                fun xy(p: MotoRenderScene.Pixel) = Offset(ox + p.x * scale, oy + p.y * scale)
                scene.roads.forEach { road ->
                    road.points.zipWithNext().forEach { (a,b) ->
                        drawLine(roadColor, xy(a), xy(b),
                            strokeWidth=(if (road.roadClass <= 2) 6f else 3f)*scale,
                            cap=StrokeCap.Round)
                    }
                }
                val segments = frame?.fullSegments
                if (segments != null) {
                    for (i in segments.indices step 4) {
                        drawLine(Color(0xFF39D675),
                            Offset(ox+segments[i]*scale, oy+segments[i+1]*scale),
                            Offset(ox+segments[i+2]*scale, oy+segments[i+3]*scale),
                            7f*scale, StrokeCap.Round)
                    }
                } else scene.route.zipWithNext().forEach { (a,b) ->
                    drawLine(Color(0xFF39D675), xy(a), xy(b), 7f*scale, StrokeCap.Round)
                }
                val x = ox + 233f*scale
                val y = oy + (196f*466f/360f)*scale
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
