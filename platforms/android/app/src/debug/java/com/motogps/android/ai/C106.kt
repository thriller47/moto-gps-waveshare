package com.motogps.android.ai

import com.motogps.android.ai.C7AndroidBridge.Proposal
import com.motogps.android.routing.RoutePreferences
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** Search is an inert proposal, never a route or an edit. Null town means GPS.
 * Catalog IDs are those of the existing two Android search engines. */
internal enum class PoiCatalog106 { SERVICE, TOURIST }
internal data class PoiZone106(
    val catalog:PoiCatalog106,
    val category:String,
    val town:String?,
    val requestedTerm:String?=null
)
internal sealed interface Review106 {
    data class Zone(val search:PoiZone106):Review106
    data class Other(val candidate:Review105):Review106
    data class Refuse(val reason:String):Review106
}
internal object C106 {
    private const val verb="(?:cerca|cercami|trova|trovami|mostrami|mostraci|fammi vedere|cerco|mi trovi|mi cerchi)"
    private const val article="(?:(?:un|una|uno|il|lo|la|i|gli|le|dei|degli|delle|qualche) |l['’])?"
    private const val here="(?:in zona|qui vicino|vicino a me|intorno a me|nei dintorni|nelle vicinanze|in questa zona|qui intorno)"
    private const val there="(?:vicino ad?|nei dintorni di|nei pressi di|dalle parti di|presso|ad?|in)"
    private val head=Regex("^$verb ")
    private val local=Regex("^$verb $article(.+?) $here$")
    private val named=Regex("^$verb $article(.+?) $there (.+)$")
    private val termArticle=Regex("^(?:un|una|uno|il|lo|la|i|gli|le|dei|degli|delle|qualche) ")
    private val townShape=Regex("""[\p{L}\p{M}]+(?:['’‐‑-][\p{L}\p{M}]+)*(?: [\p{L}\p{M}]+(?:['’‐‑-][\p{L}\p{M}]+)*){0,7}""")
    private val townResidue=Regex("""\b(?:non|senza|evita|evitando|passando|fermandoci|poi|oppure|anche|e|o|verso|me|qui|zona|per|entro|vicino|dopo|prima|portami|andiamo|vai|guidami|cerca|trova|mostrami|fammi|cancella|annulla|imposta|sosta|pedaggi|autostrad[ae]|lungo|tragitto|percorso|strada|con|ma|se|grazie|possibilmente|durante|viaggio|fino|quindi|continua|prosegui|proseguendo|continuando|arrivare)\b""")
    private val townEdge=Regex("""(?:^| )(?:a|ad|da|di|in|il|la|le|lo|l|dei|del|delle|della|un|una)$""")
    private val unsupported=Regex("""farmac(?:ia|ie)|parcheggi[oi]""")
    private fun norm(q:String)=Normalizer.normalize(q,Normalizer.Form.NFC).lowercase(Locale.ROOT).trim()
        .replace(Regex("""[\s\p{Z}]+""")," ").replace(Regex("""[.!?]$"""),"")
    private fun validTown(t:String)=townShape.matches(t) && !townResidue.containsMatchIn(t) &&
        !townEdge.containsMatchIn(t)

    // One catalog selection, one syntax for every category. Reuse the
    // authoritative existing normalization and tourist parser, not a second map.
    private fun category(raw:String):Pair<PoiCatalog106,String>? {
        val phrase=raw.removePrefix("qualche ").replaceFirst(termArticle,"")
        C7TouristSearch.parse("cerca $phrase in zona")?.let{return PoiCatalog106.TOURIST to it.category}
        val service=MotoAiRouteParser.normalizePoiCategory(phrase)
            ?: if(phrase=="posto per mangiare") "restaurant" else null
        return service?.let{PoiCatalog106.SERVICE to it}
    }

    private fun zone(q:String):Review106? {
        val s=norm(q)
        if(!head.containsMatchIn(s))return null
        val l=local.matchEntire(s)
        val n=if(l==null) named.matchEntire(s) else null
        val m=l ?: n ?:return null
        val term=m.groupValues[1].trim()
        val cat=category(term)
        if(cat==null) {
            // These are legitimate requests but the current exact category
            // backend has no corresponding ID. Do not invent category coverage.
            if(unsupported.matches(term))return Review106.Refuse("poi_category_unavailable")
            return null
        }
        // Do not register an unsafe or punctuated composite as a zone.
        if(C102.invalid(q) || Regex("""[;,.!?]""").containsMatchIn(s))
            return Review106.Refuse("poi_query_integrity")
        val town=n?.groupValues?.get(2)
        if(town!=null && !validTown(town))return Review106.Refuse("poi_center_integrity")
        return Review106.Zone(PoiZone106(cat.first,cat.second,town,term))
    }

    private fun lift(old:Review105):Review106 = when(old) {
        is Review105.Refuse -> Review106.Refuse(old.reason)
        is Review105.ServiceZone -> Review106.Zone(PoiZone106(PoiCatalog106.SERVICE,old.category,old.town))
        is Review105.Other -> if(old.candidate is Review104.Zone)
            Review106.Zone(PoiZone106(PoiCatalog106.TOURIST,old.candidate.search.category,old.candidate.search.town))
            else Review106.Other(old)
        is Review105.Trip -> {
            val t=old.candidate
            val i=t.intent
            // Only already accepted, pure POI requests become zones. No route,
            // preferences, stop, waypoint or itinerary scope may disappear.
            val cat=i.poiCategory
            if(cat in MotoAiRouteParser.VALID_POI_CATEGORIES && !i.isRoundTrip && !i.serviceAlongRoute &&
                i.waypoints.isEmpty() && i.touristCategories.isEmpty() && i.poiStopLocation==null &&
                t.stop==null && t.explicit.isEmpty() && t.style==null &&
                !i.noAction && i.maxDurationMin==null && i.targetDistanceKm==null &&
                !i.avoidHighways && !i.avoidBadWeather && !i.preferHairpins && i.curvyLevel==CurvyLevel.LOW)
                Review106.Zone(PoiZone106(PoiCatalog106.SERVICE,cat!!,i.destination))
            else Review106.Other(old)
        }
        else -> Review106.Other(old)
    }

    fun decide(q:String,edit:Boolean,neural:AiRouteIntent?,spans:List<String>,stored:RoutePreferences,
               parse:(String)->Proposal):Review106 {
        if(!edit && q.length in 1..500)zone(q)?.let{return it}
        return lift(C105.decide(q,edit,neural,spans,stored,parse))
    }

    fun export(v:Review106):JSONObject=when(v) {
        is Review106.Refuse->JSONObject().put("clarify",v.reason)
        is Review106.Other->C105.export(v.candidate)
        is Review106.Zone->JSONObject().apply {
            val z=v.search
            put("poiSearch",JSONObject().put("catalog",z.catalog.name).put("category",z.category)
                .put("scope",if(z.town==null)"CURRENT_POSITION" else "NAMED_LOCALITY")
                .put("town",z.town?:JSONObject.NULL).put("requestedTerm",z.requestedTerm?:JSONObject.NULL))

        }
    }
}
