package com.motogps.android

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.ui.RenderGeometryIndex
import com.motogps.android.ui.RenderCameraPose
import com.motogps.android.ui.RenderViewport
import org.junit.Assert.*
import org.junit.Test

class RenderGeometryIndexTest {
    private val pose = RenderCameraPose(44.0,7.0,0.0)
    private fun counts(packed: IntArray): List<Int> {
        val result = mutableListOf<Int>()
        var i = 0
        while (i < packed.size) {
            val count = packed[i]
            result.add(count)
            i += 1+count*2
        }
        assertEquals(packed.size,i)
        return result
    }

    @Test fun crossingWithBothEndpointsOutsideIsRetained() {
        val line = listOf(GeoPointE6(44000000,6990000),GeoPointE6(44000000,7010000))
        val far = listOf(GeoPointE6(45000000,6990000),GeoPointE6(45000000,7010000))
        assertEquals(listOf(2),counts(RenderGeometryIndex.build(listOf(line,far)).candidates(pose,100.0)))
    }

    @Test fun blockBoundaryDoesNotDropOrDuplicateAnEdge() {
        val line = (0..130).map { GeoPointE6(44000000,7000000+it) }
        val packed = RenderGeometryIndex.build(listOf(line)).candidates(pose,100.0)
        assertEquals(listOf(65,65,3),counts(packed))
        assertEquals(130,counts(packed).sumOf { it-1 })
        assertEquals(packed[130],packed[133]) // shared longitude at boundary
    }

    @Test fun disconnectedWaysNeverJoin() {
        val lines = listOf(listOf(GeoPointE6(44000000,7000000),GeoPointE6(44000001,7000000)),
            listOf(GeoPointE6(44000010,7000010),GeoPointE6(44000011,7000010)))
        assertEquals(listOf(2,2),counts(RenderGeometryIndex.build(lines).candidates(pose,100.0)))
    }

    @Test fun trimUsesOrderedChainageAndRetainsFutureReturnLeg() {
        val a=GeoPointE6(44000000,7000000)
        val b=GeoPointE6(44001000,7000000)
        val c=GeoPointE6(44002000,7000000)
        val index=RenderGeometryIndex.build(listOf(listOf(a,b,c,b,a)))
        val packed=index.candidates(pose,6000.0,55.5975)
        assertEquals(listOf(5),counts(packed))
        assertEquals(44000500,packed[1])
        assertEquals(a.latitudeE6,packed[packed.size-2])
        assertEquals(a.longitudeE6,packed.last())
        assertTrue(index.candidates(pose,6000.0,Double.POSITIVE_INFINITY).isEmpty())
    }

    @Test fun trimAtBlockBoundaryDoesNotDuplicatePastEdges() {
        val line=(0..130).map { GeoPointE6(44000000+it*10,7000000) }
        val index=RenderGeometryIndex.build(listOf(line))
        val packed=index.candidates(pose,6000.0,64*1.11195+0.00001)
        assertEquals(listOf(65,3),counts(packed))
        assertEquals(44000640,packed[1])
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
