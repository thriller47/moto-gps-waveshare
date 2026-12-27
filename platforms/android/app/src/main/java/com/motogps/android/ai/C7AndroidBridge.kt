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
    private val allowedStopKeys=setOf("kind","category","timing","value","max_extra_minutes","max_extra_km","budget_explicit","location")
    private fun stop(x:Map<*,*>):StopSpec? {
        if(!x.keys.all{it in allowedStopKeys}) return null
        val category=x["category"] as? String ?: return null
        val timing=x["timing"] as? String ?: return null
        val value=x["value"] as? Int ?: return null
        val maxExtraMinutes=x["max_extra_minutes"] as? Int ?: return null
        val maxExtraKm=x["max_extra_km"] as? Int ?: return null
        val rawBudget=x["budget_explicit"] as? List<*> ?: return null
        val explicitBudget=ArrayList<String>(rawBudget.size)
        for(item in rawBudget) explicitBudget.add(item as? String ?: return null)
        val location=x["location"]?.let { it as? String ?: return null }
        return StopSpec(category,timing,value,maxExtraMinutes,maxExtraKm,explicitBudget,location)
    }
    fun proposal(text:String,editable:Boolean,allowDirectAddress:Boolean=false):Proposal{
        val result=C7Parser.parse(text,editable,allowDirectAddress)
        val d=result.draft?:return Proposal.Clarify(result.reason)
        if(result.status=="conditional") {
            val dest=d["destination"] as? String ?: return Proposal.Clarify("invalid_draft_schema")
            return Proposal.BareLocality(dest)
        }
        if(result.status!="draft")return Proposal.Clarify(result.reason)
        val kind=d["kind"] as? String ?: return Proposal.Clarify("invalid_draft_schema")
        if(kind=="smart_stop") return Proposal.EditStop(stop(d) ?: return Proposal.Clarify("invalid_draft_schema"))
        if(kind=="add_place") {
            val place=d["place"] as? String ?: return Proposal.Clarify("invalid_draft_schema")
            return Proposal.EditPlace(place,false)
        }
        if(kind=="replace_destination") {
            val dest=d["destination"] as? String ?: return Proposal.Clarify("invalid_draft_schema")
            return Proposal.EditPlace(dest,true)
        }
        val p=d["preferences"] as? Map<*,*>?:emptyMap<Any,Any>()
        val rawService=d["service"]
        val srv=if(rawService==null) null else {
            val map=rawService as? Map<*,*> ?: return Proposal.Clarify("invalid_draft_schema")
            stop(map) ?: return Proposal.Clarify("invalid_draft_schema")
        }
        val poi=when(val rawCat=d["category"]) {
            null -> null
            is String -> categories[rawCat] ?: return Proposal.Clarify("unknown_poi_category")
            else -> return Proposal.Clarify("invalid_draft_schema")
        }
        val waypoints=when(val rawWp=d["waypoints"]) {
            null -> emptyList()
            is List<*> -> rawWp.map { it as? String ?: return Proposal.Clarify("invalid_draft_schema") }
            else -> return Proposal.Clarify("invalid_draft_schema")
        }
        // V7.2 defaults retained: asphalt true, highways allowed, low curvy.
        // Never translate smart-stop constraints into legacy POI-only fields.
        val intent=AiRouteIntent(destination=d["destination"] as? String,
            avoidHighways=p["avoid_highways"] as? Boolean?:false,
            curvyLevel=when(p["curvy_level"]){"high"->CurvyLevel.HIGH;"medium"->CurvyLevel.MEDIUM;else->CurvyLevel.LOW},
            isRoundTrip=kind=="round_trip",
            maxDurationMin=(d["target"] as? Int).takeIf{d["target_unit"]=="minutes"},
            waypoints=waypoints,
            asphaltOnly=p["asphalt_only"] as? Boolean?:true,
            avoidBadWeather=p["avoid_bad_weather"] as? Boolean?:false,
            transcript=text,rawSttTranscript=text,poiCategory=poi,
            targetDistanceKm=(d["target"] as? Int).takeIf{d["target_unit"]=="km"},
            nearbyNamedAnchor=kind=="service_near_anchor",
            roundTripOrientationDegrees=d["orientation"] as? Int)
        val explicit=p.keys.filterIsInstance<String>().toSet()
        return if(srv==null)Proposal.Route(intent,explicit) else Proposal.RouteWithStop(intent,srv,explicit)
    }
}
