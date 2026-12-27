package com.motogps.android.ai

import com.motogps.android.viewmodel.PlaceSearchResult
import com.motogps.android.routing.ValhallaRouteLocations
import com.motogps.android.viewmodel.StopAnchor
import com.motogps.android.viewmodel.SmartStopKind
import com.motogps.android.viewmodel.SmartStopRequest
import com.motogps.android.viewmodel.SmartStopWhen

/** Bound to the reviewed intent, including the exact bare-name resolution. */
data class C7RouteContext(
    val intent: AiRouteIntent,
    val requiredStop: SmartStopRequest? = null,
    val bareTarget: PlaceSearchResult? = null,
    val explicitPreferences: Set<String> = emptySet(),
    val selectedPlaces: Map<String,PlaceSearchResult> = emptyMap()
)

internal object C7Runtime {
    // Never strip decimal punctuation, signs, numeric ranges or sentence boundaries.
    private const val street = """(?:via|viale|piazza|piazzale|corso|vicolo|largo|strada|borgata|frazione)"""
    private val civic = Regex("""\b($street(?: \p{L}+){1,8}?) (?:al )?(?:numero|civico|numero civico) ([1-9]\d{0,3})(?= |$)""")
    private val way = Regex("""\bpassando (?:prima )?(?:dal|dallo|dalla|dalle|dagli|dai|dall) """)
    private val sequence = Regex("""^facciamo tappa (?:a|ad|in) ([\p{L} ]+) prima di arrivare (?:a|ad|in) ([\p{L} ]+)$""")
    // Only complete weather clauses. Keep the existing avoidBadWeather semantics.
    private val goodWeather = Regex("""\b(?:(?:con (?:il )?|dove (?:c [eè]|fa|ci sia) |cercando (?:il )?)(?:bel tempo|tempo bello|buon tempo)|(?:evitando|evita|senza) (?:il )?maltempo|(?:evitando|evita|senza) (?:la )?pioggia|dove non piove)(?: e senza (?:il )?vento forte)?(?=$| (?:e )?(?:(?:senza|con|evita|evitando|fermandoci|facendo|passando) |verso (?:nord|est|sud|ovest)(?= |$)))""")
    private val loopWeatherBeforeDirection = Regex(
        """^(${C7Grammar.LOOP_DEFAULT}(?: (?:di|da) .+?)?) evita maltempo (verso (?:nord|est|sud|ovest)(?: (?:di|da) .+)?)(?:$)""")

    fun normalizedInput(text: String): String {
        if (text.length > 500) return ""
        val s = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC)
            .lowercase(java.util.Locale.ROOT).trim()
            .replace(Regex("""(?<=[\p{L}\d])\.$"""), "")
            .replace(Regex("""\ball['’](?=\p{L})"""), "a l ")
            .replace(Regex("""(?<=\p{L})['’‐‑-](?=\p{L})"""), " ")
            .replace(Regex("""[\s\p{Z}]+"""), " ")
            .replace(Regex(""", *(?=(?:e )?(?:passando|fermandoci|fermiamoci|(?:con|facendo|facciamo) (?:una )?(?:sosta|pausa|tappa)|evitando|senza|solo asfalto) )"""), " ")
            .replace(Regex("""\b($street(?: \p{L}+){1,8}), *(?=(?:al )?(?:numero |civico )?[1-9]\d{0,3}(?: |$))"""), "$1 ")
            .replace(Regex("""\bsenza prendere (?:le |l )?autostrad[ae]\b"""), "senza autostrada")
            .replace(Regex("""\bper un boccone$"""), "per mangiare un boccone")
            .replace(Regex("""^aggiungi una sosta panoramica (?=tra |fra )"""), "aggiungi una sosta per un punto panoramico ")
            .replace(Regex("""\bpassando prima (da|per) """), "passando $1 ")
            .replace(Regex("""^voglio fare (?:un )?(?=giro |anello |circuito )"""), "")
            .replace(Regex("""^(giro(?: ad anello| circolare)?|anello|circuito) (con (?:tante|molte|poche|belle) curve) (?:di|da) (?:massimo )?((?:\d{1,3}|[\p{L}]+) (?:ore|ora|minuti|km|chilometri))\b"""),
                "$1 di $3 $2")
            .replace(Regex("""(?:, *| )(?:con )?strade (?:molto )?guidate$"""), " con tante curve")
            .replace(goodWeather, "evita maltempo")
            .replace(loopWeatherBeforeDirection, "$1 $2 evita maltempo")
            .replace(Regex("""\bcon belle curve(?= (?:e )?evita maltempo|$)"""), "con tante curve")
            .replace(way, "passando da ")
            .replace(Regex("""\b(e poi|poi) (?:da|per) """), "$1 ")
            .replace(civic, "$1 $2")
        return sequence.matchEntire(s)?.let {
            "passiamo da "+it.groupValues[1]+" per andare a "+it.groupValues[2]
        } ?: s
    }

    fun clarification(text: String, reason: String): String = when {
        "evita maltempo" in normalizedInput(text) ->
            "Per tenere conto del meteo indica una meta oppure la durata o i chilometri del giro."
        normalizedInput(text).endsWith(" evitando") -> "Non ho capito cosa vuoi evitare. Ripeti il comando."
        reason == "ambiguous_number" -> "Indica un solo numero civico, per esempio «via Roma 12 a Torino»."
        reason == "via_ambiguous" -> "Indica la via con il comune oppure usa «passando da» per una tappa."
        reason == "loop_waypoints_ambiguous" -> "Separa le località del giro con «e» e specifica eventuali omonimi."
        reason == "too_many_loop_waypoints" -> "Il giro contiene troppe tappe. Indicane al massimo ${ValhallaRouteLocations.MAX_STOPS}."
        reason == "unresolved_stop_clause" || reason == "service_tail" ->
            "Non ho capito la sosta. Ripeti la richiesta usando «con una sosta a…»."
        reason == "dangling_connector" -> "Il comando sembra incompleto. Ripetilo per intero."
        reason == "ambiguous_query_conjunction" -> "Indica una sola destinazione e specifica le eventuali tappe."
        else -> "Non ho capito il comando. Ripeti la richiesta specificando la destinazione o il servizio."
    }

    private fun stopKind(category: String) = when (category) {
        "coffee", "bar" -> SmartStopKind.COFFEE
        "food" -> SmartStopKind.FOOD
        "fuel" -> SmartStopKind.FUEL
        "viewpoint" -> SmartStopKind.VIEWPOINT
        else -> SmartStopKind.entries.firstOrNull {
            (it == SmartStopKind.HOTEL || it.tourist.isNotEmpty()) && it.name.equals(category, true)
        } ?: throw IllegalArgumentException("Categoria sosta non supportata dal pianificatore")
    }

    // STT only chooses text. The normal route pipeline must resolve a named
    // centre in Photon before creating the request or showing a preview.
    fun supportedStopSyntax(spec: C7AndroidBridge.StopSpec): Boolean = try {
        if (spec.timing == "location") {
            stopKind(spec.category)
            !spec.location.isNullOrBlank() && spec.value == 0 && spec.explicitBudget.isEmpty()
        } else {
            stop(spec)
            true
        }
    } catch (_: IllegalArgumentException) {
        false
    }

    fun stop(spec: C7AndroidBridge.StopSpec, resolve: (String) -> PlaceSearchResult? = { null }): SmartStopRequest {
        require((spec.location != null) == (spec.timing == "location"))
        val anchor = spec.location?.let { name ->
            val match = requireNotNull(resolve(name)) { "Località della sosta non univoca nell’indice offline" }
            StopAnchor(name, match.latitude, match.longitude)
        }
        val kind = stopKind(spec.category)
        val timing = when (spec.timing) {
            "location" -> SmartStopWhen.LOCATION
            "soon" -> SmartStopWhen.SOON
            "half" -> SmartStopWhen.HALF
            "time" -> SmartStopWhen.TIME
            "distance" -> SmartStopWhen.DISTANCE
            else -> throw IllegalArgumentException("Posizione sosta non supportata")
        }
        return SmartStopRequest(kind,timing,spec.value,
            if ("minutes" in spec.explicitBudget) spec.maxExtraMinutes else 5,
            if ("km" in spec.explicitBudget) spec.maxExtraKm else 2, anchor)
            .also { it.validate() }
    }

    // A standalone "via" between two place names may also introduce a street.
    // The preview must show both names. Never split numbered street addresses.
    // Keep the original API (including trailing-lambda callers).
    fun routeProposal(
        text: String,
        exact: (String) -> PlaceSearchResult?,
        streetConflict: (String,String) -> Boolean
    ): C7AndroidBridge.Proposal = routeProposal(text, exact, streetConflict, null)

    fun routeProposal(
        text: String,
        exact: (String) -> PlaceSearchResult?,
        streetConflict: (String,String) -> Boolean,
        // Exact settlement count: 0 missing, 1 unique, >1 homonyms, <0 unknown.
        // Nullable so purely syntactic replay and shadow remain free of I/O.
        localityCount: ((String) -> Int)?
    ): C7AndroidBridge.Proposal {
        val normalized = normalizedInput(text)
        val primary = C7AndroidBridge.proposal(normalized, false, allowDirectAddress=true)
        val intent = when (primary) {
            is C7AndroidBridge.Proposal.Route -> primary.intent
            is C7AndroidBridge.Proposal.RouteWithStop -> primary.baseIntent
            else -> return primary
        }
        // A mixed route may already have ordinary waypoints before the stop list.
        if (primary is C7AndroidBridge.Proposal.Route && intent.waypoints.isNotEmpty()) {
            stopMarker.find(normalized)?.let { marker ->
                val tail = normalized.substring(marker.range.last + 1)
                val count = 1 + stopJoin.findAll(tail).count()
                if (count > intent.waypoints.size || intent.waypoints.takeLast(count).any { exact(it) == null })
                    return C7AndroidBridge.Proposal.Clarify("stop_locality_ambiguous")
            }
        }
        if (primary is C7AndroidBridge.Proposal.Route && intent.isRoundTrip &&
            intent.poiCategory == null && localityCount != null && intent.waypoints.isNotEmpty()) {
            val expanded = expandLoopWaypoints(intent.waypoints, localityCount)
                ?: return C7AndroidBridge.Proposal.Clarify("loop_waypoints_ambiguous")
            if (expanded != intent.waypoints) {
                if (expanded.size > ValhallaRouteLocations.MAX_STOPS)
                    return C7AndroidBridge.Proposal.Clarify("too_many_loop_waypoints")
                return primary.copy(intent = intent.copy(waypoints = expanded))
            }
        }
        val q = intent.destination ?: return primary
        if (" via " !in q || intent.poiCategory != null || q.any(Char::isDigit) ||
            q.startsWith("via ") || " in via " in q) return primary
        val parts = q.split(" via ")
        if (parts.size != 2 || intent.waypoints.isNotEmpty() || parts[0] == parts[1] ||
            streetConflict(parts[0],parts[1]) || parts.any { exact(it) == null })
            return C7AndroidBridge.Proposal.Clarify("via_ambiguous")
        val split = C7AndroidBridge.proposal(normalized.replaceFirst(q,parts.joinToString(" passando da ")),false)
        return if (split is C7AndroidBridge.Proposal.Route || split is C7AndroidBridge.Proposal.RouteWithStop)
            split else C7AndroidBridge.Proposal.Clarify("via_ambiguous")
    }

    // Resolve only within parser-confirmed waypoint spans of an explicit loop.
    // Prefer a whole exact settlement (including homonyms) over any split.
    // Never use fuzzy ranking or infer a split from an unavailable lookup.
    private val localityWords = Regex("""\p{L}+(?: \p{L}+){1,5}""")
    private val explicitRoad = Regex("""^(?:$street|lungomare|contrada) """)
    private fun expandLoopWaypoints(
        waypoints: List<String>, localityCount: (String) -> Int
    ): List<String>? {
        val memo = mutableMapOf<String,Int>()
        val lookupBudget = 24
        fun count(name: String): Int = memo[name] ?: if (memo.size >= lookupBudget) -1
            else localityCount(name).also { memo[name] = it }
        val result = mutableListOf<String>()
        for (name in waypoints) {
            if (!localityWords.matches(name) || explicitRoad.containsMatchIn(name) || count(name) != 0) {
                result.add(name)
                continue
            }
            val words = name.split(' ')
            val partitions = mutableListOf<Pair<List<String>,Boolean>>()
            var unknown = false
            fun visit(start: Int, parts: List<String>, unique: Boolean) {
                if (partitions.size >= 2 || unknown) return
                if (start == words.size) {
                    if (parts.size >= 2) partitions.add(parts to unique)
                    return
                }
                for (end in start+1..words.size) {
                    if (start==0 && end==words.size) continue
                    val piece = words.subList(start,end).joinToString(" ")
                    if (explicitRoad.containsMatchIn(piece)) continue
                    val matches = count(piece)
                    if (matches < 0) { unknown = true; return }
                    if (matches > 0) visit(end, parts + piece, unique && matches == 1)
                    if (partitions.size >= 2 || unknown) return
                }
            }
            visit(0, emptyList(), true)
            if (unknown || partitions.isEmpty()) result.add(name)
            else if (partitions.size != 1 || !partitions.single().second) return null
            else result.addAll(partitions.single().first)
        }
        return result
    }

    private val stopMarker = Regex(C7Grammar.STOP_MARK)
    private val stopJoin = Regex(C7Grammar.PLAIN_JOIN)
    private const val item = """(?:tappa|sosta|fermata)"""
    private const val ordinal = """(?:prima|seconda|terza|quarta|quinta|sesta|settima|ottava|nona|decima)"""
    private const val direction = """(?:in alto|in basso|(?:pi[uù] )?(?:su|giu|giù))"""
    private val movePattern = Regex("""sposta(?:mi)? (?:($direction) )?(?:la )?(?:($ordinal) $item|$item (?:numero )?([0-9]+))(?: ($direction))?""")
    private val removePattern = Regex("""(?:togli|rimuovi|elimina) (?:la )?(?:($ordinal) $item|$item (?:numero )?([0-9]+)|$item (?:a|ad|in|di) ([\p{L} ]+))""")
    private val nextPattern = Regex("""(?:salta|saltiamo|togli|rimuovi) (?:la )?prossima tappa(?: del percorso)?""")

    // Only the explicit editor can supply these commands. Reuse ContextualNlu's
    // number limits and selection rules after a full match, never a partial edit.
    fun edit(text: String): ContextualRouteCommand {
        val s = normalizedInput(text)
        require(s.length in 1..500)
        if (nextPattern.matches(s)) return ContextualRouteCommand.Remove(ContextualRouteCommand.StopSelector.Next)
        movePattern.matchEntire(s)?.let {
            val (before,ord,num,after) = it.destructured
            require(before.isEmpty() != after.isEmpty()) { "Indica una sola direzione" }
            val movement = before+after
            // A standalone su/giù is supported only with a displayed index.
            require(ord.isEmpty() || movement.contains(' ')) { "Specifica la direzione dello spostamento" }
            val dir = if (movement.endsWith("su") || movement=="in alto") "su" else "giu"
            val cmd = ContextualNlu.parse("sposta tappa $ord$num $dir")
            require(cmd is ContextualRouteCommand.Move)
            return cmd
        }
        removePattern.matchEntire(s)?.let {
            val (ord,num,name) = it.destructured
            val selector = if (name.isEmpty()) ord+num else "a $name"
            val cmd = ContextualNlu.parse("rimuovi tappa $selector")
            require(cmd is ContextualRouteCommand.Remove)
            if (name.isNotEmpty()) {
                require(cmd.selector is ContextualRouteCommand.StopSelector.Name)
                require(!Regex(C7Grammar.CONJ).containsMatchIn(name))
            } else require(cmd.selector is ContextualRouteCommand.StopSelector.Number)
            return cmd
        }
        return contextual(C7AndroidBridge.proposal(s,true))
    }

    fun contextual(proposal: C7AndroidBridge.Proposal): ContextualRouteCommand = when (proposal) {
        is C7AndroidBridge.Proposal.EditStop -> ContextualRouteCommand.FindStop(stop(proposal.request))
        is C7AndroidBridge.Proposal.EditPlace -> ContextualRouteCommand.FindPlace(proposal.query,proposal.replaceDestination)
        else -> throw IllegalArgumentException("Comando C7 non valido per la modifica dell'itinerario")
    }

    fun satisfied(required: SmartStopRequest?, stops: List<PlaceSearchResult>): Boolean =
        required == null || stops.any { it.smartStopRequest == required }
}
