package com.motogps.android.ai

/** A search around a centre, never a route or an edit. Null town requires a fresh GPS fix. */
internal data class C7TouristSearch(val category: String, val town: String?) {
    companion object {
        private val categories = mapOf(
            "spiagge" to "spiaggia|spiagge",
            "castello" to "castell[oi]",
            "lago" to "lago|laghi",
            "museo" to "muse[oi]",
            "terme" to "terme|stabiliment[oi] termal[ei]",
            "cascata" to "cascat[ae]",
            "vetta" to "vett[ae]|cim[ae]",
            "belvedere" to "belvedere|punt[oi] panoramic[oi]",
            "parco" to "parco|parchi",
            "riserva" to "riserv[ae](?: natural[ei])?",
            "giardino" to "giardin[oi]",
            "archeologia" to "sit[oi] archeologic[oi]",
            "rovine" to "rovine",
            "monumento" to "monument[oi]",
            "attrazione" to "attrazion[ei](?: turistic(?:a|he))?",
            "panorami" to "panoram[ai]",
            "consigliati" to "luoghi consigliati|punti di interesse turistico"
        ).mapValues { Regex(it.value) }
        private val command = Regex("""(?:cerca|trova|cercami|trovami) (?:(?:un|una|uno|il|lo|la|i|gli|le|dei|degli|delle|l) )?([\p{L} ]+?) (in zona|qui vicino|vicino a me|intorno a me|nei dintorni|(?:vicino ad?|nei dintorni di|ad?|in) ([\p{L}]+(?: [\p{L}]+){0,7}))""")
        private val residual = Regex("""\b(?:non|senza|evita|evitando|passando|fermandoci|poi|oppure|anche|e|o|verso|me|qui|zona|per|entro|vicino|dopo|prima)\b""")

        fun parse(text: String): C7TouristSearch? {
            val m = command.matchEntire(C7Runtime.normalizedInput(text)) ?: return null
            val category = categories.entries.firstOrNull { it.value.matches(m.groupValues[1]) } ?: return null
            val town = m.groups[3]?.value
            if (town != null && residual.containsMatchIn(town)) return null
            return C7TouristSearch(category.key, town)
        }
    }
}
