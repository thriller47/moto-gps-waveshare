package com.motogps.android.ui

import kotlin.math.*

/**
 * Camera-only GPS/relative attitude fusion. The game rotation vector has
 * arbitrary north; only incremental rotation about the world vertical is
 * used. GPS is the sole absolute heading reference.
 * All timestamps share Android's elapsed-realtime clock (milliseconds).
 */
internal class RelativeHeadingFusion {
    private data class Sample(val ms: Long, val yaw: Double)
    private val history = ArrayDeque<Sample>()
    private var yaw = 0.0
    private var offset = 0.0
    private var desiredOffset = 0.0
    private var lastSampleMs = 0L
    private var lastAnchorMs = 0L
    private var minimumAnchorMs = 0L

    fun reset() {
        history.clear()
        yaw = 0.0
        offset = 0.0
        desiredOffset = 0.0
        lastSampleMs = 0L
        lastAnchorMs = 0L
        minimumAnchorMs = 0L
    }

    /** Positive clockwise, expressed in degrees; never use absolute device azimuth. */
    fun sample(ms: Long, deltaDeg: Double): Boolean {
        if (ms <= 0 || !deltaDeg.isFinite() || ms <= lastSampleMs) return false
        if (lastSampleMs != 0L) {
            val dt = (ms-lastSampleMs)/1000.0
            // A game-vector reset, dropped sensor burst or phone handling must
            // not be treated as a motorcycle turn.
            if (dt > 0.20 || abs(deltaDeg) > maxOf(5.0,300.0*dt)) {
                reset()
                lastSampleMs=ms
                minimumAnchorMs=ms
                history.addLast(Sample(ms,0.0))
                return false
            }
            yaw += deltaDeg
            offset += (desiredOffset-offset)*(1.0-exp(-dt/0.18))
        }
        lastSampleMs=ms
        history.addLast(Sample(ms,yaw))
        while(history.size>1 && (ms-history.first().ms>3500L || history.size>512)) {
            history.removeFirst()
        }
        return true
    }

    private fun yawAt(ms: Long): Double? {
        val first=history.firstOrNull() ?: return null
        if (ms<first.ms) {
            // A just-enabled sensor may start slightly after the first fix.
            return if(first.ms-ms<=250L) first.yaw else null
        }
        var previous=first
        for (next in history) {
            if(next.ms>=ms) {
                val dt=next.ms-previous.ms
                return if(dt<=0) next.yaw else previous.yaw+
                    (next.yaw-previous.yaw)*(ms-previous.ms).toDouble()/dt
            }
            previous=next
        }
        return null // wait for a sensor sample at/after the GPS timestamp
    }

    /** Anchor the predicted heading AT the fix time, not its arrival time.
     * Each accepted course is consumed at most once. */
    fun anchor(fixMs: Long, course: Double, nowMs: Long): Boolean {
        if (fixMs<minimumAnchorMs || fixMs<=lastAnchorMs || !course.isFinite() ||
            nowMs-fixMs !in 0L..MAX_ANCHOR_AGE_MS) return false
        val atFix=yawAt(fixMs) ?: return false
        if(lastAnchorMs==0L || fixMs-lastAnchorMs>MAX_ANCHOR_AGE_MS) {
            offset=normalize(course)-atFix
            desiredOffset=offset
        } else {
            // Correct the target offset (rather than accumulating an error
            // already queued for smoothing). Preserve fast relative turns.
            val error=shortest(course-(atFix+desiredOffset))
            desiredOffset += (error*0.35).coerceIn(-12.0,12.0)
        }
        lastAnchorMs=fixMs
        return true
    }

    fun heading(nowMs: Long): Double? {
        if(lastAnchorMs==0L || lastSampleMs==0L ||
            nowMs-lastAnchorMs !in 0L..MAX_ANCHOR_AGE_MS ||
            nowMs-lastSampleMs !in 0L..MAX_SENSOR_AGE_MS) return null
        return normalize(yaw+offset)
    }

    companion object {
        const val MAX_ANCHOR_AGE_MS=2500L
        const val MAX_SENSOR_AGE_MS=250L
        private fun normalize(deg: Double)=((deg%360.0)+360.0)%360.0
        private fun shortest(deg: Double)=normalize(deg+180.0)-180.0

        /** Rcurrent * Rprevious^T is a world-space relative rotation.
         * Its horizontal antisymmetric part gives the vertical component,
         * without Euler azimuth singularities when the phone is upright.
         * Android world rotation is counterclockwise; compass is clockwise. */
        fun clockwiseYawDelta(previous: FloatArray, current: FloatArray): Double {
            fun dot(row: Int, other: Int): Double =
                (0..2).sumOf { i -> current[row*3+i].toDouble()*previous[other*3+i] }
            val numerator=dot(1,0)-dot(0,1)
            val denominator=dot(0,0)+dot(1,1)
            return -Math.toDegrees(atan2(numerator,denominator))
        }
    }
}
