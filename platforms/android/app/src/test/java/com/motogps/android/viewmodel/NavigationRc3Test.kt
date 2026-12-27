package com.motogps.android.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationRc3Test {
    @Test fun feasibleRouteSurvivesWeatherCutAndOrderWithoutExtraRequests() {
        val origin=44.5 to 7.5
        val seconds=listOf(121L,128L,132L,118L,120L).map { it*60 }
        val dry=ExplorerWeather.Reading(18.0,5.0,0.0,10.0,15.0,0.0,0)
        val fog=dry.copy(code=45)
        val plans=seconds.mapIndexed { n,duration ->
            ExplorerWeather.Plan("route$n", (0..4).map { i ->
                ExplorerWeather.Sample(origin.first+(if(i in 1..3) (n+1)*0.1+i*0.005 else 0.0),
                    origin.second,i*20.0,duration*i/4)
            })
        }
        var calls=0
        val ranked = ExplorerWeather.rankLoopWeather(plans,origin,100_000L) { points,epochs ->
            calls++
            points.map { point -> epochs.map { if(point.first>44.85) fog else dry } }
        }
        assertEquals(1,calls)
        assertTrue(ranked.take(3).all { seconds[it.index]>7200 })
        val selected=ExplorerDurationPolicy.takeKeepingFeasible(ranked,3,120) { seconds[it.index] }
        assertEquals(ranked.take(2),selected.take(2))
        assertTrue(seconds[selected.last().index]<=7200)
        assertTrue(selected.last().risk.riskLevel!=ExplorerWeather.RiskLevel.NONE)
        assertEquals(listOf(118L*60,120L*60),ExplorerDurationPolicy.within(seconds,120){it})
        assertEquals(ranked.take(3),ExplorerDurationPolicy.takeKeepingFeasible(ranked,3,100){seconds[it.index]})
        assertEquals(ranked.take(3),ExplorerDurationPolicy.takeKeepingFeasible(ranked,3,null){seconds[it.index]})
    }

    @Test fun durationBudgetSurvivesSamePreviewButNotNewSearchOrSavedTour() {
        val budget=PreviewDurationBudget()
        budget.begin(120)
        repeat(3) { assertEquals(120,budget.forReplan(true)) }
        assertNull(budget.forReplan(false))
        budget.clear()
        assertNull(budget.forReplan(true))
        budget.begin(90)
        budget.begin(null)
        assertNull(budget.forReplan(true))
    }

    @Test fun explicitC7MediumCurvesSurviveConstrainedExplorer() {
        val defaults = com.motogps.android.routing.RoutePreferences(avoidTolls=true, excludeUnpaved=true)
        val intent = com.motogps.android.ai.AiRouteIntent(null,false,
            com.motogps.android.ai.CurvyLevel.MEDIUM,true,120,waypoints=listOf("Alba"))
        val snapshot = com.motogps.android.ai.C7ProfilePolicy.forRoute(defaults,intent,setOf("curvy_level"))
        val routed = ExplorerRoutingPreferences.resolve(defaults,ExplorerProfile.TOURING,snapshot)
        assertEquals(snapshot,routed)
        assertEquals(2,routed.curveLevel)
        val costing = routed.applyTo(org.json.JSONObject()).getJSONObject("costing_options")
            .getJSONObject("motorcycle")
        assertEquals(0.8,costing.getDouble("use_curvature"),0.00001)
        assertTrue(routed.avoidTolls && routed.excludeUnpaved)
        assertEquals(1,ExplorerRoutingPreferences.resolve(defaults,ExplorerProfile.TOURING,null).curveLevel)
    }

    @Test fun permanentNextFailureSuppressesLastGoodEvenAtSamePosition() {
        assertTrue(AndroidRoadContextPolicy.visible(false,0.0))
        assertTrue(AndroidRoadContextPolicy.visible(false,1200.0))
        assertFalse(AndroidRoadContextPolicy.visible(false,1200.01))
        assertFalse(AndroidRoadContextPolicy.visible(true,0.0))
        assertFalse(AndroidRoadContextPolicy.visible(true,100.0))
        assertFalse(AndroidRoadContextPolicy.visible(false,Double.NaN))
    }
}
