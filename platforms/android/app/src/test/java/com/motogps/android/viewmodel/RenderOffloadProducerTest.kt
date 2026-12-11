package com.motogps.android.viewmodel

import com.motogps.android.jni.*
import org.junit.Assert.*
import org.junit.Test

class RenderOffloadProducerTest {
    private val origin=GeoPointE6(44000000,7000000)
    private val full=listOf(origin,GeoPointE6(44001000,7000000),GeoPointE6(44002000,7000000))
    private val snap=MotoBLENavigationSnapshot("navigating","online","navigation","continue","clear",
        true,true,false,false,false,false,4,5,0,0,100,10,0,100,360,50,0,10,0,0,"")
    private fun input():RenderOffloadProducer.Input {
        val route=MotoBLERouteGeometry(routeToken=4,routeGeneration=5,totalPointCount=full.size,
            viewOrigin=origin,points=full)
        val window=RouteGeometryWindow.around(route,44.0,7.0,0.0)
        val frame=LocalRenderFrame(snap,origin,full,emptyList(),positionFixElapsedMs=1000,
            matchedShapeProgressM=0.0)
        val roads=MotoBLEMapScene(viewOrigin=origin,roads=listOf(MotoBLEMapRoadPolyline(3,full)))
        return RenderOffloadProducer.Input(7,1,frame,window,roads,MotoBLESpeedAlert(0,0),
            RenderOffloadProducer.Coverage(origin,900.0),1.0,1100)
    }
    @Test fun stableBasisAndCameraOnlyUpdate() {
        val p=RenderOffloadProducer();val i=input()
        val a=p.build(i) as RenderOffloadProducer.Output.Candidate
        val s=a.scene!!
        assertEquals(RenderPoint(0,0),a.camera.center)
        assertTrue(s.route[1].y<0)
        assertEquals(1L,s.identity.sceneRevision)
        val b=p.build(i.copy(nowMs=1200,zoom=2.0)) as RenderOffloadProducer.Output.Candidate
        assertNull(b.scene);assertEquals(a.camera.identity,b.camera.identity)
        assertEquals(2L,b.camera.serial);assertTrue(b.camera.scaleQ12>a.camera.scaleQ12)
    }
    @Test fun rejectsUnprovenCoverageAndStaleFix() {
        val i=input()
        val p=RenderOffloadProducer()
        assertEquals("coverage_guard",(p.build(i.copy(coverage=i.coverage.copy(radiusM=500.0))) as RenderOffloadProducer.Output.Legacy).reason)
        assertEquals("fix_age",(p.build(i.copy(nowMs=2501)) as RenderOffloadProducer.Output.Legacy).reason)
        assertEquals("progress",(p.build(i.copy(frame=i.frame.copy(matchedShapeProgressM=null))) as RenderOffloadProducer.Output.Legacy).reason)
    }
    @Test fun rejectsChangedRouteAndUnpairedAlert() {
        val i=input();val p=RenderOffloadProducer()
        assertEquals("route_identity",(p.build(i.copy(route=i.route.copy(routeGeneration=6))) as RenderOffloadProducer.Output.Legacy).reason)
        assertEquals("alert_identity",(p.build(i.copy(alert=MotoBLESpeedAlert(4,5,100,full[1]))) as RenderOffloadProducer.Output.Legacy).reason)
    }
    @Test fun newGeometryRevisesSceneAndPreservesSpans() {
        val i=input();val p=RenderOffloadProducer()
        p.build(i)
        val roads=i.roads.copy(roads=i.roads.roads+MotoBLEMapRoadPolyline(1,full.reversed()))
        val b=p.build(i.copy(roads=roads)) as RenderOffloadProducer.Output.Candidate
        assertEquals(2L,b.scene!!.identity.sceneRevision)
        assertEquals(listOf(RenderSpan(0,3,3),RenderSpan(3,3,1)),b.scene.spans)
    }
}
