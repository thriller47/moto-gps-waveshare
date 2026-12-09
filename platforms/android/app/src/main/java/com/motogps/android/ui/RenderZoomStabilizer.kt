package com.motogps.android.ui

import com.motogps.android.jni.MotoBLENavigationSnapshot
import kotlin.math.*

/** Android display-only envelope around the shared native zoom policy.
 * Do not release a known maneuver's zoom merely because a moving geometry
 * window loses the bend for one snapshot. Release by accepted route progress. */
internal class RenderZoomStabilizer {
    private var token=0L
    private var generation=0L
    private var progress=0.0
    private var maneuverId: Long?=null
    private var maneuverType=""
    private var maneuverPeak=1.0
    private var maneuverEnd=0.0
    private var released=false
    private var curvePeak=1.0
    private var curvePeakProgress=0.0
    private var exitPeak=1.0
    private var exitProgress=0.0
    private var exitHold=0.0

    private fun reset() {
        maneuverId=null
        maneuverType=""
        maneuverPeak=1.0
        released=false
        curvePeak=1.0
        exitPeak=1.0
        progress=0.0
    }

    fun update(s: MotoBLENavigationSnapshot, raw: Double): Double {
        val p=s.routeProgressM.coerceAtLeast(0L).toDouble()
        val valid=s.stateName=="navigating" && s.hasFix && !s.gnssStale &&
            !s.offRoute && s.routeToken!=0L && s.routeGeneration!=0L
        if(!valid) {
            reset()
            token=0L
            generation=0L
            return 1.0
        }
        if(token!=s.routeToken || generation!=s.routeGeneration || abs(p-progress)>150.0) {
            reset()
            token=s.routeToken
            generation=s.routeGeneration
            progress=p
        }
        // Small GPS/progress reversals must not restart an approach.
        progress=maxOf(progress,p)
        val native=if(raw.isFinite()) raw.coerceIn(1.0,4.0) else 1.0
        val actionable=s.maneuverName in setOf("turn_left","turn_right","keep_left",
            "keep_right","u_turn","roundabout")
        val distance=s.distanceToManeuverM.toDouble()
        val changed=maneuverId!=null &&
            (!actionable || maneuverId!=s.maneuverID || maneuverType!=s.maneuverName)
        if(changed) {
            if(maneuverPeak>exitPeak) {
                exitPeak=maneuverPeak
                exitProgress=progress
                exitHold=if(maneuverType=="roundabout") 55.0 else 18.0
            }
            maneuverId=null
            maneuverPeak=1.0
            released=false
        }

        if(actionable && distance in 0.0..100.0 && maneuverId==null) {
            maneuverId=s.maneuverID
            maneuverType=s.maneuverName
            maneuverEnd=p+distance
            maneuverPeak=1.0
            released=false
        }
        if(maneuverId!=null && !released) {
            // A stable maneuver ID normally changes at the exit. Also bound
            // the hold if a guidance source leaves the same ID behind.
            val extra=if(maneuverType=="roundabout") 55.0 else 25.0
            if(progress>maneuverEnd+extra) {
                if(maneuverPeak>exitPeak) {
                    exitPeak=maneuverPeak
                    exitProgress=progress
                    exitHold=0.0
                }
                maneuverPeak=1.0
                released=true
            } else {
                val floor=1.0+3.0*((100.0-distance)/100.0).coerceIn(0.0,1.0)
                maneuverPeak=maxOf(maneuverPeak,floor,native)
            }
        }

        // For unannounced bends, retain peaks across the 24-point window
        // changes, then decay smoothly instead of switching in/out.
        if(native>=1.35 && native>=curvePeak-0.08) {
            curvePeak=maxOf(curvePeak,native)
            curvePeakProgress=progress
        }
        val curve=1.0+(curvePeak-1.0)*
            (1.0-((progress-curvePeakProgress-25.0)/55.0).coerceIn(0.0,1.0))
        if(curve<=1.001) curvePeak=1.0
        val exit=1.0+(exitPeak-1.0)*
            (1.0-((progress-exitProgress-exitHold)/65.0).coerceIn(0.0,1.0))
        if(exit<=1.001) exitPeak=1.0
        return maxOf(native,maneuverPeak,curve,exit).coerceIn(1.0,4.0)
    }
}
