package com.motogps.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import com.motogps.android.jni.*

/** Synthetic fixture, explicitly not live navigation. No BLE or map downloads. */
@Composable
fun RenderOffloadPreview() {
    var heading by remember { mutableStateOf(0f) }
    val origin = GeoPointE6(44000000, 7000000)
    fun p(n: Int, e: Int) = GeoPointE6(origin.latitudeE6+n, origin.longitudeE6+e)
    val result = remember(heading) {
        runCatching {
            MotoRenderScene.project(origin, heading.toDouble(),
                listOf(p(-400,0), p(0,0), p(400,0), p(800,350), p(1400,350)),
                listOf(
                    MotoBLEMapRoadPolyline(2, listOf(p(-1000,-600),p(400,0),p(1200,900))),
                    MotoBLEMapRoadPolyline(3, listOf(p(400,-1200),p(400,0),p(400,1200))),
                    MotoBLEMapRoadPolyline(3, listOf(p(-1000,350),p(800,350),p(1400,350)))
                ))
        }
    }
    Text("Prototipo Android · geometrie sintetiche, non navigazione reale")
    Text("Direzione: ${heading.toInt()}°")
    Slider(value=heading, onValueChange={ heading=it }, valueRange=0f..359f)
    val scene = result.getOrNull()
    if (scene == null) {
        Text("Proiezione non disponibile: ${result.exceptionOrNull()?.message ?: "input rifiutato"}")
    } else {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
            drawRect(Color(0xFF141719))
            val scale = size.width / 466f
            fun xy(p: MotoRenderScene.Pixel) = Offset(p.x*scale, p.y*scale)
            scene.roads.forEach { road ->
                road.points.zipWithNext().forEach { (a,b) ->
                    drawLine(Color(0xFF555B60), xy(a), xy(b),
                        strokeWidth=(if (road.roadClass <= 2) 6f else 3f)*scale,
                        cap=StrokeCap.Round)
                }
            }
            scene.route.zipWithNext().forEach { (a,b) ->
                drawLine(Color(0xFF39D675), xy(a), xy(b), 7f*scale, StrokeCap.Round)
            }
        }
        Text("${scene.route.size} punti rotta · ${scene.roads.size} strade")
    }
}
