package com.motogps.android.ai

import com.motogps.android.routing.*
import org.json.JSONObject
import org.junit.Test

class C92IntegrityTest {
    @Test fun explicitSurfaceOnly() {
        fun parse(text: String) = C7Runtime.routeProposal(text, { null }) { _, _ -> false }
        check(parse("portami a biella evitando") is C7AndroidBridge.Proposal.Clarify)
        val stop = parse("andiamo a torino passando da alba e asti fermandoci a metà strada per un caffè")
            as C7AndroidBridge.Proposal.RouteWithStop
        check(stop.baseIntent.waypoints == listOf("alba", "asti"))
        check(stop.pendingStop.timing == "half")
        for (style in RouteStyle.values()) for (suffix in listOf("", " solo asfalto", " evitando sterrato")) {
            val p = parse("andiamo a biella" + suffix) as C7AndroidBridge.Proposal.Route
            val base = RoutePreferences(style = style)
            val trip = C7ProfilePolicy.forRoute(base, p.intent, p.explicitPreferences)
            check(trip.style == style && !base.excludeUnpaved)
            val json = trip.applyTo(JSONObject())
            val opts = json.optJSONObject("costing_options")?.optJSONObject(json.getString("costing"))
            check((opts?.optBoolean("exclude_unpaved") == true) == (base.motorcycle || suffix.isNotEmpty()))
        }
    }

    @Test fun explicitWeatherOnly() {
        fun parse(text: String) = C7Runtime.routeProposal(text, { null }) { _, _ -> false }
        val p = parse("portami a biella evitando maltempo") as C7AndroidBridge.Proposal.Route
        check(p.intent.destination == "biella" && p.intent.avoidBadWeather)
        check(p.explicitPreferences == setOf("avoid_bad_weather"))
        val base = RoutePreferences(style = RouteStyle.FASTEST)
        check(C7ProfilePolicy.forRoute(base, p.intent, p.explicitPreferences) == base)
        val ordinary = parse("portami a biella") as C7AndroidBridge.Proposal.Route
        check(!ordinary.intent.avoidBadWeather && "avoid_bad_weather" !in ordinary.explicitPreferences)
        check(parse("portami evitando maltempo") is C7AndroidBridge.Proposal.Clarify)
    }

    @Test fun interruptedSpeech() {
        fun session() = MotoSttSegmentAccumulator().apply {
            onSegmentResults(listOf("portami a biella"), 100)
        }
        fun interrupted(d: SttSegmentDecision?) =
            (d as SttSegmentDecision.FinalizeHypotheses).interrupted
        check(interrupted(session().onError(2, false)))
        check(interrupted(session().apply { onPartialResult("passando da") }.onSessionDeadlineExpired()))
        check(!interrupted(session().onGraceTimeoutExpired()))
        check(!interrupted(session().onManualStop()))
    }
}
