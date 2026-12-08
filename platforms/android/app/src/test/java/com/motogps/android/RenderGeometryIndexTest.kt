package com.motogps.android

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.ui.RenderGeometryIndex
import com.motogps.android.ui.RenderCameraPose
import com.motogps.android.ui.RenderViewport
import org.junit.Assert.*
import org.junit.Test

class RenderGeometryIndexTest {
    @Test fun crossingWithBothEndpointsOutsideIsRetained() {
        val index = RenderGeometryIndex.build(listOf(listOf(
            GeoPointE6(44000000,6990000),GeoPointE6(44000000,7010000))))
        val segments = mutableListOf<List<Float>>()
        index.visit(RenderCameraPose(44.0,7.0,0.0),100.0) { ax,ay,bx,by ->
            segments.add(listOf(ax,ay,bx,by))
        }
        assertEquals(1,segments.size)
        assertEquals(-100f,segments[0][0],0.001f)
        assertEquals(100f,segments[0][2],0.001f)
    }

    @Test fun blockBoundaryDoesNotDropOrDuplicateAnEdge() {
        val line = (0..130).map { GeoPointE6(44000000,7000000+it) }
        var count = 0
        RenderGeometryIndex.build(listOf(line)).visit(RenderCameraPose(44.0,7.0,0.0),100.0) { _,_,_,_ -> count++ }
        assertEquals(130,count)
    }

    @Test fun disconnectedWaysNeverJoin() {
        val lines = listOf(listOf(GeoPointE6(44000000,7000000),GeoPointE6(44000001,7000000)),
            listOf(GeoPointE6(44000010,7000010),GeoPointE6(44000011,7000010)))
        var count = 0
        RenderGeometryIndex.build(lines).visit(RenderCameraPose(44.0,7.0,90.0),100.0) { _,_,_,_ -> count++ }
        assertEquals(2,count)
    }

    @Test fun viewportScaleIsIndependentOfOrientation() {
        val portrait = RenderViewport(400,800,true)
        val landscape = RenderViewport(800,400,true)
        assertEquals(portrait.pixelsPerMetre,landscape.pixelsPerMetre,0f)
        assertEquals(576f,portrait.anchorY,0.001f)
        assertEquals(260f,landscape.anchorY,0.001f)
        assertTrue(portrait.queryRadiusM > 820.0)
    }
}
