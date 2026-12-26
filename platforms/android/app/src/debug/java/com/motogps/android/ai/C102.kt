package com.motogps.android.ai

import com.motogps.android.ai.C7AndroidBridge.Proposal

/** Offline only. Reparse complete clauses with C7 and verify grounded neural slots.
 * No generated location names. Stops and edits keep their typed contracts. */
internal object C102 {
    private fun norm(x:String)=NluText.normalize(x).text.trim()
    private fun block(reason:String)=C10Policy.Decision(null,reason)
    private fun words(p:String)=Regex("""\b(?:$p)\b""")
    private val unsafe=words("""oppure|anzi|forse|o|invece|non(?! piove\b)|quanto|quando|se|domani|ieri|prenot\w*|annulla|cancella|rimuovi|sostituisci|aggiungi|salta|sposta|sapere|piacerebbe|lascia perdere|a che ora|volevo sapere|stavo|potrei|arriverei""")
    private val incomplete=words("""(?:passando|in|a|ad|da|di|per|verso|con|senza|evita|evitando|il|lo|la|l|le|gli|e|o|tra|fra|poi|prima|un|una|né|ne|ma|fino|solo)$""")
    private val stop=words("""fermandoci|fermiamoci|fermiamo|sost[ae]|pausa|deviazione|met[aà] strada|tra \d+|fra \d+""")
    private val directive=Regex("""^(?:(?:per favore|senti) )?(?:(?:mi )?(?:indicami|indichi|dammi|mostrami|mostri|dai) (?:la strada|le indicazioni|il percorso|un percorso|un itinerario)(?: in moto)? (?:per (?:arrivare (?:fino )?a |raggiungere )?|fino ad? |verso )|(?:vorrei|voglio) (?:arrivare|andare|raggiungere) in moto (?:fino ad? |ad? |in )?|(?:portami|guidami|accompagnami|andiamo|vai|naviga) in moto (?:fino ad?|ad?|in|verso) )""")
    private val firstPass=Regex(""" passando (?:prima )?(?:da|per) """)
    private val repeated=Regex(""" (?:e(?: poi)?|poi) (?:da|per) """)
    private val badSlot=words("""^da|^per|^e|^poi|^a |^ad |in moto|fino a|su strade|per strade|mostrando|visitando|evitando|autostrad[ae]|sterrat[oi]|curve|tornanti|senza|passando|fermandoci|poi|quindi|attraverso|invece|visitare|per vedere|vorrei|andare|lungo il|cercando|con bel tempo""")
    private const val road="(?:le |l )?autostrad[ae]"
    private const val dirt="(?:(?:gli |lo )?sterrat[oi]|(?:le )?strade bianche)"
    private val dual=Regex(""" (?:evitando|evita|senza|escludendo|escludi) (?:$road (?:e|né|ne) $dirt|$dirt (?:e|né|ne) $road)$""")
    private val avoid=Regex(""" (?:e )?(?:senza|evitando|evita|escludendo|escludi) (?:prendere )?$road$""")
    private val allow=Regex(""" (?:e )?(?:usa pure|prendi pure|consenti|usando|prendendo) $road$""")
    private val paved=Regex(""" (?:e )?(?:solo (?:su )?asfalto|(?:senza|evitando|evita|escludendo|escludi) $dirt)$""")
    private val curve=Regex(""" (?:e )?(?:(?:su|per) strade )?(?:con )?(tante curve|molte curve|qualche curva|poche curve|meno curve|belle curve)$""")
    private val remaining=words("""autostrad[ae]|sterrat[oi]|curve|curva|ghiaia|asfalt\w*|strade bianche|pedagg\w*|traghett\w*|senza|evit\w*|fuoristrada""")
    private val rawNumber=Regex("""\d\s*[-,./]\s*[\d\p{L}]|\d\p{L}""")
    fun invalid(q:String):Boolean {
        val s=norm(q)
        return q.length !in 1..500 || unsafe.containsMatchIn(s) || incomplete.containsMatchIn(s) ||
            rawNumber.containsMatchIn(q) || Regex("""\b(?:da|per) (?:e|poi) (?:da|per)\b""").containsMatchIn(s)
    }
    fun decide(q:String, base:Proposal, bert:AiRouteIntent?, spans:List<String>,
               previous:C10Policy.Decision, parse:(String)->Proposal):C10Policy.Decision {
        if(invalid(q)) return block("unsafe_or_incomplete")
        val text=norm(q)
        if(base is Proposal.RouteWithStop || stop.containsMatchIn(text) || base is Proposal.BareLocality ||
            (base is Proposal.Route && base.intent.poiCategory!=null)) return previous
        if(base !is Proposal.Route && base !is Proposal.Clarify) return block("wrong_context")
        var s=text
        var highway:Boolean?=null
        var surface=false
        var level:CurvyLevel?=null
        while(true) {
            val m=listOf(dual,avoid,allow,paved,curve).firstNotNullOfOrNull { rx->rx.find(s)?.let{rx to it} } ?: break
            val (rx,match)=m
            if (rx==dual || rx==avoid || rx==allow) {
                if(highway!=null) return block("duplicate_highway")
                highway=rx!=allow
            }
            if (rx==dual || rx==paved) {
                if(surface) return block("duplicate_surface")
                surface=true
            }
            if(rx==curve) {
                if(level!=null) return block("duplicate_curves")
                level=when(match.groupValues[1]){
                    "meno curve","poche curve"->CurvyLevel.LOW
                    "qualche curva"->CurvyLevel.MEDIUM
                    else->CurvyLevel.HIGH
                }
            }
            s=s.substring(0,match.range.first)
        }
        val head=directive.find(s)
        val chain=firstPass.find(s)
        val repeat=chain!=null && repeated.containsMatchIn(s.substring(chain.range.last+1))
        if(s==text && head==null && !repeat) return previous
        if (s.isBlank() || incomplete.containsMatchIn(s) || remaining.containsMatchIn(s)) return block("unconsumed_preference")
        // Do not turn malformed punctuation or a command separator into a route.
        if (Regex("""[;!?]|[.](?=\s*\S)""").containsMatchIn(q)) return block("boundary")
        val normalized=if(head!=null) s.replaceFirst(directive,"portami a ") else s
        val via=firstPass.find(normalized)
        val core=if(repeat && via!=null){
            val tail=normalized.substring(via.range.last+1)
            if (tail.startsWith("e ") || tail.startsWith("poi ")) return block("missing_stop")
            normalized.substring(0,via.range.last+1)+tail.replace(repeated," e poi ")
        } else normalized
        val p=parse(core.replaceFirst(Regex("""^(?:vorrei|voglio) fare (?=(?:un )?(?:giro|anello|circuito) )"""),""))
        val prior=C10Policy.decide(core,p,null)
        val reviewed=C101.decide(core,p,null,emptyList(),prior,parse)
        val route=reviewed.draft as? Proposal.Route ?: return block("unresolved_core")
        val intent=route.intent
        if(intent.poiCategory!=null || intent.noAction || !intent.hasRouteTarget) return block("unsupported_core")
        val names=listOfNotNull(intent.destination)+intent.waypoints
        if(names.any { badSlot.containsMatchIn(norm(it)) || " "+norm(it)+" " !in " $text " })
            return block("slot_integrity")
        if (repeat && (intent.waypoints.size<2 || intent.waypoints.size!=1+repeated.findAll(s).count()))
            return block("waypoint_count")
        if (!intent.isRoundTrip && (head!=null || repeat)) {
            val wanted=listOfNotNull(intent.destination?.let{"DESTINATION:"+norm(it)})+
                intent.waypoints.map{"WAYPOINT:"+norm(it)}
            val found=spans.map{it.substringBefore(':')+":"+norm(it.substringAfter(':'))}
            if (wanted!=found || bert==null || bert.noAction || bert.poiCategory!=null)
                return block("role_mismatch")
        }
        if (bert!=null && !bert.noAction && bert.hasRouteTarget) {
            if (bert.isRoundTrip!=intent.isRoundTrip || (bert.destination!=null &&
                bert.destination.let(::norm)!=intent.destination?.let(::norm)) ||
                (bert.waypoints.isNotEmpty() && bert.waypoints.map(::norm)!=intent.waypoints.map(::norm)) ||
                (bert.maxDurationMin!=null && bert.maxDurationMin!=intent.maxDurationMin) ||
                (bert.targetDistanceKm!=null && bert.targetDistanceKm!=intent.targetDistanceKm))
                return block("target_conflict")
        }
        val explicit=route.explicitPreferences.toMutableSet()
        if (highway!=null && !explicit.add("avoid_highways")) return block("highway_conflict")
        if (surface && !explicit.add("asphalt_only")) return block("surface_conflict")
        if (level!=null && !explicit.add("curvy_level")) return block("curve_conflict")
        val result=intent.copy(transcript=q,rawSttTranscript=q,avoidHighways=highway ?: intent.avoidHighways,
            asphaltOnly=surface || intent.asphaltOnly,curvyLevel=level ?: intent.curvyLevel)
        return C10Policy.Decision(Proposal.Route(result,explicit),"verified_clauses")
    }
}
