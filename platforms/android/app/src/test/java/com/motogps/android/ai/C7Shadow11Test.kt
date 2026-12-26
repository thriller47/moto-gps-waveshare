package com.motogps.android.ai

import org.junit.Test

class C7Shadow11Test {
    private fun parse(s:String)=C7Runtime.routeProposal(s,{null},{_,_->false})
    private fun route(s:String)=(parse(s) as C7AndroidBridge.Proposal.Route)
    @Test fun defaultLoopsHaveNoDestinationOrInventedTarget() {
        for(q in listOf("facciamo un giro ad anello","fammi un anello","giro circolare","percorso circolare")) {
            val r=route(q).intent
            check(r.isRoundTrip && r.destination==null && r.waypoints.isEmpty())
            check(r.maxDurationMin==null && r.targetDistanceKm==null)
        }
    }
    @Test fun defaultLoopKeepsAllWaypointsAndExplicitPreferences() {
        for(q in listOf("facciamo un giro ad anello passando da Dogliani e Alba senza autostrade",
            "giro ad anello facendo tappa a Dogliani e poi Alba senza autostrade")) {
            val r=route(q)
            check(r.intent.isRoundTrip && r.intent.destination==null)
            check(r.intent.waypoints==listOf("dogliani","alba")) { r }
            check(r.intent.maxDurationMin==null && r.intent.targetDistanceKm==null)
            check(r.intent.avoidHighways && r.explicitPreferences==setOf("avoid_highways"))
        }
    }
    @Test fun explicitLoopTargetsStillWorkAndIncompleteLoopsNeverBecomeDestinations() {
        check(route("giro ad anello di due ore passando da Dogliani").intent.maxDurationMin==120)
        check(route("giro ad anello di 100 km").intent.targetDistanceKm==100)
        for(q in listOf("facciamo un giro ad anello passando da","giro ad anello di cento passando da alba",
            "giro ad anello senza passando da bra","giro ad anello passando da alba poi")) {
            check(parse(q) is C7AndroidBridge.Proposal.Clarify) { q+" -> "+parse(q) }
        }
        check(route("andiamo a torino passando da alba").intent.destination=="torino")
    }
    @Test fun namedServiceSyntaxRemainsCategoryPlusCentre() {
        for(q in listOf("cerca un ristorante vicino a saluzzo","cerca un ristorante a saluzzo")) {
            val r=route(q).intent
            check(r.poiCategory=="restaurant" && r.destination=="saluzzo" && !r.isIntermediatePoiStop)
        }
    }
    @Test fun decodedSemanticRejectionIsNotAnEngineFailure() {
        val phrase="cerca un ristorante vicino a saluzzo"
        val invalid=NluPrediction(setOf("POINT_TO_POINT","POI_RESTAURANT"),emptyList(),0.99)
        val failure=runCatching { NluIntentMapper.mapEnginePrediction(phrase,invalid,NluText.normalize(phrase)) }.exceptionOrNull()
        check(failure is NluSemanticRejection)
        val next="andiamo a torino"
        val pred=NluPrediction(setOf("POINT_TO_POINT"),listOf(NluSpan("DESTINATION",10,16,"torino")),0.99)
        val result=NluIntentMapper.mapEnginePrediction(next,pred,NluText.normalize(next))
        check(result.intent.destination=="torino" && result.raw==pred)
    }
}
