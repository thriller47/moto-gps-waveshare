package com.motogps.android.ai

import org.junit.Test

class C7Shadow14Test {
    @Test fun freeWeatherLoopKeepsDurationAndOrientation() {
        val commands = listOf(
            "giro ad anello di 2 ore dove c'è bel tempo" to null,
            "giro ad anello di 2 ore verso est dove c'è bel tempo" to 90,
            "giro ad anello verso ovest di due ore dove c'è bel tempo" to 270,
            "giro ad anello di 2 ore dove c'è bel tempo verso sud" to 180,
            "giro ad anello dove c'è bel tempo verso nord di due ore" to 0
        )
        for ((text, expected) in commands) {
            val p=C7Runtime.routeProposal(text,{null},{_,_->false})
            check(p is C7AndroidBridge.Proposal.Route) { "$text -> $p" }
            val i=p.intent
            check(i.isRoundTrip && i.destination==null && i.waypoints.isEmpty())
            check(i.avoidBadWeather && i.maxDurationMin==120 && i.roundTripOrientationDegrees==expected) { "$text -> $i" }
        }
        check(C7Runtime.routeProposal("dove c'è bel tempo",{null},{_,_->false}) !is C7AndroidBridge.Proposal.Route)
    }
}
