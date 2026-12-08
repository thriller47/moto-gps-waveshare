package com.motogps.android.ui

import kotlin.math.*

/** Pure camera math. No prediction: only interpolate between accepted poses. */
internal data class RenderCameraPose(val lat: Double, val lon: Double, val heading: Double) {
    fun interpolate(to: RenderCameraPose, fraction: Double,
                    headingFraction: Double = fraction): RenderCameraPose {
        val t = fraction.coerceIn(0.0, 1.0)
        val h = headingFraction.coerceIn(0.0,1.0)
        if (t == 1.0 && h == 1.0) return to
        return RenderCameraPose(lat + (to.lat-lat)*t,
            normalizeLongitude(lon + shortestAngle(to.lon-lon)*t),
            normalizeHeading(heading + shortestAngle(to.heading-heading)*h))
    }

    /** Display-clock follower; repeated snapshots do not restart an animation.
     * Position remains responsive; heading converges more gradually and never
     * extrapolates beyond the accepted GPS course. */
    fun follow(to: RenderCameraPose, dtSeconds: Double): RenderCameraPose {
        val dt=dtSeconds.coerceIn(0.0,0.1)
        val next=interpolate(to,1.0-exp(-dt/POSITION_TAU_S),
            1.0-exp(-dt/HEADING_TAU_S))
        val atPosition=next.distanceTo(to)<=0.08
        val atHeading=abs(shortestAngle(to.heading-next.heading))<=0.10
        return RenderCameraPose(if(atPosition) to.lat else next.lat,
            if(atPosition) to.lon else next.lon,
            if(atHeading) to.heading else next.heading)
    }

    fun distanceTo(to: RenderCameraPose): Double {
        val north = (to.lat-lat)*METRES_PER_DEGREE
        val east = shortestAngle(to.lon-lon)*METRES_PER_DEGREE*cos(Math.toRadians(lat))
        return hypot(east,north)
    }

    /** Delta in the local metric camera space, before display scaling. */
    fun correctionTo(display: RenderCameraPose): RenderCameraCorrection {
        val north = (display.lat-lat)*METRES_PER_DEGREE
        val east = shortestAngle(display.lon-lon)*METRES_PER_DEGREE*
            cos(Math.toRadians(lat))
        val a = Math.toRadians(heading)
        return RenderCameraCorrection(
            (east*cos(a)-north*sin(a)).toFloat(),
            (-(east*sin(a)+north*cos(a))).toFloat(),
            shortestAngle(heading-display.heading).toFloat()
        )
    }

    companion object {
        private const val METRES_PER_DEGREE = Math.PI * 6371000.0 / 180.0
        private fun shortestAngle(delta: Double) = ((delta+180.0)%360.0+360.0)%360.0-180.0
        private fun normalizeHeading(value: Double) = (value%360.0+360.0)%360.0
        private fun normalizeLongitude(value: Double) = shortestAngle(value)

        const val RESET_DISTANCE_M = 55.0
        const val POSITION_TAU_S = 0.055
        const val HEADING_TAU_S = 0.16

        fun followZoom(from: Double, to: Double, dtSeconds: Double): Double {
            val next=from+(to-from)*(1.0-exp(-dtSeconds.coerceIn(0.0,0.1)/0.10))
            return if(abs(to-next)<0.002) to else next
        }
    }
}

internal data class RenderCameraCorrection(val dx: Float, val dy: Float, val rotation: Float)
