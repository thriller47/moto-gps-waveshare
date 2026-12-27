package com.motogps.android.map

import com.motogps.android.jni.GeoPointE6
import org.json.JSONObject
import org.junit.Test

class NextRouteCoverageTest {
    private fun route(lon:Double=7.02) = JSONObject("""{"coordinates":[[7,44],[$lon,44]]}""")
    private fun roads(b:NextRouteCoverage.Box):List<MapRoadSegment> {
        val x=(b.w+b.e)/2;val y=(b.s+b.n)/2
        return listOf(MapRoadSegment(2,50,y,x-1000,y,x+1000,
            listOf(GeoPointE6(y,x-1000),GeoPointE6(y,x+1000))))
    }
    @Test fun allSamplesNeedActualNearbyRoads() {
        var calls=0
        check(NextRouteCoverage.check(route(),{0L}) { calls++;roads(it) }==NextRouteCoverage.State.COVERED_SAMPLES)
        check(calls>=3)
        check(NextRouteCoverage.check(route(),{0L}) { emptyList() }==NextRouteCoverage.State.MISSING_SAMPLE)
        var n=0
        check(NextRouteCoverage.check(route(),{0L}) { if(++n==2) emptyList() else roads(it) }==NextRouteCoverage.State.MISSING_SAMPLE)
        check(NextRouteCoverage.check(route(),{0L}) { b -> roads(b).map {
            it.copy(points=it.points.map { p->p.copy(latitudeE6=p.latitudeE6+2500) })
        } }==NextRouteCoverage.State.MISSING_SAMPLE)
    }
    @Test fun uncertaintyNeverCertifiesCoverage() {
        check(NextRouteCoverage.check(route(),{0L}) { null }==NextRouteCoverage.State.UNKNOWN)
        check(NextRouteCoverage.check(route(20.0),{0L}) { error("over cap") }==NextRouteCoverage.State.UNKNOWN)
        check(NextRouteCoverage.check(JSONObject("""{"coordinates":[[7,44],[null,44],[8,44]]}"""),{0L}) { error("invalid") }==NextRouteCoverage.State.UNKNOWN)
        var now=0L
        check(NextRouteCoverage.check(route(),{now}) { now+=5_000_000_000L;roads(it) }==NextRouteCoverage.State.UNKNOWN)
    }
}
