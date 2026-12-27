package com.motogps.android.ai

/** Conservative recovery using only actual recognizer hypotheses.
 * Never rewrite the primary or choose a different place, preference or number.
 */
internal object C7SpeechHypotheses {
    data class Choice(val text: String, val reason: String)
    private val whitespaceRegex = Regex("\\S+")
    private val stopMarkRegex = Regex(C7Grammar.STOP_MARK)
    private val reflexiveGerundRegex = Regex("""\p{L}{4,}(?:ndoci|ndosi)""")
    private val validStatuses = setOf("draft", "conditional")
    private fun normalized(s: String) = C7Runtime.normalizedInput(s)
    private fun markerOnlyChange(normPrimary: String, normAlternative: String): Boolean {
        val a = whitespaceRegex.findAll(normPrimary).toList()
        val b = whitespaceRegex.findAll(normAlternative).toList()
        if (a.size != b.size) return false
        val changed = a.indices.filter { a[it].value != b[it].value }
        val index = changed.singleOrNull() ?: return false
        val marker = stopMarkRegex.find(normAlternative) ?: return false
        val token = b[index]
        return token.range.first >= marker.range.first && token.range.last <= marker.range.last &&
            reflexiveGerundRegex.matches(a[index].value) &&
            reflexiveGerundRegex.matches(token.value)
    }

    // Compare the entire utterance after contracting only the preposition
    // at the start of the parsed stop name. Never synthesize a hypothesis.
    private val articles = mapOf("la" to "alla", "il" to "al", "lo" to "allo",
        "i" to "ai", "gli" to "agli", "le" to "alle", "l" to "all")

    private fun sameStopContraction(primary: String, alternative: String, result: C7Parser.Result): Boolean {
        val span = result.querySpans.singleOrNull { it.role == "STOP_LOCATION" } ?: return false
        if (span.start < 3 || !alternative.substring(0,span.start).endsWith(" a ")) return false
        val article = span.text.substringBefore(' ', "")
        val fused = articles[article] ?: return false
        return alternative.replaceRange(span.start-2,span.start+article.length,fused) == primary
    }

    fun select(hypotheses: List<String>, contextual: Boolean = false): Choice {
        val primary = hypotheses.firstOrNull().orEmpty()
        if (contextual) return Choice(primary, "contextual_primary")
        val normPrimary = normalized(primary)
        val first = C7Parser.parse(normPrimary,allowDirectAddress=true)
        if (first.status in validStatuses || C7ProfilePolicy.parse(primary) != null)
            return Choice(primary, "primary_valid")
        val valid = hypotheses.drop(1).take(MotoSttSegmentAccumulator.MAX_C7_HYPOTHESES - 1)
            .map { text ->
                val normText = normalized(text)
                Triple(text, normText, C7Parser.parse(normText,allowDirectAddress=true))
            }
        val semantic = valid.filter { it.third.status in validStatuses }
        if (semantic.map { it.third.status to it.third.draft }.distinct().size > 1 ||
            valid.any { C7ProfilePolicy.parse(it.first) != null })
            return Choice(primary, "ambiguous_alternatives")
        for ((text, normText, parsed) in semantic) {
            val reason = when {
                markerOnlyChange(normPrimary,normText) -> "alternate_stop"
                sameStopContraction(normPrimary,normText,parsed) -> "alternate_stop_article"
                else -> continue
            }
            val route = C7AndroidBridge.proposal(normText,false) as? C7AndroidBridge.Proposal.RouteWithStop
                ?: continue
            // New categories require an explicit primary transcript.
            if (route.pendingStop.category !in setOf("coffee","bar","fuel","food","viewpoint")) continue
            if (C7Runtime.supportedStopSyntax(route.pendingStop)) return Choice(text,reason)
        }
        return Choice(primary, "no_safe_alternative")
    }
}
