package com.motogps.android.ai

import org.junit.Test
import com.motogps.android.routing.CircularTourPlanner
import com.motogps.android.viewmodel.PlaceSearchResult

class C7Shadow11RoutingTest {
    private fun intent(q:String)=(C7Runtime.routeProposal(q,{null},{_,_->false}) as C7AndroidBridge.Proposal.Route).intent

    @Test fun freeLoopsUseDefaultDistanceWithoutForcingImplicitStops() {
        val free=intent("giro ad anello")
        check(MotoAiRouteMapper.isFreeExplorerRequest(free))
        check((MotoAiRouteMapper.map(free).getOrThrow() as MappedAiRouteAction.CircularTourPlan).distanceKm==
            CircularTourPlanner.DEFAULT_DISTANCE_KM)
        check(!MotoAiRouteMapper.isFreeExplorerRequest(free.copy(waypoints=listOf("dogliani"))))
        check(!MotoAiRouteMapper.isFreeExplorerRequest(free.copy(avoidBadWeather=true)))
        check(!MotoAiRouteMapper.isFreeExplorerRequest(free.copy(preferHairpins=true)))
        check(!MotoAiRouteMapper.isFreeExplorerRequest(free.copy(poiCategory="restaurant")))
        check(!MotoAiRouteMapper.isFreeExplorerRequest(free.copy(touristCategories=listOf("museo"))))
    }

    @Test fun directPoiCannotRouteToTheSearchCentreWithoutASelectedService() {
        val centre=PlaceSearchResult("Saluzzo","","",latitude=44.65,longitude=7.49)
        val poi=PlaceSearchResult("Ristorante","","",latitude=44.66,longitude=7.50)
        for(q in listOf("cerca un ristorante vicino a saluzzo","cerca un ristorante a saluzzo")) {
            val request=intent(q)
            check(runCatching {
                MotoAiRouteMapper.resolveDestinationRouteTargets(request,emptyList(),emptyList(),emptyList(),centre,null)
            }.exceptionOrNull() is IllegalArgumentException)
            check(MotoAiRouteMapper.resolveDestinationRouteTargets(request,emptyList(),emptyList(),emptyList(),centre,poi).second==poi)
        }
    }
}
