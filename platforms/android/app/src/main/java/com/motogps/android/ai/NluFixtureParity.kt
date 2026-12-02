package com.motogps.android.ai

/** Startup fixture acceptance only. Never edits or repairs live NLU predictions. */
internal enum class NluFixtureMatch { EXACT, REJECTED_BOUNDARY_EXTENSION, DIFFERENT }

internal object NluFixtureParity {
    private const val REJECTED = "REJECTED_LOCATION"
    // A conservative cross-runtime exception: at most one adjacent lexical word
    // appended to ONE existing rejected span, preserving all other spans and tags.
    // No shortened, shifted, newly rejected, or activated location is accepted.
    private val suffix = Regex(" [\\p{L}\\p{N}]+(?:['’\\-][\\p{L}\\p{N}]+)*")
    fun classify(text: String, expectedTags: Set<String>, expected: List<NluSpan>,
                 actual: NluPrediction): NluFixtureMatch {
        if (expectedTags != actual.tags) return NluFixtureMatch.DIFFERENT
        fun valid(spans: List<NluSpan>): Boolean =
            spans.all { it.start >= 0 && it.end > it.start && it.end <= text.length &&
                text.substring(it.start,it.end)==it.text } &&
                spans.zipWithNext().all { (a,b) -> a.end <= b.start }
        if (!valid(expected) || !valid(actual.spans)) return NluFixtureMatch.DIFFERENT
        if (expected == actual.spans) return NluFixtureMatch.EXACT
        if (expected.filter { it.role != REJECTED } != actual.spans.filter { it.role != REJECTED })
            return NluFixtureMatch.DIFFERENT
        val before=expected.filter { it.role==REJECTED }
        val after=actual.spans.filter { it.role==REJECTED }
        if (before.size!=after.size) return NluFixtureMatch.DIFFERENT
        var extensions=0
        for ((a,b) in before.zip(after)) {
            if (a==b) continue
            if (a.start!=b.start || b.end<=a.end || !suffix.matches(text.substring(a.end,b.end)))
                return NluFixtureMatch.DIFFERENT
            if (++extensions>1) return NluFixtureMatch.DIFFERENT
        }
        return if (extensions==1) NluFixtureMatch.REJECTED_BOUNDARY_EXTENSION else NluFixtureMatch.DIFFERENT
    }

    /** At least 95% literal equality and zero other divergences. 32 -> at most one extension. */
    fun accepted(count: Int, exact: Int, extensions: Int, different: Int): Boolean =
        count>0 && exact>=0 && extensions>=0 && different==0 &&
            exact+extensions==count && exact.toLong()*100 >= count.toLong()*95
}
