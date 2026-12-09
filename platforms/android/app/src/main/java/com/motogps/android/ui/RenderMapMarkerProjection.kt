package com.motogps.android.ui

import com.motogps.android.jni.GeoPointE6
import kotlin.math.*

/** Project a geographic marker with the same metric camera correction and
 * optics as the road renderer. Symbols themselves are screen-space glyphs. */
internal object RenderMapMarkerProjection {
    data class Point(val x: Float,val y: Float,val scale: Float)
    fun project(point: GeoPointE6,origin: RenderCameraPose,
                correction: RenderCameraCorrection,ppm: Float,viewport: RenderViewport,
                optics: FloatArray?): Point? {
        val local=origin.correctionTo(RenderCameraPose(point.latitudeE6/1e6,
            point.longitudeE6/1e6,origin.heading))
        val x=(local.dx-correction.dx)*ppm
        val y=(local.dy-correction.dy)*ppm
        val angle=Math.toRadians(correction.rotation.toDouble())
        val sine=sin(angle).toFloat();val cosine=cos(angle).toFloat()
        var px=x*cosine-y*sine
        var py=x*sine+y*cosine
        var scale=1f
        if(optics!=null) {
            if(optics.size!=3 || py>optics[2]) return null
            val w=maxOf(0.55f,1f-optics[0]*py)
            px/=w
            py=py*optics[1]/w
            scale=(1f/w).coerceIn(0.65f,1.0f)
        }
        px+=viewport.anchorX
        py+=viewport.anchorY
        if(!px.isFinite() || !py.isFinite() || px<0 || py<0 ||
            px>viewport.width || py>viewport.height) return null
        return Point(px,py,scale)
    }
}
