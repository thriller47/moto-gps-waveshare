package com.motogps.android.ai

import org.junit.Test

class C7Shadow15Test {
    private fun route(text: String) = C7Runtime.routeProposal(text,{null},{_,_->false})

    @Test fun bareAddressKeepsEntireQuery() {
        for (q in listOf("via delle magnolie 24 borgo san dalmazzo","via delle magnolie 24 a borgo san dalmazzo",
            "via delle magnolie borgo san dalmazzo","corso nizza 12 cuneo","piazza galimberti cuneo",
            "viale europa 15 borgo san dalmazzo")) {
            val p = route(q) as C7AndroidBridge.Proposal.Route
            val explicit = route("andiamo in $q") as C7AndroidBridge.Proposal.Route
            check(p.intent.destination == q && p.intent.destination == explicit.intent.destination)
            check(p.intent.waypoints.isEmpty() && p.intent.poiCategory == null && !p.intent.isRoundTrip)
            check(C7Parser.parse(q,allowDirectAddress=true).querySpans.single().let {
                it.text == q && it.start == 0 && it.end == q.length })
        }
    }

    @Test fun incompleteAndConflictingInputsAreNotRoutes() {
        for (q in listOf("via roma","via roma 4","via roma 4 5 torino",
            "via roma 4 torino oppure alba","non via roma 4 torino","via roma 4 torino fermandoci per un caffe",
            "via roma 4 torino annulla","via roma 4 torino e fossano"))
            check(route(q) is C7AndroidBridge.Proposal.Clarify) { q }
        check(C7Parser.parse("via roma 4 torino",editable=true,allowDirectAddress=true).status=="clarify")
        check(C7Parser.parse("via roma 4 torino").status=="clarify") // frozen offline benchmark
    }

    @Test fun otherCommandsRemainSeparate() {
        check(route("torino") is C7AndroidBridge.Proposal.BareLocality)
        check((route("cerca un ristorante vicino a saluzzo") as C7AndroidBridge.Proposal.Route).intent.poiCategory=="restaurant")
        check((route("giro ad anello verso est di due ore") as C7AndroidBridge.Proposal.Route).intent.isRoundTrip)
    }
    @Test fun directAddressSttKeepsOriginalCivicAndTown() {
        val primary="Via delle Magnolie 24 Borgo San Dalmazzo"
        val choice=C7SpeechHypotheses.select(listOf(primary,"Via delle Magnolie 25 Borgo San Dalmazzo","Andiamo in via delle Magnolie 24 a Borgo San Dalmazzo"))
        check(choice.text==primary && choice.reason=="primary_valid")
    }
}
