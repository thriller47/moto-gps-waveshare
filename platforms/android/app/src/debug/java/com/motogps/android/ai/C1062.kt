package com.motogps.android.ai

import com.motogps.android.ai.C7AndroidBridge.Proposal
import com.motogps.android.routing.RoutePreferences
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** Search is an inert proposal, never a route or an edit. Null town means GPS.
 * Catalog IDs are those of the existing two Android search engines. */
internal object C1062 {
    private const val verb="(?:cerca|cercami|trova|trovami|mostrami|mostraci|fammi vedere|cerco|mi trovi|mi cerchi)"
    private const val article="(?:(?:un|una|uno|il|lo|la|i|gli|le|dei|degli|delle|qualche) |l['’])?"
    private const val here="(?:in zona|qui vicino|vicino a me|intorno a me|nei dintorni|nelle vicinanze|in questa zona|qui intorno)"
    private const val there="(?:vicino ad?|nei dintorni di|nei pressi di|dalle parti di|presso|ad?|in)"
    private val head=Regex("^$verb ")
    private val local=Regex("^$verb $article(.+?) $here$")
    private val named=Regex("^$verb $article(.+?) $there (.+)$")
    private val termArticle=Regex("^(?:un|una|uno|il|lo|la|i|gli|le|dei|degli|delle|qualche) ")
    // Terminal elision is allowed only on an internal word, not at the end of a centre.
    private const val word = """[\p{L}\p{M}]+(?:['’‐‑-][\p{L}\p{M}]+)*"""
    private val townShape=Regex("""(?:(?:$word)['’]? ){0,7}$word""")
    private val townResidue=Regex("""\b(?:non|senza|evita|evitando|passando|fermandoci|poi|oppure|anche|e|o|verso|me|qui|zona|per|entro|vicino|dopo|prima|portami|andiamo|vai|guidami|cerca|trova|mostrami|fammi|cancella|annulla|imposta|sosta|pedaggi|autostrad[ae]|lungo|tragitto|percorso|strada|con|ma|se|grazie|possibilmente|durante|viaggio|fino|quindi|continua|prosegui|proseguendo|continuando|arrivare)\b""")
    private val townEdge=Regex("""(?:^| )(?:a|ad|da|di|in|il|la|le|lo|l|dei|del|delle|della|un|una)$""")
    private val unsupported=Regex("""farmac(?:ia|ie)|parcheggi[oi]""")
    private fun norm(q:String)=Normalizer.normalize(q,Normalizer.Form.NFC).lowercase(Locale.ROOT).trim()
        .replace(Regex("""[\s\p{Z}]+""")," ").replace(Regex("""[.!?]$"""),"")
    private fun validTown(t:String)=townShape.matches(t) && !townResidue.containsMatchIn(t) &&
        !townEdge.containsMatchIn(t)

    private sealed interface Anchor {
        data object GPS:Anchor
        data class Named(val literal:String):Anchor
        data object Unresolved:Anchor
    }
    private val articleRef=Regex("^(?:(?:il|lo|la|i|gli|le) |l['’])")
    private val gpsRef=Regex("""(?:me|noi|qui|qua|(?:mia|nostra) posizione(?: (?:attuale|corrente))?|posizione (?:attuale|corrente)|(?:punto |luogo )?(?:dove|in cui) (?:sono|siamo|mi trovo|ci troviamo)(?: (?:ora|adesso|in questo momento))?)""")
    private val contextualRef=Regex("""(?:(?:mia|nostra) (?:casa|abitazione|meta|destinazione|partenza|arrivo)|(?:casa|abitazione|lavoro|ufficio)(?: (?:mia|nostra|tua|vostra|di .+))?|(?:punto|luogo) (?:di |della |del )?(?:arrivo|partenza|destinazione|incontro|sosta)(?: .+)?|(?:meta|destinazione|arrivo|partenza|prossima tappa|ultima tappa|tappa precedente|tappa successiva|fine del viaggio|fine del percorso)(?: (?:attuale|finale|precedente|prossima|mia|nostra))?|(?:dove|in cui) .+|(?:mia|nostra|mio|nostro) .+)""")
    // References are semantic classes, not possible toponyms. Match entire
    // tails only; never remove a token from a compound literal locality.
    private fun reference(t:String):Anchor? {
        val x=norm(t).replaceFirst(articleRef,"")
        return when {
            gpsRef.matches(x)->Anchor.GPS
            contextualRef.matches(x)->Anchor.Unresolved
            else->null
        }
    }
    private val refPrep="""(?:vicino (?:ad?|al|alla|allo|all['’]|ai|alle|agli)|(?:nei dintorni|nei pressi|dalle parti) (?:di|del|della|dello|dell['’]|dei|delle|degli)|presso)"""
    private val refNamed=Regex("^$verb $article(.+?) $refPrep (.+)$")
    /** Centre evidence is reconstructed from the original NFC/casefolded
     * transcription, never from parser/NER strings. The suffix must consume
     * the complete query after the recognized category phrase. */
    private data class Proof(val term:String,val catalog:PoiCatalog106?,val id:String?,val anchor:Anchor,val explicit:Boolean)
    private val lead=Regex("^(?:per favore )?(?:(?:$verb|cerchiamo|mi serve|mi servono|vorrei vedere|suggeriscimi|dove posso fare|dove possiamo fare) )?")
    private val localProof=Regex("""(?:in zona|qui vicino|vicino a me|intorno a me|attorno a me|nei dintorni|nelle (?:mie |nostre )?vicinanze|in questa zona|qui intorno)""")
    private const val vicinity="""(?:vicino|intorno|attorno)"""
    private const val district="""(?:nei dintorni|nei pressi|dalle parti)"""
    private val plainScope=Regex("""(?:(?:$vicinity (?:a|ad)|$district di|presso|a|ad|in) )(.+)""")
    private val articleScope=Regex("""(?:(?:$vicinity (?:al|alla|allo|ai|alle|agli)|$district (?:del|della|dello|dei|delle|degli)|al|alla|allo|ai|alle|agli) )(.+)""")
    private val elidedScope=Regex("""(?:$vicinity all['’]|$district dell['’]|all['’]) *(.+)""")
    private fun scope(t:String):Anchor? {
        if(localProof.matches(t))return Anchor.GPS
        val plain=plainScope.matchEntire(t)
        if(plain!=null){
            val tail=plain.groupValues[1]
            return reference(tail) ?: if(validTown(tail)) Anchor.Named(tail) else Anchor.Unresolved
        }
        // Articulated/elided prepositions distinguish personal/current
        // references; do not guess an article for an ambiguous named town.
        val article=articleScope.matchEntire(t) ?: elidedScope.matchEntire(t)
        if(article!=null)return reference(article.groupValues[1]) ?: Anchor.Unresolved
        return null
    }
    private fun safe(q:String,s:String)=q.length in 1..500 && !C102.invalid(q) && !Regex("[;,.!?]").containsMatchIn(s)
    private fun prove(q:String,expected:PoiZone106?=null):Proof? {
        val s=norm(q)
        if(!safe(q,s))return null
        val body=s.replaceFirst(lead,"")
        // Split only at word boundaries; exact category aliases disambiguate
        // short/weak centre prepositions from words inside a literal name.
        val candidates=mutableListOf<Proof>()
        for(i in body.indices.filter{body[it]==' '}+body.length){
            val raw=body.substring(0,i).trim()
            val term=raw.replaceFirst(termArticle,"")
            val cat=category(term)
            // Generic objects can enter only via a verified legacy POI and
            // an explicit scope; they cannot create a new category.
            val generic=expected!=null && term=="qualcosa"
            if(cat==null && !generic)continue
            if(expected!=null && cat!=null && cat!=(expected.catalog to expected.category))continue
            val tail=body.substring(i).trim()
            val a=if(tail.isEmpty() && !generic)Anchor.GPS else scope(tail)
            if(a!=null)candidates+=Proof(term,cat?.first,cat?.second,a,tail.isNotEmpty())
        }
        return candidates.singleOrNull()
    }
    private fun foldTown(s:String)=Normalizer.normalize(s,Normalizer.Form.NFKD).lowercase(Locale.ROOT)
        .replace(Regex("""\p{M}+"""),"").replace(Regex("""['’‐‑-]""")," ")
        .replace(Regex("""\s+""")," ").trim()
    private fun zoneFor(q:String,z:PoiZone106,onGpsConflict:()->Unit = {}):Review106 {
        val p=prove(q,z) ?: return Review106.Refuse("poi_center_integrity")
        return when(val a=p.anchor){
            Anchor.GPS->{
                if(z.town!=null && reference(z.town)==null) onGpsConflict()
                Review106.Zone(z.copy(town=null))
            }
            is Anchor.Named->{
                // A missing centre is recovered from the proven literal;
                // a conflicting non-null legacy centre is not silently replaced.
                if(z.town!=null && foldTown(z.town)!=foldTown(a.literal))
                    Review106.Refuse("poi_center_integrity")
                else Review106.Zone(z.copy(town=a.literal))
            }
            Anchor.Unresolved->Review106.Refuse("poi_center_integrity")
        }
    }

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
        val r=if(l==null)refNamed.matchEntire(s)?.takeIf{reference(it.groupValues[2])!=null} else null
        val n=if(l==null && r==null) named.matchEntire(s) else null
        val m=l ?: r ?: n ?:return null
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
        val town=(n ?: r)?.groupValues?.get(2)
        return zoneFor(q,PoiZone106(cat.first,cat.second,town,term))
    }

    internal fun lift(q:String,old:Review105,onGpsConflict:()->Unit = {}):Review106 = when(old) {
        is Review105.Refuse -> Review106.Refuse(old.reason)
        is Review105.ServiceZone -> zoneFor(q,PoiZone106(PoiCatalog106.SERVICE,old.category,old.town),onGpsConflict)
        is Review105.Other -> if(old.candidate is Review104.Zone)
            zoneFor(q,PoiZone106(PoiCatalog106.TOURIST,old.candidate.search.category,old.candidate.search.town),onGpsConflict)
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
                zoneFor(q,PoiZone106(PoiCatalog106.SERVICE,cat!!,i.destination),onGpsConflict)
            else Review106.Other(old)
        }
        else -> Review106.Other(old)
    }

    fun decide(q:String,edit:Boolean,neural:AiRouteIntent?,spans:List<String>,stored:RoutePreferences,
               parse:(String)->Proposal):Review106 = decide(q,edit,neural,spans,stored,{},parse)

    fun decide(q:String,edit:Boolean,neural:AiRouteIntent?,spans:List<String>,stored:RoutePreferences,
               onGpsConflict:()->Unit,parse:(String)->Proposal):Review106 {
        if(!edit && q.length in 1..500)zone(q)?.let{return it}
        val previous=lift(q,C105.decide(q,edit,neural,spans,stored,parse),onGpsConflict)
        if(!edit && previous is Review106.Refuse){
            // Exact category + complete explicit scope is a self-contained
            // local command, including an ordinary noun-only utterance.
            val p=prove(q)
            if(p!=null && p.explicit && p.catalog!=null && p.id!=null){
                // Do not turn a source-vs-legacy conflict into a new result.
                // Rescue only a refusal from the preceding parser, not one
                // raised when checking an accepted legacy POI.
                if(previous.reason in setOf("unverified","unsupported_neural","missing_neural") && p.anchor!=Anchor.Unresolved){
                    val town=(p.anchor as? Anchor.Named)?.literal
                    return zoneFor(q,PoiZone106(p.catalog,p.id,town,p.term))
                }
            }
        }
        return previous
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
