package com.motogps.android.viewmodel

import org.junit.Test

class ExplorerWeatherLoopTest {
    private val origin=44.5 to 7.5
    private val departure=100_000L
    private val dry=ExplorerWeather.Reading(18.0,5.0,0.0,10.0,15.0,0.0,0)
    private val rain=dry.copy(probability=80.0,precipitation=1.0,code=61)
    private fun plan(n:Int,duration:Long) = ExplorerWeather.Plan("route$n",
        (0..4).map { i ->
            val offset=if(i in 1..3) (n+1)*0.1+i*0.005 else 0.0
            ExplorerWeather.Sample(origin.first+offset,origin.second, i*20.0,duration*i/4)
        })

    @Test fun actualPassageTimeControlsRiskAndUnknownIsNotGoodWeather() {
        val plans=listOf(plan(0,7200),plan(1,3600),plan(2,4500))
        val ranked=ExplorerWeather.rankLoopWeather(plans,origin,departure) { points,epochs ->
            check(points.size==10 && points.first()==origin)
            points.indices.map { p ->
                epochs.map { t ->
                    when {
                        p==1 && t==departure+1800 -> rain
                        p==4 && t!=departure+900 -> rain // not on route 1 at that time
                        p==7 && t==departure+1125 -> null
                        else -> dry
                    }
                }
            }
        }
        check(ranked.map{it.index}==listOf(1,0,2)) { ranked }
        check(ranked.first().risk.riskLevel==ExplorerWeather.RiskLevel.NONE)
        check(ranked[1].risk.riskLevel==ExplorerWeather.RiskLevel.HIGH)
        check(ranked.last().risk.riskLevel==ExplorerWeather.RiskLevel.UNKNOWN)
        check(ranked.last().notice.contains("non verificato"))
    }

    @Test fun returnTimeIsCheckedAndBudgetIsBoundedToOneRequest() {
        var calls=0
        val plans=(0..5).map{plan(it,3600L+it*900)}
        val ranked=ExplorerWeather.rankLoopWeather(plans,origin,departure) { points,epochs ->
            calls++
            check(points.size==19)
            points.indices.map { p -> epochs.map { t ->
                if(p==0 && t==departure+3600) rain else dry
            } }
        }
        check(calls==1 && ranked.size==6)
        check(ranked.last().index==0)
        check(ranked.last().risk.riskLevel==ExplorerWeather.RiskLevel.HIGH)
    }

    @Test fun unknownAndEmptyProfilesPreserveExistingOrder() {
        val plans=listOf(plan(0,7200),ExplorerWeather.Plan("empty",emptyList()),plan(2,3600))
        val ranked=ExplorerWeather.rankLoopWeather(plans,origin,departure) { _,_->emptyList() }
        check(ranked.map{it.index}==listOf(0,1,2))
        check(ranked.all{it.risk.riskLevel==ExplorerWeather.RiskLevel.UNKNOWN})
        var calls=0
        val allEmpty=ExplorerWeather.rankLoopWeather(listOf(plans[1]),origin,departure) {_,_-> calls++;emptyList() }
        check(calls==0 && allEmpty.single().risk.riskLevel==ExplorerWeather.RiskLevel.UNKNOWN)
    }

    @Test fun wideSearchKeepsEightPlansAndAllFourDirections() {
        val plans=RoadDnaExplorer.stopPlans(origin.first,origin.second,100,0,emptyList(),wideDirections=true)
        check(plans.size==8)
        val apices=plans.take(4).map{it[1]}
        check(apices[0].latitude>origin.first && apices[1].longitude>origin.second &&
            apices[2].latitude<origin.first && apices[3].longitude<origin.second)
        val east=RoadDnaExplorer.stopPlans(origin.first,origin.second,100,90,emptyList())
        check(east.size<=8 && east.all{it[1].longitude>origin.second})
        val mandatory=listOf(PlaceSearchResult("Tappa","","",44.6,7.6))
        check(RoadDnaExplorer.stopPlans(origin.first,origin.second,100,0,mandatory,true)==
            RoadDnaExplorer.stopPlans(origin.first,origin.second,100,0,mandatory,false))
    }
}
