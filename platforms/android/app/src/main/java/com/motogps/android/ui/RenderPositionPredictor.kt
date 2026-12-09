package com.motogps.android.ui

import kotlin.math.*

/** Display-only dead reckoning between accepted GPS fixes.
 * Never feeds route matching, guidance, BLE or speed alert logic.
 * Timestamp is the actual GNSS fix, not the snapshot/render cadence. */
internal class RenderPositionPredictor {
    private var pose: RenderCameraPose?=null
    private var lastFixMs=0L
    private var lastTickMs=0L
    private var lastUsable=false
    private var lastAnchorHeading=0.0
    private var previousHeading=0.0
    private var northResidual=0.0
    private var eastResidual=0.0

    fun reset() {
        pose=null
        lastFixMs=0L
        lastTickMs=0L
        lastUsable=false
        northResidual=0.0
        eastResidual=0.0
    }

    private fun moving(now: Long, fixMs: Long, speed: Double, usable: Boolean) =
        usable && fixMs>0L && now-fixMs in 0L until MAX_PREDICTION_MS &&
            speed.isFinite() && speed in 1.5..50.0

    fun needsTick(now: Long, fixMs: Long, speed: Double, usable: Boolean): Boolean =
        pose==null || usable!=lastUsable || fixMs!=lastFixMs || moving(now,fixMs,speed,usable) ||
            hypot(northResidual,eastResidual)>0.05

    fun advance(measured: RenderCameraPose, fixMs: Long, now: Long, speed: Double,
                heading: Double, usable: Boolean): RenderCameraPose {
        val safe=usable && fixMs>0 && now>=fixMs && heading.isFinite() &&
            measured.lat.isFinite() && abs(measured.lat)<85.0 && measured.lon.isFinite()
        val previous=pose
        if(!safe || previous==null || now<lastTickMs ||
            now-lastTickMs>1000L || fixMs<lastFixMs ||
            previous.distanceTo(measured)>RenderCameraPose.RESET_DISTANCE_M) {
            reset()
            pose=measured
            lastFixMs=fixMs
            lastTickMs=now
            lastUsable=usable
            lastAnchorHeading=heading
            previousHeading=heading
            return measured
        }
        // Integrate only the portion of the interval covered by a recent fix.
        // On a new fix, use the existing anchor for the elapsed interval;
        // repeated navigation snapshots never restart the prediction clock.
        val elapsed=(now-lastTickMs).coerceAtLeast(0L)
        val validElapsed=minOf(elapsed,(lastFixMs+MAX_PREDICTION_MS-lastTickMs).coerceAtLeast(0L))
        val dt=elapsed/1000.0
        var position=previous
        if(speed.isFinite() && speed in 1.5..50.0 && validElapsed>0) {
            val turn=abs(delta(heading-lastAnchorHeading))
            val scale=(1.0-0.65*((turn-8.0)/55.0).coerceIn(0.0,1.0))
            val midHeading=previousHeading+delta(heading-previousHeading)*0.5
            val distance=speed*validElapsed/1000.0*scale
            position=move(position,cos(Math.toRadians(midHeading))*distance,
                sin(Math.toRadians(midHeading))*distance)
        }
        if(fixMs!=lastFixMs) {
            // Use a modest age correction on a straight, not a second full
            // prediction from arrival time. In a turn retain the raw fix.
            val turn=abs(delta(heading-lastAnchorHeading))
            val ageWeight=((25.0-turn)/17.0).coerceIn(0.0,1.0)
            val ageDistance=if(moving(now,fixMs,speed,true))
                minOf(6.0,speed*minOf(now-fixMs,250L)/1000.0)*ageWeight else 0.0
            val a=Math.toRadians(heading)
            val anchor=move(measured,cos(a)*ageDistance,sin(a)*ageDistance)
            northResidual=(anchor.lat-position.lat)*METRES_PER_DEGREE
            eastResidual=delta(anchor.lon-position.lon)*METRES_PER_DEGREE*
                cos(Math.toRadians(position.lat))
            lastFixMs=fixMs
            lastAnchorHeading=heading
        }
        val alpha=1.0-exp(-dt/0.32)
        val dn=if(abs(northResidual)<0.035) northResidual else northResidual*alpha
        val de=if(abs(eastResidual)<0.035) eastResidual else eastResidual*alpha
        position=move(position,dn,de)
        northResidual-=dn
        eastResidual-=de
        // Bound spatial drift as well as time. In particular a fast rider
        // must never cross the 55 m discontinuity guard on the same fix.
        val gap=position.distanceTo(measured)
        if(gap>MAX_PREDICTION_METRES) {
            position=measured.interpolate(position,MAX_PREDICTION_METRES/gap)
        }
        lastTickMs=now
        lastUsable=usable
        previousHeading=heading
        pose=position
        return position
    }

    companion object {
        const val MAX_PREDICTION_MS=1600L
        const val MAX_PREDICTION_METRES=45.0
        private const val METRES_PER_DEGREE=111195.0
        private fun delta(deg: Double)=((deg+180.0)%360.0+360.0)%360.0-180.0
        private fun move(p: RenderCameraPose,north: Double,east: Double): RenderCameraPose =
            p.copy(lat=p.lat+north/METRES_PER_DEGREE,
                lon=delta(p.lon+east/(METRES_PER_DEGREE*cos(Math.toRadians(p.lat)).coerceAtLeast(0.05))))
    }
}
