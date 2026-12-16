package com.motogps.android.ai

import java.io.File
import java.util.Base64
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Same V9 (or annotated gold) input projected into the existing V7.2 mapper schema.
 * This deliberately compares policy, NOT the V7.2 model or its confidence gate. */
private fun decode64(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)
private fun csv5(s: String) = if (s.isEmpty()) emptyList() else s.split(',')
private fun projection(text: String, intent: String, tags: String, spans: String): JSONObject {
    val mode = when (intent) {
        "NEW_ROUTE" -> "POINT_TO_POINT"
        "ROUND_TRIP", "NEARBY_SERVICE", "NO_ACTION" -> intent
        else -> return JSONObject().put("disposition", "UNMAPPABLE").put("reason", "intent_not_in_legacy_schema")
    }
    val n = NluText.normalize(text)
    val legacyRoles = setOf("DESTINATION", "WAYPOINT", "STOP_LOCATION", "REJECTED_LOCATION", "DURATION")
    val projected = mutableListOf<NluSpan>()
    if (mode != "NO_ACTION" && spans.isNotEmpty()) for (field in spans.split(';')) {
        val a = field.split(':'); require(a.size == 3)
        val role = a[0]; val start = a[1].toInt(); val end = a[2].toInt()
        require(start >= 0 && end <= text.length && start < end)
        if (role !in legacyRoles) return JSONObject().put("disposition", "UNMAPPABLE").put("reason", "entity_role_not_in_legacy_schema")
        val selected = n.starts.indices.filter { n.starts[it] >= start && n.ends[it] <= end }
        if (selected.isEmpty()) return JSONObject().put("disposition", "UNMAPPABLE").put("reason", "empty_normalized_span")
        val lo = selected.first(); val hi = selected.last() + 1
        val span = NluSpan(role, lo, hi, n.text.substring(lo, hi))
        // Never silently expand/truncate an entity while adapting its offsets.
        val restored = n.restore(text, span)
        if (restored.start != start || restored.end != end) return JSONObject().put("disposition", "UNMAPPABLE").put("reason", "lossy_normalization")
        projected.add(span)
    }
    val mapped = try {
        // No V7.2 confidence is available from V9 emissions. Inject 1.0 for
        // BOTH predicted and gold mappings; don't claim runtime acceptance.
        NluIntentMapper.map(text, NluPrediction(if (mode == "NO_ACTION") setOf(mode) else csv5(tags).toSet() + mode, projected, 1.0), n)
    } catch (e: IllegalArgumentException) {
        return JSONObject().put("disposition", "CLARIFY").put("reason", e.message ?: "mapper_reject")
    }
    val x = mapped.intent
    if (x.noAction) return JSONObject().put("disposition", "NO_ACTION").put("reason", "mapper_no_action")
    if (!x.hasRouteTarget) return JSONObject().put("disposition", "CLARIFY").put("reason", "no_route_target")
    val prefs = mutableSetOf("CURVY_${x.curvyLevel.name}")
    if (x.avoidHighways) prefs.add("AVOID_HIGHWAYS")
    if (x.asphaltOnly) prefs.add("ASPHALT_ONLY")
    if (x.preferHairpins) prefs.add("PREFER_HAIRPINS")
    if (x.avoidBadWeather) prefs.add("AVOID_BAD_WEATHER")
    if (x.serviceAlongRoute) prefs.add("SERVICE_ALONG_ROUTE")
    if (x.poiStopLocation == "MIDPOINT") prefs.add("MIDPOINT")
    if (x.supportsHighwayComparison) prefs.add("HIGHWAY_THRESHOLD")
    x.poiCategory?.let { prefs.add("POI_${it.uppercase(Locale.ROOT)}") }
    x.touristCategories.forEach { prefs.add("TOURIST_${it.uppercase(Locale.ROOT)}") }
    val quantities = JSONObject()
    x.targetDistanceKm?.let { quantities.put("TARGET_DISTANCE_KM", it) }
    x.maxDurationMin?.let { quantities.put(if (x.isRoundTrip) "TARGET_DURATION_MIN" else "HIGHWAY_MAX_DURATION_MIN", it) }
    return JSONObject().put("disposition", "PREVIEW").put("reason", "mapped_not_executed")
        .put("intent", when { x.isRoundTrip -> "ROUND_TRIP"; x.destination != null -> "NEW_ROUTE"; else -> "NEARBY_SERVICE" })
        .put("destination", x.destination ?: JSONObject.NULL).put("waypoints", JSONArray(x.waypoints))
        .put("stop_location", x.poiStopLocation?.takeUnless { it == "MIDPOINT" } ?: JSONObject.NULL)
        .put("preferences", JSONArray(prefs.sorted())).put("quantities", quantities)
        .put("review", JSONArray(mapped.review))
}

fun main(args: Array<String>) {
    require(args.size == 1)
    File(args.single()).forEachLine { line ->
        val f = line.split('\t'); require(f.size == 17 && f[9] != "-")
        val text = decode64(f[1])
        println(JSONObject().put("id", f[0]).put("predicted", projection(text, f[6], f[7], f[8]))
            .put("gold", projection(text, f[13], f[14], f[15])))
    }
}
