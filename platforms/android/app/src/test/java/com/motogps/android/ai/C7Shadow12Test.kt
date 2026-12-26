package com.motogps.android.ai

import org.junit.Test

class C7Shadow12Test {
    private fun parse(s:String)=C7Runtime.routeProposal(s,{null},{_,_->false})
    private fun route(s:String)=(parse(s) as C7AndroidBridge.Proposal.Route).intent

    @Test fun cardinalDirectionIsNotALocality() {
        for ((word,degrees) in mapOf("nord" to 0,"est" to 90,"sud" to 180,"ovest" to 270)) {
            val r=route("facciamo un giro ad anello verso $word")
            check(r.isRoundTrip && r.destination==null && r.waypoints.isEmpty())
            check(r.roundTripOrientationDegrees==degrees)
            check(r.targetDistanceKm==null && r.maxDurationMin==null)
        }
    }

    @Test fun orientationCanAccompanyTargetAndPreferences() {
        val km=route("giro ad anello di 100 km verso sud senza autostrade")
        check(km.targetDistanceKm==100 && km.roundTripOrientationDegrees==180 && km.avoidHighways)
        val time=route("giro ad anello di due ore verso est")
        check(time.maxDurationMin==120 && time.roundTripOrientationDegrees==90)
        check(route("giro ad anello").roundTripOrientationDegrees==null)
        check(route("giro ad anello passando da Ceriale").waypoints==listOf("ceriale"))
        check(route("andiamo verso sudtirolo").roundTripOrientationDegrees==null)
    }

    @Test fun incompleteOrCompositeDirectionIsNotAccepted() {
        for(q in listOf("giro ad anello verso","giro ad anello verso sud e nord",
            "giro ad anello verso sud passando da ceriale","giro ad anello di 5 km verso nord")) {
            check(parse(q) is C7AndroidBridge.Proposal.Clarify) { q+" -> "+parse(q) }
        }
    }
}
