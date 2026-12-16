package com.motogps.android.ai

import java.text.Normalizer
import java.util.Locale

/** Experimental preflight only. PREVIEW never authorizes a navigation mutation. */
internal data class V9Slot(val role: String, val start: Int, val end: Int, val text: String)
internal data class V9Input(val text: String, val intent: String, val slots: List<V9Slot>, val preferences: Set<String>)
internal data class V9RouteState(val editable: Boolean, val pending: List<String> = emptyList(), val completed: Int = 0,
                                val destination: String? = null)
internal enum class V9Disposition { NO_ACTION, CLARIFY, PREVIEW }
internal data class V9Decision(val disposition: V9Disposition, val reason: String,
                               val preferences: Set<String> = emptySet(), val pendingIndex: Int? = null,
                               val quantities: Map<String, Int> = emptyMap(),
                               val effectiveSlots: List<V9Slot> = emptyList())

internal object V9Guard {
    private val stops = setOf("STOP_COFFEE", "STOP_FUEL", "STOP_FOOD", "STOP_VIEWPOINT")
    private val edits = setOf("ADD_PLACE", "REPLACE_DESTINATION", "REMOVE_STOP", "REMOVE_NEXT", "MOVE_UP", "MOVE_DOWN")
    private val routes = setOf("NEW_ROUTE", "ROUND_TRIP", "NEARBY_SERVICE")
    private val stopRoles = setOf("STOP_TIME", "STOP_DISTANCE", "STOP_HALF", "STOP_SOON", "MAX_EXTRA_TIME", "MAX_EXTRA_DISTANCE")
    private fun fold(s: String) = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().replace(Regex(" +"), " ")
    private val ones = listOf("", "uno", "due", "tre", "quattro", "cinque", "sei", "sette", "otto", "nove")
    private val teens = listOf("dieci", "undici", "dodici", "tredici", "quattordici", "quindici", "sedici", "diciassette", "diciotto", "diciannove")
    private val tens = listOf("", "", "venti", "trenta", "quaranta", "cinquanta", "sessanta", "settanta", "ottanta", "novanta")
    private val numbers = buildMap {
        put("un", 1); put("una", 1)
        for (n in 1..999) {
            val rest = n % 100; val h = n / 100
            val prefix = if (h == 0) "" else (if (h == 1) "" else ones[h]) + "cento"
            val suffix = when {
                rest < 10 -> ones[rest]
                rest < 20 -> teens[rest - 10]
                else -> (if (rest % 10 in listOf(1, 8)) tens[rest / 10].dropLast(1) else tens[rest / 10]) + ones[rest % 10]
            }
            put((if (h > 0 && rest in 80..89) prefix.dropLast(1) else prefix) + suffix, n)
        }
    }
    private val ordinals = listOf("prima", "seconda", "terza", "quarta", "quinta", "sesta", "settima", "ottava", "nona", "decima")
    private fun number(s: String) = s.toIntOrNull() ?: numbers[s]
    private fun ordinal(s: String): Int? = (number(s) ?: (ordinals.indexOf(s) + 1)).takeIf { it in 1..32 }
    private val distance = Regex("^(?:(\\d+) ?|([\\p{L}]+) )(?:km|chilometr[oi]|kilometr[oi])$")
    private fun km(s: String) = distance.matchEntire(s)?.let { number(it.groupValues[1].ifEmpty { it.groupValues[2] }) }
    private fun minutes(s: String): Int? {
        if (s in setOf("mezz ora", "mezza ora")) return 30
        if (s in setOf("un quarto d ora", "un quarto di ora")) return 15
        val m = Regex("^(\\d+|[\\p{L}]+) (minut[oi]|or[ae])(?: e (mezza|\\d+|[\\p{L}]+)(?: minuti?)?)?$").matchEntire(s) ?: return null
        val n = number(m.groupValues[1]) ?: return null
        val hours = m.groupValues[2] in setOf("ora", "ore")
        val rest = m.groupValues[3]
        if (!hours && rest.isNotEmpty()) return null
        val extra = if (rest.isEmpty()) 0 else if (rest == "mezza") 30 else number(rest) ?: return null
        if (extra !in 0..59) return null
        return (n.toLong() * (if (hours) 60 else 1) + extra).takeIf { it in 1..1440 }?.toInt()
    }
    private fun clarify(reason: String) = V9Decision(V9Disposition.CLARIFY, reason)

    // Keep the original emissions and UTF-16 spans untouched. Rules operate on
    // a separate view of the command, masking names before matching language.
    private fun mask(p: V9Input, keepQuantities: Boolean = false): String {
        val text = StringBuilder(p.text)
        p.slots.asReversed().filter {
            !keepQuantities || it.role !in setOf("DURATION", "MAX_EXTRA_DISTANCE", "STOP_DISTANCE")
        }.forEach { text.replace(it.start, it.end, " ".repeat(it.end - it.start)) }
        return text.toString()
    }

    // Negation of an edit is not consent to execute it. A second edit verb in
    // the same command is ambiguous; don't turn a compound request into a
    // different action. In particular "non so il nome" is NOT a veto.
    private val editVerb = "(?:salt(?:are|arla|arlo|arle|arli|iam[oa]|ate|a)|" +
        "togli(?:ere|erla|erlo|erle|erli|amo)?|rimuov(?:ere|erla|erlo|e|iamo)|" +
        "cancell(?:are|arla|arlo|a|iamo)|elimin(?:are|arla|arlo|a|iamo)|" +
        "spost(?:are|arla|arlo|a|iamo)|anticip(?:are|arla|arlo|a|iamo)|" +
        "posticip(?:are|arla|arlo|a|iamo)|aggiung(?:ere|erla|erlo|i|iamo)|" +
        "inser(?:ire|irla|irlo|isci|iamo)|cambi(?:are|arla|arlo|a|amo)|" +
        "sostitu(?:ire|irla|irlo|isci|iamo))"
    private val negatedEdit = Regex("\\bnon (?:(?:devi|voglio|puoi) )?(?:la |lo |le |li )?$editVerb\\b")
    private val anyEdit = Regex("\\b(?:$editVerb|metti|portami|raggiungi|andiamo)\\b")
    private val conditional = Regex("\\b(?:forse|se|non so|non sono sicuro|anziche|invece|tranne|a meno che)\\b")

    // The existing CircularTourPlanner accepts 30..300 km; keep this
    // standalone JVM preflight independent of Android/Valhalla dependencies.
    // Reconcile against the planner again when wiring to the runtime.
    private val loopKmRange = 30..300
    private val loopAnchor = Regex("\\b(?:giro(?: ad anello)?|anello|circuito|percorso circolare) (?:di|da)$")
    private val quantityMention = Regex("(?<![\\p{L}\\p{N}])(?:\\d+\\s*|[\\p{L}]+\\s+)(?:km|chilometr[oi]|kilometr[oi]|or[ae]|minut[oi])\\b|\\b(?:mezz['’]ora|un quarto d['’]ora)\\b", RegexOption.IGNORE_CASE)
    private val invalidQuantity = Regex("\\d[.,]\\d|[-−+]\\s*\\d")
    private val uncertainQuantity = Regex("\\b(?:non(?: di| da)?|anziche|invece di|meno di|piu di|oltre|almeno)\\s*$")

    // Only explicit loop-target wording can repair a single misplaced
    // distance span; never reinterpret an actual detour allowance.
    private fun loopDistanceRepair(p: V9Input, masked: String): V9Slot? {
        if (p.intent != "ROUND_TRIP") return null
        val slot = p.slots.singleOrNull { it.role in setOf("MAX_EXTRA_DISTANCE", "STOP_DISTANCE") } ?: return null
        if (p.slots.any { it.role in stopRoles + "DURATION" && it !== slot }) return null
        val before = fold(masked.substring(0, slot.start))
        val after = fold(masked.substring(slot.end))
        if (slot.role == "STOP_DISTANCE" &&
            !Regex("""\b(?:torno qui|torniamo qui|ritorno alla partenza|rientro alla partenza)\b""").containsMatchIn("$before $after")) return null
        if (!loopAnchor.containsMatchIn(before) ||
            Regex("\\b(?:non|forse|se|anziche|invece|devia\\w*|extra|massimo)\\b").containsMatchIn("$before $after") ||
            km(fold(slot.text)) == null) return null
        return slot
    }

    // Adapt the stable mapper's explicit highway/surface policy to the
    // experimental guard. No POI or place is inferred by these rules.
    private fun routePreferences(s: String, prefs: MutableSet<String>): String? {
        fun permissionIsClear(pattern: Regex) =
            !conditional.containsMatchIn(s) && !Regex("\\bnon\\b").containsMatchIn(pattern.replace(s, " "))
        val surface = "(?:tratt[oi] sterrat[oi]|sterrato|strade bianche|ghiaia)"
        val surfaceAllow = Regex("\\b(?:accetto(?: anche)?|(?:va bene|vanno bene)(?: anche)?|usa pure|puoi includere|non mi dispiace|non mi da fastidio|non voglio evitare) (?:i |le |lo |la |qualche |dei )?$surface\\b")
        val surfaceDeny = Regex("\\b(?:evita|escludi|niente|non accetto|non voglio|senza|non usare) (?:i |le |lo |la |ogni )?$surface\\b")
        val allowSurface = surfaceAllow.containsMatchIn(s.replace(Regex("\\bnon (?:accetto|va bene|vanno bene|puoi includere|usa pure)\\b"), "veto"))
        val denySurface = surfaceDeny.containsMatchIn(s)
        if (allowSurface && denySurface) return "conflicting_surface"
        // Asphalt is the conservative default, even with noisy logits.
        if (allowSurface && !denySurface && permissionIsClear(surfaceAllow)) prefs.remove("ASPHALT_ONLY")
        else prefs.add("ASPHALT_ONLY")

        val highway = "(?:l |la |le )?autostrad[ae]"
        val hwAllow = Regex("\\b(?:usa pure|prendi pure|non evitare|non escludere) $highway\\b")
        val hwDeny = Regex("\\b(?:non voglio|niente|evita|escludi|senza|non usare|non prendere) $highway\\b")
        val allowHighway = hwAllow.containsMatchIn(s.replace(Regex("\\bnon (?:usa pure|prendi pure)\\b"), "veto"))
        val denyHighway = hwDeny.containsMatchIn(s.replace(Regex("\\bnon (?:evitare|escludere)\\b"), "consenti"))
        if (allowHighway && denyHighway) return "conflicting_highway"
        if ("HIGHWAY_THRESHOLD" !in prefs) {
            if (denyHighway) prefs.add("AVOID_HIGHWAYS")
            if (allowHighway && permissionIsClear(hwAllow)) prefs.remove("AVOID_HIGHWAYS")
        } else if (allowHighway || Regex("\\b(?:risparmi\\w*|guadagn\\w*)\\b").containsMatchIn(s) ||
            !Regex("\\b(?:piu di|oltre|supera|superiamo|massimo|entro|impieg\\w*)\\b").containsMatchIn(s)) {
            return "highway_threshold_ambiguous"
        }

        val highCurves = Regex("\\b(?:pien[oa] di curve|tantissime curve|tante curve|molte curve|molto tortuos[oa])\\b")
        val lowCurves = Regex("\\b(?:poche curve|senza curve|meno curve|evita(?:re)? le curve|non (?:voglio|fare) (?:tante|molte) curve)\\b")
        if (highCurves.containsMatchIn(s)) {
            if (lowCurves.containsMatchIn(s) || conditional.containsMatchIn(s) ||
                Regex("\\bnon (?:\\w+ ){0,3}(?:pien[oa] di curve|tantissime curve|tante curve|molte curve|molto tortuos[oa])\\b").containsMatchIn(s)) {
                return "curviness_ambiguous"
            }
            prefs.removeAll { it.startsWith("CURVY_") }
            prefs.add("CURVY_HIGH")
        }
        return null
    }

    private val keepStop = Regex("""\b(?:(?:prossima |seguente )?(?:tappa|fermata|sosta) (?:rimane|resta|si fa|va mantenuta)|(?:mantieni|conserva|lascia invariata) (?:la )?(?:prossima )?(?:tappa|fermata|sosta)|non (?:voglio|vorrei) che (?:tu )?(?:salti|tolga|cancelli|elimini|rimuova))\b""")
    private val compound = Regex("""\b(?:e poi|poi|e dopo|e intanto) (?:cerca\w*|trova\w*|aggiungi|togli|salta|portami|fammi|cambia|sposta)\b""")
    private val uncertainGoal = Regex("""\b(?:non so (?:ancora )?dove|devo (?:ancora )?decidere dove|destinazione da decidere)\b""")
    private val directFood = Regex("""^(?:cerca|cercami|trova|trovami) (?:una trattoria|un ristorante) (?:a|ad|in)$""")
    private val soon = Regex("""(?iu)\b(?:al pi[uù] presto|(?:il )?prima possibile|appena possibile)\b""")

    // Restrict repairs to explicit wording and compatible labels. Preserve
    // raw emissions for the independent strict score and the legacy mapper.
    private fun resolve(p: V9Input, quantityText: String): List<V9Slot> {
        val loop = loopDistanceRepair(p, quantityText)
        if (loop != null) return p.slots.map { if (it === loop) it.copy(role = "DURATION") else it }
        val single = p.slots.singleOrNull()
        if (p.intent == "NEW_ROUTE") {
            if (single?.role == "STOP_LOCATION" && "POI_RESTAURANT" in p.preferences &&
                "SERVICE_ALONG_ROUTE" !in p.preferences && "MIDPOINT" !in p.preferences &&
                directFood.matches(fold(p.text.substring(0, single.start))) &&
                fold(p.text.substring(single.end)).isEmpty() &&
                !Regex("""\b(?:non|poi|oppure|invece|senza|ma|passando|lungo)\b""").containsMatchIn(fold(single.text)))
                return listOf(single.copy(role = "DESTINATION"))
            if (p.slots.count { it.role == "STOP_HALF" } == 1 &&
                p.preferences.containsAll(setOf("MIDPOINT", "SERVICE_ALONG_ROUTE")) &&
                p.preferences.count { it.startsWith("POI_") } == 1)
                return p.slots.filterNot { it.role == "STOP_HALF" && fold(it.text) in setOf("a meta strada", "a meta percorso", "a meta del percorso") }
        }
        if (p.intent !in stops) return p.slots
        val time = p.slots.singleOrNull { it.role == "DURATION" }
        if (time != null && Regex("""\b(?:dopo|tra|fra)$""").containsMatchIn(fold(p.text.substring(0, time.start)))) {
            val raw = time.text.replace(Regex("""(?iu)\s+di (?:viaggio|guida)$"""), "")
            if (minutes(fold(raw)) != null)
                return p.slots.map { if (it === time) it.copy(role = "STOP_TIME", end = it.start + raw.length, text = raw) else it }
        }
        if (p.slots.none { it.role.startsWith("STOP_") }) {
            val m = soon.findAll(p.text).singleOrNull()
            if (m != null && p.slots.none { it.start <= m.range.last && it.end > m.range.first })
                return (p.slots + V9Slot("STOP_SOON", m.range.first, m.range.last + 1, m.value)).sortedBy { it.start }
        }
        return p.slots
    }

    // Opt-in V9f.1 preflight. Keep check() as the frozen V9e.6 comparator.
    // Never re-label a new trip as an edit or manufacture a missing operand.
    private val compass = Regex("""\b(?:verso|in direzione|puntando a|direzione) (?:il |a )?(?:nord|sud|est|ovest|nordest|nordovest|sudest|sudovest)\b""")
    private val preferMotorway = Regex("""\b(?:(?:tutt[oa]|soltanto|solo|sempre|preferibilmente|preferisco|privilegia|preferisci|prendi|usa) (?:in |l |la |le )*autostrad[ae]|autostrada (?:obbligatoria|preferita))\b""")
    private val replaceCue = Regex("""\b(?:invece (?:di|che)|anziche|al posto di|sostituisci|cambia (?:la )?(?:meta|destinazione))\b""")
    private val removeCue = Regex("""\b(?:non (?:passiamo|passare|passo) piu|salta|saltiamo|rimuovi|togli|elimina|cancella)\b""")
    private val placeQualifier = Regex("""\b(?:spiaggia|castello|museo|parco|lago|stazione|ospedale|porto|aeroporto) (?:di|del|della|dei|degli|delle)$""")

    fun checkF1(p: V9Input, state: V9RouteState): V9Decision {
        val base = check(p, state)
        if (base.disposition != V9Disposition.PREVIEW) return base
        val language = fold(mask(p))
        if (compass.containsMatchIn(language)) return clarify("unsupported_direction")
        val positive = language.replace(Regex("""\b(?:non|senza) (?:usa|prendi|usare|prendere)\b"""), "veto")
        if (preferMotorway.containsMatchIn(positive)) return clarify("unsupported_highway_preference")
        if (p.intent == "REPLACE_DESTINATION") {
            val current = state.destination?.let(::fold)
            if (current.isNullOrBlank()) return clarify("missing_current_destination")
            if (p.slots.any { it.role == "PREVIOUS_PLACE" } && state.pending.any { fold(it) == current })
                return clarify("ambiguous_previous_place")
            if (p.slots.any { it.role == "DESTINATION" && fold(it.text) == current })
                return clarify("unchanged_destination")
        }
        if (p.intent !in routes) return base
        if (state.editable && (replaceCue.containsMatchIn(language) || removeCue.containsMatchIn(language) ||
                p.slots.any { it.role == "REJECTED_LOCATION" && fold(it.text) == state.destination?.let(::fold) }))
            return clarify("new_route_or_edit")
        if (p.intent == "NEW_ROUTE") {
            val dest = base.effectiveSlots.single { it.role == "DESTINATION" }
            val prefix = fold(p.text.substring(0, dest.start))
            if (placeQualifier.containsMatchIn(prefix)) return clarify("incomplete_destination")
            if ("SERVICE_ALONG_ROUTE" in base.preferences && "MIDPOINT" !in base.preferences &&
                base.effectiveSlots.none { it.role == "STOP_LOCATION" } &&
                Regex("""\b(?:vicino a|nei pressi di|intorno a)$""").containsMatchIn(prefix))
                return clarify("service_scope_unclear")
        }
        return base
    }

    /** UTF-16 offsets from Kotlin tokenizer; external code-point offsets must be converted first. */
    fun check(p: V9Input, state: V9RouteState): V9Decision {
        if (p.intent == "NO_ACTION") {
            val words = fold(p.text)
            if (negatedEdit.containsMatchIn(words) && anyEdit.containsMatchIn(negatedEdit.replace(words, " ")))
                return clarify("negated_compound_edit")
            return V9Decision(V9Disposition.NO_ACTION, "no_action")
        }
        if (p.intent == "REJECT") return clarify("model_reject")
        if (p.intent !in routes + stops + edits || p.text.isBlank()) return clarify("unknown_command")
        var end = 0
        for (s in p.slots) {
            if (s.start < end || s.end <= s.start || s.end > p.text.length ||
                p.text.substring(s.start, s.end) != s.text || s.text.isBlank()) return clarify("invalid_offsets")
            end = s.end
        }
        val language = fold(mask(p))
        if (compound.containsMatchIn(language)) return clarify("multiple_requests")
        if (p.intent in routes && uncertainGoal.containsMatchIn(fold(p.text))) return clarify("uncertain_destination")
        if (p.intent in setOf("REMOVE_NEXT", "REMOVE_STOP") && keepStop.containsMatchIn(language)) {
            if (anyEdit.containsMatchIn(keepStop.replace(language, " ")) || conditional.containsMatchIn(language))
                return clarify("conflicting_edit")
            return V9Decision(V9Disposition.NO_ACTION, "preserve_stop")
        }
        if (p.intent in edits && negatedEdit.containsMatchIn(language)) {
            if (anyEdit.containsMatchIn(negatedEdit.replace(language, " ")) || conditional.containsMatchIn(language)) {
                return clarify("negated_compound_edit")
            }
            return V9Decision(V9Disposition.NO_ACTION, "explicit_edit_veto")
        }
        val quantityText = mask(p, keepQuantities = true)
        if (p.intent in setOf("REMOVE_NEXT", "REMOVE_STOP") &&
            Regex("""\b(?:non (?:penso|credo|intendo|desidero|devi|voglio|vorrei|si deve)|mai|forse|se)\b""").containsMatchIn(language))
            return clarify("uncertain_removal")
        if (p.intent == "REMOVE_NEXT" && !Regex("""\b(?:salta|saltando|saltiamo|rimuovi|elimina|togli|cancella)\b""").containsMatchIn(language))
            return clarify("missing_removal_request")
        if (p.intent == "NEW_ROUTE" && state.editable && p.slots.any { it.role == "WAYPOINT" } &&
            Regex("""\b(?:facciamo|fai|aggiungi|inserisci) (?:anche )?(?:una )?tappa\b""").containsMatchIn(language))
            return clarify("new_route_or_edit")
        if (p.intent in routes && Regex("""\bevitando (?!l autostrada\b|(?:la |le )?autostrad[ae]\b|(?:lo )?sterrato\b|(?:le )?strade bianche\b|(?:le )?curve\b)\p{L}+""").containsMatchIn(language)
            && p.slots.none { it.role == "REJECTED_LOCATION" }) return clarify("unresolved_exclusion")
        if (p.intent in stops && soon.containsMatchIn(p.text) &&
            p.slots.any { it.role in setOf("STOP_TIME", "STOP_DISTANCE", "STOP_HALF", "DURATION") })
            return clarify("conflicting_timing")
        if (p.intent in stops && Regex("""\bnon (?:al piu presto|(?:il )?prima possibile|appena possibile)\b""").containsMatchIn(fold(p.text)))
            return clarify("negated_timing")
        val effectiveSlots = resolve(p, quantityText)
        val by = effectiveSlots.groupBy { it.role }
        fun n(role: String) = by[role]?.size ?: 0
        fun value(role: String) = by[role]?.singleOrNull()?.text
        fun only(vararg roles: String) = by.keys.all { it in roles }
        val context = p.intent in stops + edits
        if (context && !state.editable) return clarify("no_editable_route")
        if (context && state.completed !in 0..32) return clarify("invalid_route_state")
        val quantities = mutableMapOf<String, Int>()
        var index: Int? = null
        val prefs = if (context) mutableSetOf() else p.preferences.toMutableSet()
        if (context && invalidQuantity.containsMatchIn(p.text)) return clarify("unsupported_quantity")
        when (p.intent) {
            "ADD_PLACE" -> if (!only("WAYPOINT") || n("WAYPOINT") != 1) return clarify("waypoint_required")
            "REPLACE_DESTINATION" -> {
                if (!only("DESTINATION", "PREVIOUS_PLACE") || n("DESTINATION") != 1 || n("PREVIOUS_PLACE") > 1) return clarify("destination_required")
                value("PREVIOUS_PLACE")?.let { if (state.destination == null || fold(it) != fold(state.destination)) return clarify("previous_destination_mismatch") }
            }
            "REMOVE_NEXT" -> {
                if (by.isNotEmpty() || state.pending.isEmpty()) return clarify("next_stop_unavailable")
                index = 0
            }
            "REMOVE_STOP", "MOVE_UP", "MOVE_DOWN" -> {
                if (p.slots.size != 1 || !only("STOP_NUMBER", "STOP_NAME") || (p.intent != "REMOVE_STOP" && n("STOP_NUMBER") != 1)) return clarify("stop_selector_required")
                index = if (n("STOP_NUMBER") == 1) {
                    val number = ordinal(fold(value("STOP_NUMBER")!!)) ?: return clarify("invalid_stop_number")
                    number - state.completed - 1
                } else {
                    val name = fold(value("STOP_NAME")!!)
                    state.pending.indices.filter { fold(state.pending[it]) == name }.singleOrNull() ?: return clarify("stop_name_not_unique")
                }
                if (index !in state.pending.indices) return clarify("stop_unavailable")
                if ((p.intent == "MOVE_UP" && index == 0) || (p.intent == "MOVE_DOWN" && index == state.pending.lastIndex)) return clarify("move_out_of_bounds")
            }
            in stops -> {
                if (!by.keys.all { it in stopRoles } || by.values.any { it.size != 1 } || by.keys.count { it.startsWith("STOP_") } > 1) return clarify("incompatible_stop_slots")
                for ((role, limit) in mapOf("STOP_TIME" to 600, "STOP_DISTANCE" to 500, "MAX_EXTRA_TIME" to 60, "MAX_EXTRA_DISTANCE" to 50)) {
                    val raw = value(role) ?: continue
                    val amount = (if (role.endsWith("TIME")) minutes(fold(raw)) else km(fold(raw))) ?: return clarify("invalid_quantity")
                    if (amount !in 1..limit) return clarify("quantity_out_of_range")
                    quantities[role] = amount
                }
                // No quantity inferred from omitted/malformed spans. The planner still validates budgets and actual route.
            }
            in routes -> {
                if (p.intent == "NEARBY_SERVICE") {
                    if (by.isNotEmpty() || prefs.count { it.startsWith("POI_") } != 1 || "SERVICE_ALONG_ROUTE" in prefs) return clarify("nearby_service_incompatible")
                } else {
                    if (!only("DESTINATION", "WAYPOINT", "STOP_LOCATION", "DURATION", "REJECTED_LOCATION") ||
                        n("DESTINATION") != (if (p.intent == "NEW_ROUTE") 1 else 0) || n("WAYPOINT") > 8 || n("STOP_LOCATION") > 1 || n("DURATION") > 1) return clarify("route_slots_incompatible")
                    val rejected = by["REJECTED_LOCATION"].orEmpty().map { fold(it.text) }.toSet()
                    if (effectiveSlots.any { it.role in setOf("DESTINATION", "WAYPOINT", "STOP_LOCATION") && fold(it.text) in rejected }) return clarify("conflicting_places")
                    if (invalidQuantity.containsMatchIn(quantityText)) return clarify("unsupported_quantity")
                    val target = by["DURATION"]?.singleOrNull()
                    // Reject explicit quantities omitted by the neural head,
                    // or additional quantities not covered by the one target.
                    if (quantityMention.containsMatchIn(mask(p))) return clarify("unmapped_route_quantity")
                    if (target != null) {
                        val before = fold(quantityText.substring(0, target.start))
                        val after = fold(quantityText.substring(target.end))
                        if (p.intent == "ROUND_TRIP" && uncertainQuantity.containsMatchIn(before)) return clarify("ambiguous_loop_quantity")
                        val distance = km(fold(target.text))
                        val duration = minutes(fold(target.text))
                        when {
                            p.intent == "ROUND_TRIP" && distance != null -> {
                                if (Regex("^(?:extra|in piu|di deviazione)\\b").containsMatchIn(after) ||
                                    Regex("\\b(?:massimo|al massimo)\\s*$").containsMatchIn(before))
                                    return clarify("ambiguous_loop_quantity")
                                if (distance !in loopKmRange) return clarify("loop_distance_out_of_range")
                                quantities["TARGET_DISTANCE_KM"] = distance
                            }
                            p.intent == "ROUND_TRIP" && duration != null -> quantities["TARGET_DURATION_MIN"] = duration
                            p.intent == "NEW_ROUTE" && "HIGHWAY_THRESHOLD" in prefs && duration != null ->
                                quantities["HIGHWAY_MAX_DURATION_MIN"] = duration
                            else -> return clarify("invalid_route_quantity")
                        }
                    }
                }
                if (p.intent != "NEARBY_SERVICE") routePreferences(language, prefs)?.let { return clarify(it) }
                if (prefs.count { it.startsWith("CURVY_") } > 1 || prefs.count { it.startsWith("POI_") } > 1) return clarify("conflicting_preferences")
                if (n("STOP_LOCATION") == 1 && (prefs.none { it.startsWith("POI_") } || "SERVICE_ALONG_ROUTE" !in prefs || "MIDPOINT" in prefs))
                    return clarify("stop_location_incompatible")
                if ("MIDPOINT" in prefs && "SERVICE_ALONG_ROUTE" !in prefs || "SERVICE_ALONG_ROUTE" in prefs && prefs.none { it.startsWith("POI_") }) return clarify("service_preferences_incompatible")
                if ("HIGHWAY_THRESHOLD" in prefs && (p.intent != "NEW_ROUTE" || "AVOID_HIGHWAYS" !in prefs || n("DURATION") != 1)) return clarify("highway_threshold_incompatible")
            }
        }
        // Preview is intentionally not an execution token: show proposed action and revalidate live state at confirmation.
        return V9Decision(V9Disposition.PREVIEW, if (p.intent in edits || p.intent in stops || state.editable && p.intent != "NEARBY_SERVICE") "confirm_route_change" else "preview_only", prefs, index, quantities, effectiveSlots)
    }
}
