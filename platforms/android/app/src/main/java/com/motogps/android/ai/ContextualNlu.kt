package com.motogps.android.ai

import com.motogps.android.viewmodel.PlaceSearchResult
import com.motogps.android.viewmodel.SmartStopKind
import com.motogps.android.viewmodel.SmartStopRequest
import com.motogps.android.viewmodel.SmartStopWhen
import java.text.Normalizer
import java.util.Locale

/** Explicit editor-only commands. V7.2 model labels and decoder are unchanged.
 * SI5 can replace the narrow grammar with a trained decoder of this contract. */
sealed interface ContextualRouteCommand {
    data class FindStop(val request: SmartStopRequest) : ContextualRouteCommand
    data class FindPlace(val query: String, val replaceDestination: Boolean = false) : ContextualRouteCommand
    data class Remove(val selector: StopSelector) : ContextualRouteCommand
    data class Move(val number: Int, val direction: Int) : ContextualRouteCommand

    sealed interface StopSelector {
        data object Next : StopSelector
        data class Number(val number: Int) : StopSelector
        data class Name(val name: String) : StopSelector
    }

    fun summary(): String = when (this) {
        is FindStop -> {
            val whenLabel = when (request.timing) {
                SmartStopWhen.LOCATION -> "entro 5 km dal centro di " + requireNotNull(request.anchor).name
                SmartStopWhen.SOON -> "appena possibile"
                SmartStopWhen.TIME -> "tra " + request.value + " minuti di guida"
                SmartStopWhen.DISTANCE -> "tra " + request.value + " km"
                SmartStopWhen.HALF -> "a metà percorso"
            }
            request.kind.label + " " + whenLabel + " · max +" +
                request.maxExtraMinutes + " min / +" + request.maxExtraKm + " km"
        }
        is FindPlace -> (if (replaceDestination) "Cerca nuova destinazione: " else "Cerca tappa: ") + query
        is Remove -> when (val s = selector) {
            StopSelector.Next -> "Rimuovi la prossima tappa residua"
            is StopSelector.Number -> "Rimuovi tappa " + s.number
            is StopSelector.Name -> "Rimuovi tappa " + s.name
        }
        is Move -> "Sposta tappa " + number + if (direction < 0) " su" else " giù"
    }
}

internal object ContextualNlu {
    private val one = listOf("", "uno", "due", "tre", "quattro", "cinque", "sei", "sette", "otto", "nove")
    private val teens = listOf("dieci", "undici", "dodici", "tredici", "quattordici", "quindici", "sedici",
        "diciassette", "diciotto", "diciannove")
    private val tens = listOf("", "", "venti", "trenta", "quaranta", "cinquanta", "sessanta", "settanta", "ottanta", "novanta")
    private val numbers = buildMap {
        put("un", 1); put("una", 1)
        for (n in 1..999) {
            val rest = n % 100
            val h = n / 100
            val prefix = if (h == 0) "" else (if (h == 1) "" else one[h]) + "cento"
            val suffix = when {
                rest < 10 -> one[rest]
                rest < 20 -> teens[rest - 10]
                else -> (if (rest % 10 == 1 || rest % 10 == 8) tens[rest / 10].dropLast(1)
                    else tens[rest / 10]) + one[rest % 10]
            }
            put((if (h > 0 && rest in 80..89) prefix.dropLast(1) else prefix) + suffix, n)
        }
    }
    private fun folded(s: String) = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
    private fun number(s: String) = s.toIntOrNull() ?: numbers[folded(s)]
    private val ordinals = mapOf("prima" to 1, "seconda" to 2, "terza" to 3, "quarta" to 4, "quinta" to 5,
        "sesta" to 6, "settima" to 7, "ottava" to 8, "nona" to 9, "decima" to 10)
    private fun stopNumber(s: String) = (number(s) ?: ordinals[folded(s)])?.takeIf { it in 1..32 }
    private val distance = Regex("^(\\d+|[\\p{L}]+) (?:km|chilometr[oi]|kilometr[oi])$")
    private fun km(s: String): Int? = distance.matchEntire(s)?.groupValues?.get(1)?.let(::number)
    private fun minutes(s: String): Int? {
        if (s in listOf("mezz ora", "mezza ora")) return 30
        if (s in listOf("un quarto d ora", "un quarto di ora")) return 15
        val m = Regex("^(\\d+|[\\p{L}]+) (minut[oi]|or[ae])(?: e (mezza|\\d+|[\\p{L}]+)(?: minuti?)?)?$").matchEntire(s)
            ?: return null
        val n = number(m.groupValues[1]) ?: return null
        val hours = m.groupValues[2] in listOf("ora", "ore")
        val rest = m.groupValues[3]
        // A composite duration is hours + minutes, not two conflicting
        // minute limits joined by "e".
        if (!hours && rest.isNotEmpty()) return null
        val extra = if (rest.isEmpty()) 0 else if (rest == "mezza") 30 else number(rest) ?: return null
        if (extra !in 0..59) return null
        return (n.toLong() * (if (hours) 60 else 1) + extra).takeIf { it in 1..1440 }?.toInt()
    }
    private val serviceHead = Regex(
        "^(?:(?:aggiungi|inserisci)(?:mi)? (?:una )?(?:sosta|tappa(?: intermedia)?)(?: (?:per|a))?|" +
            "(?:cerca|trova|trovami)(?: (?:una|un))?(?: sosta(?: per)?)?|" +
            "fermiamoci(?: (?:a|per))?(?: prendere| fare| mangiare)?|(?:prima )?facciamo|prendiamo|(?:aggiungi|inserisci)) " +
            "(?:(?:un|una|il|la) )?(caffe|caffetteria|bar|benzina|carburante|distributore|rifornimento|pranzo|ristorante|belvedere)(?= |$)"
    )
    private val budgetPrefix = Regex(
        "(?:^| )(?:senza (?:allungare|aumentare)(?: (?:il )?(?:percorso|viaggio|tragitto))?(?: di)? (?:piu di|oltre)|" +
            "senza (?:deviare|perdere) (?:piu di|oltre)|non (?:deviare|perdere|allungare(?: il percorso)?)(?: di)? (?:piu di|oltre)|" +
            "(?:con )?(?:una )?deviazione massima(?: di)?|(?:con )?massimo) "
    )
    private val compound = Regex("\\b(?:poi|oppure|anzi|anziche|invece|tranne|non|niente|senza|evita|escludi|prima di|dopo aver)\\b")
    private val addPlace = Regex("^(?:(?:aggiungi|inserisci)(?:mi)? (?:una |la )?tappa(?: (?:a|ad|in|per))?|passiamo(?: anche)? da|facciamo tappa a) (.+)$")
    private val replacePlace = Regex("^(?:cambia (?:la )?destinazione (?:a|ad|in|con)|sostituisci (?:la )?destinazione con|come destinazione metti) (.+)$")
    private val removePlace = Regex("^(?:togli|rimuovi|elimina|salta) (?:la )?(?:tappa|sosta)(?: (?:a|ad|in))? (.+)$")
    private val move = Regex("^sposta (?:la )?tappa (\\d+|[\\p{L}]+) (su|giu)$")

    fun parse(original: String): ContextualRouteCommand {
        require(original.length in 1..300 && !Regex("\\d[.,]\\d|[-−]\\d").containsMatchIn(original)) {
            "Indica quantità intere e un solo comando."
        }
        // Fold accents for lexical recognition, but restore geographical
        // text using the original UTF-16 offsets of NluText.
        val normalized = NluText.normalize(original)
        val s = folded(normalized.text)
        require(s.length == normalized.text.length && s.isNotBlank()) { "Comando non riconosciuto." }
        fun originalGroup(m: MatchResult, n: Int): String {
            val r = requireNotNull(m.groups[n]).range
            return original.substring(normalized.starts[r.first], normalized.ends[r.last]).trim()
        }
        fun name(m: MatchResult): String {
            val value = m.groupValues[1]
            require(!compound.containsMatchIn(value) &&
                !Regex("\\b(?:tra|fra) \\d+\\b|\\b(?:aggiungi|rimuovi|togli|sposta|cambia|fermiamoci|facciamo benzina)\\b").containsMatchIn(value)) {
                "Specifica un solo luogo, senza altri comandi."
            }
            return originalGroup(m, 1)
        }

        // A small explicit synonym, preserving the full timing/budget tail.
        // Never infer a service from an unrelated destination name.
        val serviceText = if (s == "pranziamo" || s.startsWith("pranziamo "))
            "facciamo pranzo" + s.removePrefix("pranziamo") else s
        serviceHead.find(serviceText)?.let { head ->
            val kind = when (head.groupValues[1]) {
                "benzina", "carburante", "distributore", "rifornimento" -> SmartStopKind.FUEL
                "pranzo", "ristorante" -> SmartStopKind.FOOD
                "belvedere" -> SmartStopKind.VIEWPOINT
                else -> SmartStopKind.COFFEE
            }
            val tail = serviceText.substring(head.range.last + 1).trim()
            val budget = budgetPrefix.find(tail)
            val timingText = if (budget == null) tail else tail.substring(0, budget.range.first).trim()
            var timing = SmartStopWhen.SOON
            var value = 0
            when {
                timingText in setOf("", "appena possibile", "lungo il percorso", "lungo la strada", "lungo la rotta") -> Unit
                timingText in setOf("a meta strada", "a meta percorso", "a meta del percorso") -> timing = SmartStopWhen.HALF
                timingText.startsWith("tra ") || timingText.startsWith("fra ") -> {
                    val amount = timingText.substring(4)
                    val d = km(amount)
                    if (d != null) { timing = SmartStopWhen.DISTANCE; value = d }
                    else { timing = SmartStopWhen.TIME; value = minutes(amount)
                        ?: throw IllegalArgumentException("Indica quando fermarti in minuti, ore o km.") }
                }
                else -> throw IllegalArgumentException("Posizione della sosta ambigua: usa tra minuti/km, a metà percorso o appena possibile.")
            }
            var maxMin = 10
            var maxKm = 10
            if (budget != null) {
                val quantities = tail.substring(budget.range.last + 1).trim()
                val singleMin = minutes(quantities)
                val singleKm = km(quantities)
                when {
                    singleMin != null -> maxMin = singleMin
                    singleKm != null -> maxKm = singleKm
                    else -> {
                        val parts = quantities.split(" e ")
                        require(parts.size == 2) { "Indica il limite in minuti e/o km." }
                        val aMin = minutes(parts[0]); val bMin = minutes(parts[1])
                        val aKm = km(parts[0]); val bKm = km(parts[1])
                        require((aMin != null && bKm != null) || (aKm != null && bMin != null)) {
                            "Indica un solo limite in minuti e uno in km."
                        }
                        maxMin = aMin ?: requireNotNull(bMin)
                        maxKm = aKm ?: requireNotNull(bKm)
                    }
                }
            }
            return ContextualRouteCommand.FindStop(
                SmartStopRequest(kind, timing, value, maxMin, maxKm).also { it.validate() })
        }
        if (s in setOf("salta la prossima tappa", "salta prossima tappa", "togli la prossima tappa", "rimuovi la prossima tappa"))
            return ContextualRouteCommand.Remove(ContextualRouteCommand.StopSelector.Next)
        move.matchEntire(s)?.let {
            val n = stopNumber(it.groupValues[1]) ?: throw IllegalArgumentException("Numero tappa non valido.")
            return ContextualRouteCommand.Move(n, if (it.groupValues[2] == "su") -1 else 1)
        }
        removePlace.matchEntire(s)?.let {
            val n = stopNumber(it.groupValues[1])
            val selector = if (n != null) ContextualRouteCommand.StopSelector.Number(n)
                else {
                    require(it.groupValues[1].none(Char::isDigit)) { "Numero tappa non valido." }
                    ContextualRouteCommand.StopSelector.Name(name(it))
                }
            return ContextualRouteCommand.Remove(selector)
        }
        replacePlace.matchEntire(s)?.let { return ContextualRouteCommand.FindPlace(name(it), true) }
        addPlace.matchEntire(s)?.let { return ContextualRouteCommand.FindPlace(name(it)) }
        throw IllegalArgumentException("Comando contestuale non riconosciuto. Indica una sosta, una tappa da aggiungere, rimuovere o spostare.")
    }

    /** Numbering is the displayed absolute stop number; completed stops are
     * not editable. Names must match exactly one remaining stop. */
    fun resolve(selector: ContextualRouteCommand.StopSelector, pending: List<PlaceSearchResult>, offset: Int): Int {
        val index = when (selector) {
            ContextualRouteCommand.StopSelector.Next -> 0
            is ContextualRouteCommand.StopSelector.Number -> selector.number - offset - 1
            is ContextualRouteCommand.StopSelector.Name -> {
                val query = folded(NluText.normalize(selector.name).text)
                val matches = pending.indices.filter { folded(NluText.normalize(pending[it].name).text) == query }
                require(matches.size == 1) { "Tappa non identificata in modo univoco. Usa il numero mostrato nell'elenco." }
                matches.single()
            }
        }
        require(index in pending.indices) { "Tappa residua non disponibile." }
        return index
    }
}
