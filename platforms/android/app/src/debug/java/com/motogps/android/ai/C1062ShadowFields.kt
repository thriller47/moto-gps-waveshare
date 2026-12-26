package com.motogps.android.ai

import org.json.*

fun clean(s:String?)=s?.let{NluText.normalize(it).text}
fun fields(i:AiRouteIntent):JSONObject=JSONObject().apply{
 put("dest",clean(i.destination)?:JSONObject.NULL);put("wp",JSONArray(i.waypoints.map(::clean)));put("loop",i.isRoundTrip)
 put("time",i.maxDurationMin?:JSONObject.NULL);put("km",i.targetDistanceKm?:JSONObject.NULL)
 put("avoid",i.avoidHighways);put("curves",i.curvyLevel.name);put("hairpins",i.preferHairpins);put("asphalt",i.asphaltOnly)
 put("weather",i.avoidBadWeather);put("tourist",JSONArray(i.touristCategories.sorted()));put("poi",i.poiCategory?:JSONObject.NULL);put("stop",clean(i.poiStopLocation)?:JSONObject.NULL);put("service",i.serviceAlongRoute);put("no",i.noAction);put("nearAnchor",i.nearbyNamedAnchor)
}
