package com.motogps.android.ai

import org.junit.Test

class C7Shadow14RoutingTest {
    @Test fun onlyFreeWeatherLoopUsesWeatherExplorer() {
        val p=C7Runtime.routeProposal("giro ad anello di 2 ore verso est dove c'è bel tempo",
            {null},{_,_->false}) as C7AndroidBridge.Proposal.Route
        val i=p.intent
        check(MotoAiRouteMapper.isWeatherExplorerRequest(i))
        check(!MotoAiRouteMapper.isFreeExplorerRequest(i))
        check(!MotoAiRouteMapper.isWeatherExplorerRequest(i.copy(waypoints=listOf("dogliani"))))
        check(!MotoAiRouteMapper.isWeatherExplorerRequest(i.copy(poiCategory="restaurant")))
        check(!MotoAiRouteMapper.isWeatherExplorerRequest(i.copy(preferHairpins=true)))
        check(MotoAiRouteMapper.isFreeExplorerRequest(i.copy(avoidBadWeather=false)))
        val mapped=MotoAiRouteMapper.map(i).getOrThrow() as MappedAiRouteAction.CircularTourPlan
        check(mapped.orientationDegrees==90 && mapped.waypointQueries.isEmpty())
    }
}
