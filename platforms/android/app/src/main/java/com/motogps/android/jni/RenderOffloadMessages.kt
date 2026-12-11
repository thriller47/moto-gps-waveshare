package com.motogps.android.jni

/** E1b wire models; not connected to the navigation sender. */
data class RenderPoint(val x:Int,val y:Int)
data class RenderSpan(val first:Int,val count:Int,val roadClass:Int)
data class RenderWaypoint(val index:Int,val point:RenderPoint)
data class RenderIdentity(val sessionId:Long,val streamEpoch:Long,val sceneRevision:Long,
                          val routeToken:Long,val routeGeneration:Long)
data class RenderScene(val identity:RenderIdentity,val mode:Int,
    val min:RenderPoint,val max:RenderPoint,val route:List<RenderPoint>,
    val roads:List<RenderPoint>,val spans:List<RenderSpan>,
    val waypoints:List<RenderWaypoint> = emptyList(),val alerts:List<RenderPoint> = emptyList())
data class RenderCamera(val identity:RenderIdentity,val serial:Long,val fixAgeMs:Int,
    val center:RenderPoint,val headingCdeg:Int,val scaleQ12:Int,val anchorXQ4:Int,
    val anchorYQ4:Int,val perspective:Int=0,val flags:Int=1)
data class RenderReset(val sessionId:Long,val streamEpoch:Long,val reason:Int)
