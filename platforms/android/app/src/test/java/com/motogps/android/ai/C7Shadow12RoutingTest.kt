package com.motogps.android.ai

import org.junit.Test

class C7Shadow12RoutingTest {
    @Test fun orientedFreeLoopReachesPlannerWithoutDestinationLookup() {
        for ((word,degrees) in mapOf("nord" to 0,"est" to 90,"sud" to 180,"ovest" to 270)) {
            val proposal=C7Runtime.routeProposal("giro ad anello di 100 km verso $word senza autostrade",
                {null},{_,_->false}) as C7AndroidBridge.Proposal.Route
            val intent=proposal.intent
            check(MotoAiRouteMapper.isFreeExplorerRequest(intent))
            val action=MotoAiRouteMapper.map(intent).getOrThrow() as MappedAiRouteAction.CircularTourPlan
            check(action.orientationDegrees==degrees && action.distanceKm==100)
            check(action.waypointQueries.isEmpty() && action.preferences.avoidHighways)
        }
    }
}
