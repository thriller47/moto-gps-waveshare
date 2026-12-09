package com.motogps.android

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.ui.*
import org.junit.Assert.*
import org.junit.Test

class RenderMapMarkerProjectionTest {
    private val origin=RenderCameraPose(44.0,7.0,0.0)
    private val view=RenderViewport(400,800,true)
    @Test fun markerAtRiderMatchesAnchorInBothModes() {
        for(optics in listOf(null,floatArrayOf(.00275f,1.408f,163.6f))) {
            val p=RenderMapMarkerProjection.project(GeoPointE6(44000000,7000000),
                origin,origin.correctionTo(origin),1f,view,optics)!!
            assertEquals(view.anchorX,p.x,0.001f)
            assertEquals(view.anchorY,p.y,0.001f)
        }
    }
    @Test fun markerBehindPerspectivePlaneIsHidden() {
        assertNull(RenderMapMarkerProjection.project(GeoPointE6(43990000,7000000),
            origin,origin.correctionTo(origin),1f,view,floatArrayOf(.00275f,1.408f,163.6f)))
    }
    @Test fun predictedCameraMotionMovesMarker() {
        val point=GeoPointE6(44000100,7000000)
        val p=RenderMapMarkerProjection.project(point,origin,
            origin.correctionTo(origin.copy(lat=44.0001)),1f,view,null)!!
        assertEquals(view.anchorY,p.y,0.01f)
    }
}
