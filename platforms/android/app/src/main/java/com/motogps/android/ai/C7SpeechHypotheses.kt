package com.motogps.android.ai

/** Conservative recovery using only actual recognizer hypotheses.
 * Never rewrite the primary or choose a different place, preference or number.
 */
internal object C7SpeechHypotheses {
    data class Choice(val text: String, val reason: String)
    private fun normalized(s: String) = C7Runtime.normalizedInput(s)
    private fun markerOnlyChange(primary: String, alternative: String): Boolean {
        val a = Regex("\\S+").findAll(normalized(primary)).toList()
        val b = Regex("\\S+").findAll(normalized(alternative)).toList()
        if (a.size != b.size) return false
        val changed = a.indices.filter { a[it].value != b[it].value }
        val index = changed.singleOrNull() ?: return false
        val marker = Regex(C7Grammar.STOP_MARK).find(normalized(alternative)) ?: return false
        val token = b[index]
        return token.range.first >= marker.range.first && token.range.last <= marker.range.last &&
            Regex("""\p{L}{4,}(?:ndoci|ndosi)""").matches(a[index].value) &&
            Regex("""\p{L}{4,}(?:ndoci|ndosi)""").matches(token.value)
    }

    fun select(hypotheses: List<String>, contextual: Boolean = false): Choice {
        val primary = hypotheses.firstOrNull().orEmpty()
        if (contextual) return Choice(primary, "contextual_primary")
        val first = C7Parser.parse(normalized(primary))
        if (first.status in setOf("draft", "conditional") || C7ProfilePolicy.parse(primary) != null)
            return Choice(primary, "primary_valid")
        val valid = hypotheses.drop(1).take(MotoSttSegmentAccumulator.MAX_C7_HYPOTHESES - 1)
            .map { it to C7Parser.parse(normalized(it)) }
        val semantic = valid.filter { it.second.status in setOf("draft", "conditional") }
        if (semantic.map { it.second.status to it.second.draft }.distinct().size > 1 ||
            valid.any { C7ProfilePolicy.parse(it.first) != null })
            return Choice(primary, "ambiguous_alternatives")
        val candidate = semantic.firstOrNull { (text, _) ->
            markerOnlyChange(primary, text) &&
                (C7AndroidBridge.proposal(normalized(text), false) as? C7AndroidBridge.Proposal.RouteWithStop)
                    ?.let { runCatching { C7Runtime.stop(it.pendingStop) }.isSuccess } == true
        }?.first
        return if (candidate == null) Choice(primary, "no_safe_alternative") else Choice(candidate, "alternate_stop")
    }
}
