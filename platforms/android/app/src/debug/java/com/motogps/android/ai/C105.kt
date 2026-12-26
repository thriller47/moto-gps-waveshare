package com.motogps.android.ai

import com.motogps.android.ai.C7AndroidBridge.Proposal
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import org.json.JSONArray
import org.json.JSONObject

/** All results are candidates. No search, mutation, routing or external effect. */
internal sealed interface Review105 {
    data class Refuse(val reason:String): Review105
    data class Other(val candidate:Review104): Review105
    data class Default(val change:C7ProfileChange,val effective:RoutePreferences,val warnings:List<String>): Review105
    data class Trip(val candidate:Review104.Trip,val warnings:List<String>): Review105
    data class ServiceZone(val category:String,val town:String?): Review105
}

/** One policy for both proposed DEFAULT and TRIP snapshots.
 * Hard user avoidance preferences must not disappear under shortest.
 * The explicitly selected shortest style takes precedence over a soft
 * preference for highways; that limitation is carried as a warning.
 */
internal object Compatibility105 {
    fun conflict(p:RoutePreferences):String? = when {
        p.style==RouteStyle.SHORTEST && p.avoidHighways -> "shortest_ignores_highway_avoidance"
        p.style==RouteStyle.SHORTEST && p.avoidTolls -> "shortest_ignores_tolls"
        else -> null
    }
    fun warnings(p:RoutePreferences):List<String> =
        if(p.style==RouteStyle.SHORTEST && p.preferHighways) listOf("shortest_ignores_prefer_highways") else emptyList()

    fun defaults(change:C7ProfileChange,base:RoutePreferences):Review105 {
        val requested=change.style ?: base.style
        val effective=change.applyTo(base)
        // Do not offer a confirmation which silently changes the selected style.
        if(effective.style!=requested) return Review105.Refuse("incompatible_default_profile")
        conflict(effective)?.let{return Review105.Refuse(it)}
        return Review105.Default(change,effective,warnings(effective))
    }
    fun trip(v:Review104.Trip,stored:RoutePreferences):Review105 {
        val effective=v.effective ?: return Review105.Refuse("unresolved_preferences")
        // C7 used to silently translate an already inconsistent remembered
        // shortest+avoidHighways into secondary. An explicit curve/profile
        // change can legitimately resolve that conflict.
        if(v.style==null && stored.style==RouteStyle.SHORTEST &&
            "curvy_level" !in v.explicit && effective.style!=RouteStyle.SHORTEST)
            return Review105.Refuse("incompatible_inherited_profile")
        conflict(effective)?.let{return Review105.Refuse(it)}
        return Review105.Trip(v,warnings(effective))
    }
}

internal object C105 {
    private fun no(s:String)=Review105.Refuse(s)
    private fun norm(x:String)=NluText.normalize(x).text.trim()
    private fun word(x:String)=Regex("""\b(?:$x)\b""")
    private val boundary=Regex("""[;]|[!?.](?=\s*\S)""")
    private const val searchVerb="(?:cerca|cercami|trova|trovami|mostrami|fammi vedere)"
    private const val article="(?:(?:un|una|il|lo|la|i|gli|le|dei|degli|delle|qualche) )?"
    private const val fuel="(?:benzinaio|distributore(?: di (?:benzina|carburante))?|stazione di servizio)"
    private const val town="[\\p{L}]+(?: [\\p{L}]+){0,7}"
    private val fuelNamed=Regex("""^$searchVerb $article$fuel (?:vicino ad?|nei dintorni di|ad?|in) ($town)$""")
    private val fuelHere=Regex("""^$searchVerb $article$fuel(?: in zona| qui vicino| vicino a me| intorno a me| nei dintorni)$""")
    private val unsafeTown=word("""non|senza|evita|evitando|passando|fermandoci|poi|oppure|anche|e|o|verso|me|qui|zona|per|entro|vicino|dopo|prima|portami|andiamo|vai|guidami|cerca|trova|mostrami|fammi|cancella|annulla|imposta|sosta|pedaggi|autostrada""")
    private fun validTown(t:String)=t.isNotBlank() && !unsafeTown.containsMatchIn(t) &&
        !word("""(?:a|ad|da|di|in|il|la|le|lo)$""").containsMatchIn(t)

    private val queryPrefix=Regex("""^(?:fammi vedere|mostrami|cerca|trova|cercami|trovami|vediamo|troviamo|cerchiamo) """)
    private val independentAfter=word("""(?:e(?: poi)?|poi|quindi) (?:portami|portaci|guidami|andiamo|vai|naviga|cerca|trova|mostrami|fammi vedere|annulla|cancella|avvia|imposta|aggiungi|salta|sposta)""")
    private val touristJourney=Regex("""^(?:(?:facciamo|fammi|crea|organizza|proponimi) (?:un |il )?(?:percorso|itinerario)) (?:tra|per) (.+?) fino ad? .+$""")
    private val touristAlong=Regex("""^(?:troviamo|cerchiamo|cerca|trova|mostrami|fammi vedere|vediamo) (.+?) lungo (?:la strada|il percorso|il tragitto) (?:per|verso) .+$""")
    private val visitTail=word("""per (?:vedere|visitare)|visitando""")
    private val tortuous=Regex("""(?<![\p{L}])tortuos(?:ità|ita)(?![\p{L}])""")
    private val namedZoneTail=Regex(""" (?:vicino ad?|nei dintorni di|ad?|in) ($town)$""")
    private val localZoneTail=Regex(""" (?:in zona|qui vicino|vicino a me|intorno a me|nei dintorni)$""")
    private val touristZoneAlias=Regex("""^(?:fammi vedere|vediamo|troviamo|cerchiamo) """)
    private fun knownCategory(p:String):String? {
        val x=p.removePrefix("qualche ")
        val id=C7TouristSearch.parse("cerca $x in zona")?.category ?: return null
        return when(id){"spiagge"->"spiaggia";"terme","consigliati","panorami"->null;else->id}
    }

    private const val avoid="(?:evita|evitando|senza|escludi|escludendo)"
    private const val tolls="(?:i )?pedaggi"
    private const val highways="(?:le |l |la )?autostrad[ae]"
    private val tollPair=Regex(""" (?:e )?$avoid (?:$tolls e $highways|$highways e $tolls)$""")
    private val tollTail=Regex(""" (?:e )?$avoid $tolls$""")
    private val tollClause=word("""(?:$avoid|niente|usa|pagando|consenti) (?:i )?pedaggi""")
    private data class Toll(val core:String)
    private fun toll(s:String): Toll? {
        tollPair.find(s)?.let{return Toll(s.substring(0,it.range.first)+" senza autostrada")}
        tollTail.find(s)?.let{return Toll(s.substring(0,it.range.first))}
        return null
    }
    private fun lift(v:Review104,stored:RoutePreferences):Review105 = when(v) {
        is Review104.Refuse -> no(v.reason)
        is Review104.Defaults -> Compatibility105.defaults(v.change,stored)
        is Review104.Trip -> Compatibility105.trip(v,stored)
        else -> Review105.Other(v)
    }

    fun decide(q:String,edit:Boolean,neural:AiRouteIntent?,spans:List<String>,
               stored:RoutePreferences,parse:(String)->Proposal):Review105 {
        if(edit) return lift(C104.decide(q,true,neural,spans,stored,parse),stored)
        if(q.length !in 1..500) return no("length")
        val s=norm(q)
        if(queryPrefix.containsMatchIn(s) && independentAfter.containsMatchIn(s))
            return no("multiple_commands")

        // Fully consumed service-zone syntax, preserving the literal centre.
        // No second geographic lookup and no inference-based insertion of a centre.
        if(!boundary.containsMatchIn(q) && !C102.invalid(q)) {
            if(fuelHere.matches(s)) return Review105.ServiceZone("fuel",null)
            fuelNamed.matchEntire(s)?.let {
                val centre=it.groupValues[1]
                if(!validTown(centre)) return no("zone_integrity")
                return Review105.ServiceZone("fuel",centre)
            }
            if(touristZoneAlias.containsMatchIn(s)) {
                val zone=C7TouristSearch.parse(s.replaceFirst(touristZoneAlias,"cerca "))
                if(zone!=null) {
                    if(zone.town?.let{!validTown(it)}==true) return no("zone_integrity")
                    return Review105.Other(Review104.Zone(zone))
                }
            }
        }

        // Category phrases must be represented or explicitly refused. A genuine
        // geographic waypoint (e.g. passiamo per Castel del Monte) is untouched.
        val requestedCategories=mutableListOf<String>()
        val tourism=touristJourney.matchEntire(s) ?: touristAlong.matchEntire(s)
        if(tourism!=null) {
            val categories=tourism.groupValues[1].split(" e ").map(::knownCategory)
            if(categories.any{it==null}) return no("unknown_tourist_category")
            requestedCategories.addAll(categories.filterNotNull())
        }
        // If a direct zone instruction with a known category would fall through
        // to an itinerary, reject that change of operation. Match whole tail.
        val directZone = queryPrefix.containsMatchIn(s) &&
            (namedZoneTail.containsMatchIn(s) || localZoneTail.containsMatchIn(s)) &&
            !word("lungo|passando|fermandoci").containsMatchIn(s)

        val t=toll(C7Runtime.normalizedInput(q).replace(Regex("""[!?]$"""),""))
        if(t!=null) {
            if(boundary.containsMatchIn(q) || C102.invalid(q) || tollClause.containsMatchIn(t.core) ||
                t.core.isBlank() || queryPrefix.containsMatchIn(t.core)) return no("toll_clause_integrity")
            // Reparse the complete remaining request. A route or a typed stop
            // must still be independently grounded by C104/C7.
            val draft=C104.decide(t.core,false,neural,spans,stored.copy(avoidTolls=true),parse)
            val trip=draft as? Review104.Trip ?: return if(draft is Review104.Refuse) no(draft.reason) else no("toll_scope")
            if(trip.intent.poiCategory!=null || trip.effective?.avoidTolls!=true ||
                (trip.intent.avoidHighways && "avoid_highways" !in trip.explicit)) return no("toll_scope")
            val merged=trip.copy(intent=trip.intent.copy(transcript=q,rawSttTranscript=q),
                explicit=trip.explicit+"avoid_tolls")
            if(requestedCategories.any{it !in merged.intent.touristCategories}) return no("lost_tourist_category")
            if(visitTail.containsMatchIn(s) && merged.intent.touristCategories.isEmpty() && merged.stop==null)return no("lost_visit")
            if(tortuous.containsMatchIn(s) && "curvy_level" !in merged.explicit &&
                listOfNotNull(merged.intent.destination).plus(merged.intent.waypoints).none{tortuous.containsMatchIn(it)})
                return no("unresolved_curve_preference")
            if("avoid_highways" in merged.explicit && !word("autostrad[ae]").containsMatchIn(t.core))
                return no("unresolved_highway_preference")
            return Compatibility105.trip(merged,stored)
        }
        if(tollClause.containsMatchIn(s)) return no("unresolved_toll_clause")

        val old=C104.decide(q,false,neural,spans,stored,parse)
        if(old is Review104.Trip) {
            if(directZone && (old.intent.poiCategory==null || old.intent.serviceAlongRoute || old.stop!=null || old.intent.isRoundTrip)) return no("zone_as_route")
            if(requestedCategories.any{it !in old.intent.touristCategories}) return no("lost_tourist_category")
            if(visitTail.containsMatchIn(s) && old.intent.touristCategories.isEmpty() && old.stop==null) return no("lost_visit")
            if(tortuous.containsMatchIn(s) && "curvy_level" !in old.explicit &&
                listOfNotNull(old.intent.destination).plus(old.intent.waypoints).none{tortuous.containsMatchIn(it)})
                return no("unresolved_curve_preference")
        }
        return lift(old,stored)
    }

    fun export(v:Review105):JSONObject=when(v){
        is Review105.Refuse->JSONObject().put("clarify",v.reason)
        is Review105.Other->C104.export(v.candidate)
        is Review105.ServiceZone->JSONObject().apply {
            // Existing consumer shape for replay, typed Zone above is the authority.
            put("intent",fields(AiRouteIntent(v.town,false,CurvyLevel.LOW,false,null,poiCategory=v.category)))
            put("explicit",JSONArray());put("reason","service_zone")
            put("serviceZone",JSONObject().put("category",v.category).put("town",v.town?:JSONObject.NULL))
        }
        is Review105.Default->JSONObject().apply {
            put("profile",v.change.toString());put("effectiveStyle",v.effective.style.name)
            put("defaultSnapshot",JSONObject().put("style",v.effective.style.name)
                .put("avoidHighways",v.effective.avoidHighways).put("avoidTolls",v.effective.avoidTolls)
                .put("avoidFerries",v.effective.avoidFerries).put("preferHighways",v.effective.preferHighways)
                .put("curveLevel",v.effective.curveLevel).put("excludeUnpaved",v.effective.excludeUnpaved))
            if(v.warnings.isNotEmpty())put("warnings",JSONArray(v.warnings))
        }
        is Review105.Trip->C104.export(v.candidate).apply {
            if(v.warnings.isNotEmpty())put("warnings",JSONArray(v.warnings))
        }
    }
}
