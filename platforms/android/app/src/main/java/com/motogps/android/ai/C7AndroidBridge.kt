package com.motogps.android.ai

/** Adapter to the existing Android route schema. This adapter does not perform
 * search, calculate an itinerary, mutate the editor or start navigation.
 * The caller must pass the proposal through the original review pipeline.
 * Bare requests remain unresolved until the caller does an exact locality
 * lookup and an explicit choice; they never fall through to BERTino.
 */
internal object C7AndroidBridge {
    data class StopSpec(val category:String,val timing:String,val value:Int,
        val maxExtraMinutes:Int,val maxExtraKm:Int,val explicitBudget:List<String>,val location:String?)
    sealed interface Proposal {
        data class Route(val intent:AiRouteIntent,val explicitPreferences:Set<String> = emptySet()):Proposal
        // Separate type: an integration cannot accidentally treat a combined
        // command as an ordinary ready-to-review route and discard its stop.
        data class RouteWithStop(val baseIntent:AiRouteIntent,val pendingStop:StopSpec,val explicitPreferences:Set<String> = emptySet()):Proposal
        data class EditStop(val request:StopSpec):Proposal
        data class EditPlace(val query:String,val replaceDestination:Boolean):Proposal
        data class BareLocality(val query:String):Proposal
        data class Clarify(val reason:String):Proposal
    }
    // Category naming matches existing AiRouteIntent POI vocabulary.
    private val categories=mapOf("coffee" to "cafe","food" to "restaurant","fuel" to "fuel","bar" to "bar","hotel" to "hotel")
    private fun stop(x:Map<*,*>):StopSpec {
        require(x.keys.all{it in setOf("kind","category","timing","value","max_extra_minutes","max_extra_km","budget_explicit","location")})
        return StopSpec(x["category"] as String,x["timing"] as String,x["value"] as Int,x["max_extra_minutes"] as Int,x["max_extra_km"] as Int,
            (x["budget_explicit"] as List<*>).map{it as String},x["location"] as? String)
    }
    fun proposal(text:String,editable:Boolean):Proposal{
        val result=C7Parser.parse(text,editable)
        val d=result.draft?:return Proposal.Clarify(result.reason)
        if(result.status=="conditional")return Proposal.BareLocality(d.getValue("destination") as String)
        if(result.status!="draft")return Proposal.Clarify(result.reason)
        val kind=d.getValue("kind") as String
        if(kind=="smart_stop")return Proposal.EditStop(stop(d))
        if(kind=="add_place")return Proposal.EditPlace(d.getValue("place") as String,false)
        if(kind=="replace_destination")return Proposal.EditPlace(d.getValue("destination") as String,true)
        val p=d["preferences"] as? Map<*,*>?:emptyMap<Any,Any>()
        val srv=(d["service"] as? Map<*,*>)?.let(::stop)
        val poi=(d["category"] as? String)?.let{categories.getValue(it)}
        // V7.2 defaults retained: asphalt true, highways allowed, low curvy.
        // Never translate smart-stop constraints into legacy POI-only fields.
        val intent=AiRouteIntent(destination=d["destination"] as? String,
            avoidHighways=p["avoid_highways"] as? Boolean?:false,
            curvyLevel=when(p["curvy_level"]){"high"->CurvyLevel.HIGH;"medium"->CurvyLevel.MEDIUM;else->CurvyLevel.LOW},
            isRoundTrip=kind=="round_trip",
            maxDurationMin=(d["target"] as? Int).takeIf{d["target_unit"]=="minutes"},
            waypoints=(d["waypoints"] as? List<*>)?.map{it as String}?:emptyList(),
            asphaltOnly=p["asphalt_only"] as? Boolean?:true,
            avoidBadWeather=p["avoid_bad_weather"] as? Boolean?:false,
            transcript=text,rawSttTranscript=text,poiCategory=poi,
            targetDistanceKm=(d["target"] as? Int).takeIf{d["target_unit"]=="km"},
            nearbyNamedAnchor=kind=="service_near_anchor")
        val explicit=p.keys.filterIsInstance<String>().toSet()
        return if(srv==null)Proposal.Route(intent,explicit) else Proposal.RouteWithStop(intent,srv,explicit)
    }
}
