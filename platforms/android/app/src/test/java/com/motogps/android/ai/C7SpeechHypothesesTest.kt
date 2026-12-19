package com.motogps.android.ai

import org.junit.Test

class C7SpeechHypothesesTest {
    @Test fun safeRecovery() {
        val primary = "andiamo a cuneo formandoci a metà strada per un caffè"
        val valid = "andiamo a cuneo fermandoci a metà strada per un caffè"
        fun choose(vararg texts: String) = C7SpeechHypotheses.select(texts.toList())
        check(choose(primary, valid).text == valid)
        check(choose(primary.replace("formandoci", "affermandoci"), valid).text == valid)
        check(choose(primary).text == primary)
        check(choose(valid, primary).text == valid)
        check(choose(primary, valid.replace("cuneo", "alba")).text == primary)
        check(choose(primary, valid.replace("caffè", "ristorante")).text == primary)
        check(choose(primary, valid, valid.replace("cuneo", "alba")).text == primary)
        check(choose(primary, valid, "imposta profilo touring").text == primary)
        check(choose("portami a cuneo", valid).text == "portami a cuneo")
        check(choose("non $primary", valid).text == "non $primary")
        check(choose(primary, valid.replace("metà strada", "15 minuti")).text == primary)
        check(C7SpeechHypotheses.select(listOf(primary, valid), contextual = true).text == primary)
        check(choose(primary, valid.replace("a metà strada", "a fossano")).text == primary)
    }

    @Test fun segmentAlternatives() {
        fun result(preserve: Boolean): List<String> {
            val a = MotoSttSegmentAccumulator(preserveSegmentAlternatives = preserve)
            a.onSegmentResults(listOf("andiamo a cuneo", "andiamo ad alba", "andiamo a torino", "andiamo a asti", "andiamo a bra"), 100)
            a.onSegmentResults(listOf("formandoci", "fermandoci", "affermandoci", "fermiamoci", "andandoci"), 200)
            return (a.onSegmentResults(listOf("per un caffè", "per un bar", "per un tè", "per mangiare", "per benzina"), 300)
                as SttSegmentDecision.FinalizeHypotheses).hypotheses
        }
        val original = "andiamo a cuneo formandoci per un caffè"
        val x = result(true)
        check(x.size == 13 && x.first() == original)
        check("andiamo a cuneo fermandoci per un caffè" in x)
        check("andiamo ad alba fermandoci per un caffè" !in x)
        check(result(false) == listOf(original))
        val legacy = MotoSttSegmentAccumulator(maxSegments = 1)
        val modern = MotoSttSegmentAccumulator(maxSegments = 1, preserveSegmentAlternatives = true)
        val words = listOf("uno", "due", "tre", "quattro", "cinque")
        check((legacy.onSegmentResults(words, 100) as SttSegmentDecision.FinalizeHypotheses).hypotheses == words.take(3))
        check((modern.onSegmentResults(words, 100) as SttSegmentDecision.FinalizeHypotheses).hypotheses == words)
        modern.reset(0)
        check((modern.onSegmentResults(listOf("nuovo"), 100) as SttSegmentDecision.FinalizeHypotheses).hypotheses == listOf("nuovo"))
    }

    @Test fun namedAnchor() {
        fun proposal(text: String) = C7AndroidBridge.proposal(C7Runtime.normalizedInput(text), false)
        val result = proposal("cerca un ristorante vicino a Piazza Galimberti a Cuneo") as C7AndroidBridge.Proposal.Route
        check(result.intent.nearbyNamedAnchor && result.intent.destination == "piazza galimberti a cuneo" && result.intent.poiCategory == "restaurant")
        val second = proposal("trova un distributore nei pressi di corso nizza a cuneo") as C7AndroidBridge.Proposal.Route
        check(second.intent.nearbyNamedAnchor && second.intent.destination == "corso nizza a cuneo")
        val nearby = proposal("cerca un ristorante vicino a me") as C7AndroidBridge.Proposal.Route
        check(!nearby.intent.nearbyNamedAnchor && nearby.intent.destination == null)
        val ordinary = proposal("cerca un ristorante a cuneo") as C7AndroidBridge.Proposal.Route
        check(!ordinary.intent.nearbyNamedAnchor && ordinary.intent.destination == "cuneo")
        check(proposal("cerca un ristorante vicino a") is C7AndroidBridge.Proposal.Clarify)
        check(proposal("cerca un ristorante vicino a cuneo poi vai ad alba") is C7AndroidBridge.Proposal.Clarify)
    }
}
