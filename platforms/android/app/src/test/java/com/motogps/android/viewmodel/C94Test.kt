package com.motogps.android.viewmodel

import org.junit.Test
import kotlinx.coroutines.runBlocking

class C94Test {
    @Test fun explicitLimits() {
        val defaults = StopLimits.defaults(SmartStopKind.HOTEL)
        check(defaults == StopLimits(20,30,15))
        val r = SmartStopRequest(SmartStopKind.HOTEL,SmartStopWhen.HALF,0,12,6)
        val fixed = defaults.applyTo(r,listOf("km","minutes"))
        check(fixed.wider() == fixed.copy(radiusKm=20))
        check(!fixed.allowsRevision(fixed.copy(maxExtraKm=15)))
        check(!fixed.allowsRevision(fixed.copy(kind=SmartStopKind.FOOD)))
        val partial = defaults.applyTo(r,listOf("minutes"))
        check(partial.wider().maxExtraMinutes==12 && partial.wider().maxExtraKm==25)
        check(partial.allowsRevision(partial.wider()))
    }

    @Test fun progressive() = runBlocking {
        val points = listOf(44.0 to 7.0, 44.09 to 7.0, 44.18 to 7.0)
        val baseline = SmartStopRoute(points, listOf(SmartStopRoute.Leg(2,20000,1800)),20000,1800)
        val end = PlaceSearchResult("Arrivo","","",44.18,7.0)
        val place = PlaceSearchResult("Hotel","","",44.09,7.0)
        val request = StopLimits.defaults(SmartStopKind.HOTEL).applyTo(
            SmartStopRequest(SmartStopKind.HOTEL,SmartStopWhen.HALF),emptyList())
        for (minimum in listOf(4,15)) {
            val radii = mutableSetOf<Int>()
            val result = SmartStopPlanner.searchAlongRoute(request,end,emptyList(),
                route = { stops -> if (stops.isEmpty()) baseline else SmartStopRoute(points, listOf(
                    SmartStopRoute.Leg(1,10000,900),SmartStopRoute.Leg(2,10000,1200)),20000,2100)
                },
                lookup = { _,_,radius,_ ->
                    radii.add(radius)
                    if(radius>=minimum) listOf(place) else emptyList()
                })
            check(result.candidates.size == 1 && radii.first()==4 && radii.last()==minimum)
        }
    }

    @Test fun exactTowns() {
        val a = PhotonOfflineRanking.Candidate("Castro","","","Bergamo","Lombardia","","city",1.0,45.8,10.06)
        val b = a.copy(city="Lecce",region="Puglia",lat=40.0,lon=18.4)
        val village = b.copy(kind="locality")
        check(PhotonOfflineRanking.settlementOptions("castro", listOf(a,a,b,village)) == listOf(a,b))
        check(PhotonOfflineRanking.uniqueSettlement("castro",listOf(a,b)) == null)
        check(PhotonOfflineRanking.uniqueSettlement("castro",listOf(a,village)) == a)
    }
}
