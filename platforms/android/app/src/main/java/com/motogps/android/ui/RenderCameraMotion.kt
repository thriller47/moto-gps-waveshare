package com.motogps.android.ui

import kotlin.math.*

/** Pure camera math. No prediction: only interpolate between accepted poses. */
internal data class RenderCameraPose(val lat: Double, val lon: Double, val heading: Double) {
    fun interpolate(to: RenderCameraPose, fraction: Double): RenderCameraPose {
        val t = fraction.coerceIn(0.0, 1.0)
        if (t == 1.0) return to
        return RenderCameraPose(lat + (to.lat-lat)*t,
            normalizeLongitude(lon + shortestAngle(to.lon-lon)*t),
            normalizeHeading(heading + shortestAngle(to.heading-heading)*t))
    }

    fun distanceTo(to: RenderCameraPose): Double {
        val north = (to.lat-lat)*METRES_PER_DEGREE
        val east = shortestAngle(to.lon-lon)*METRES_PER_DEGREE*cos(Math.toRadians(lat))
        return hypot(east,north)
    }

    /** Delta in the original 466px camera space, before display scaling. */
    fun correctionTo(display: RenderCameraPose): RenderCameraCorrection {
        val north = (display.lat-lat)*METRES_PER_DEGREE*PIXELS_PER_METRE
        val east = shortestAngle(display.lon-lon)*METRES_PER_DEGREE*
            cos(Math.toRadians(lat))*PIXELS_PER_METRE
        val a = Math.toRadians(heading)
        return RenderCameraCorrection(
            (east*cos(a)-north*sin(a)).toFloat(),
            (-(east*sin(a)+north*cos(a))).toFloat(),
            shortestAngle(heading-display.heading).toFloat()
        )
    }

    companion object {
        private const val METRES_PER_DEGREE = Math.PI * 6371000.0 / 180.0
        // Same fixed 1x scale as NavPresenter's Android JNI bridge.
        private const val PIXELS_PER_METRE = 0.44 * 466.0 / 360.0
        private fun shortestAngle(delta: Double) = ((delta+180.0)%360.0+360.0)%360.0-180.0
        private fun normalizeHeading(value: Double) = (value%360.0+360.0)%360.0
        private fun normalizeLongitude(value: Double) = shortestAngle(value)

        const val RESET_DISTANCE_M = 55.0
        const val TRANSITION_NS = 160_000_000L
    }
}

internal data class RenderCameraCorrection(val dx: Float, val dy: Float, val rotation: Float)
