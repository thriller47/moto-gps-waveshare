package com.motogps.android.ai

import org.junit.Test

class C7Shadow13Test {
    private fun parse(s:String, counts:Map<String,Int> = emptyMap()) =
        C7Runtime.routeProposal(s,{null},{_,_->false}) { counts[it] ?: 0 }
    private fun route(s:String, counts:Map<String,Int> = emptyMap()) =
        (parse(s,counts) as C7AndroidBridge.Proposal.Route).intent

    @Test fun durationAndDirectionAreOrderIndependent() {
        for ((word,degrees) in mapOf("nord" to 0,"est" to 90,"sud" to 180,"ovest" to 270)) {
            for ((target,time,km) in listOf(Triple("due ore",120,null),Triple("100 km",null,100))) {
                val a=route("giro ad anello di $target verso $word senza autostrade")
                val b=route("giro ad anello verso $word di $target senza autostrade")
                check(a.roundTripOrientationDegrees==degrees && b.roundTripOrientationDegrees==degrees)
                check(a.maxDurationMin==time && b.maxDurationMin==time && a.targetDistanceKm==km && b.targetDistanceKm==km)
                check(b.destination==null && b.waypoints.isEmpty() && b.avoidHighways)
            }
        }
        check(parse("giro ad anello verso est di") is C7AndroidBridge.Proposal.Clarify)
        check(parse("giro ad anello verso est di 5 km") is C7AndroidBridge.Proposal.Clarify)
    }

    @Test fun splitOnlyExactUniqueSettlementSequence() {
        val known=mapOf("dogliani" to 1,"murazzano" to 1,"montezemolo" to 1,
            "borgo san dalmazzo" to 1,"cuneo" to 1)
        for(q in listOf("giro ad anello passando da Dogliani Murazzano e Montezemolo",
            "giro ad anello passando da Dogliani Murazzano Montezemolo",
            "giro ad anello passando da Dogliani e Murazzano e Montezemolo"))
            check(route(q,known).waypoints==listOf("dogliani","murazzano","montezemolo")) { q }
        check(route("giro ad anello passando da Cuneo Borgo San Dalmazzo",known).waypoints==
            listOf("cuneo","borgo san dalmazzo"))
    }

    @Test fun wholeExactSettlementWinsEvenWhenHomonymous() {
        for(count in listOf(1,2)) {
            val known=mapOf("bastia mondovì" to count,"bastia" to 1,"mondovì" to 1)
            check(route("giro ad anello passando da Bastia Mondovì",known).waypoints==listOf("bastia mondovì"))
        }
        val known=mapOf("la morra" to 1,"la" to 1,"morra" to 1)
        check(route("giro ad anello passando da La Morra",known).waypoints==listOf("la morra"))
    }

    @Test fun ambiguityAndMissingEvidenceAreNotGuessed() {
        val q="giro ad anello passando da Dogliani Murazzano"
        check(parse(q,mapOf("dogliani" to 1,"murazzano" to 2)) is C7AndroidBridge.Proposal.Clarify)
        check(route(q,mapOf("dogliani" to 1)).waypoints==listOf("dogliani murazzano"))
        check(route(q,mapOf("dogliani murazzano" to -1,"dogliani" to 1,"murazzano" to 1)).waypoints==
            listOf("dogliani murazzano"))
        val ambiguous=mapOf("san" to 1,"pietro mondovì" to 1,"san pietro" to 1,"mondovì" to 1)
        check(parse("giro ad anello passando da San Pietro Mondovì",ambiguous) is C7AndroidBridge.Proposal.Clarify)
    }

    @Test fun knownRoadAndOrdinaryDestinationAreNeverSplitAndLookupsAreBounded() {
        var calls=0
        fun p(q:String) = C7Runtime.routeProposal(q,{null},{_,_->false}) { calls++;0 }
        check(C7Runtime.routeProposal("andiamo a Torino", {null}) { _,_->false } is C7AndroidBridge.Proposal.Route)
        p("andiamo a Bastia Mondovì")
        p("giro ad anello passando da via Roma 12 a Cuneo")
        check(calls==0)
        p("giro ad anello passando da Alba Bra Cuneo Dogliani Ceva Fossano e Torino Savona Genova")
        check(calls<=24)
    }
}
