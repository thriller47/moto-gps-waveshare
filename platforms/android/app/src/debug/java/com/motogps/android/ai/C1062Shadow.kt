package com.motogps.android.ai

import android.content.Context
import android.os.Debug
import com.motogps.android.diagnostics.DiagnosticLog
import com.motogps.android.routing.RoutePreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Debug-only, one in-flight comparison, no output returned to operational C7. */
internal class C1062Shadow(context: Context) {
    private val app = context.applicationContext
    private val mode = runCatching {
        File(app.filesDir, "c1062-shadow.mode").takeIf { it.isFile && it.length() <= 16 }
            ?.readText()?.trim()?.takeIf { it == "crf" || it == "hybrid" }
    }.getOrNull()
    private val worker = mode?.let { Executors.newSingleThreadExecutor { task ->
        Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            task.run()
        }, "C1062-shadow").apply { priority = Thread.MIN_PRIORITY }
    } }
    private val generation = AtomicLong()
    private val busy = AtomicBoolean()
    private val closed = AtomicBoolean()
    @Volatile private var preferences: () -> RoutePreferences = { RoutePreferences() }
    private var engine: MotoNluEngine? = null // worker-owned
    private var attempts = 0L // worker-owned
    private var modelReady = false
    private var hybridDisabled = false

    init { if (mode != null) report("mode=$mode start revision=1.3") }

    fun setPreferencesSource(value: () -> RoutePreferences) { if (mode != null) preferences = value }
    fun invalidate() { if (mode != null) generation.incrementAndGet() }

    fun begin(text: String, edit: Boolean): Request? {
        if (mode == null || closed.get()) return null
        val id = generation.incrementAndGet()
        if (text.length !in 1..500) { report("mode=$mode skipped_length=1"); return null }
        return Request(id, text, edit, preferences())
    }

    inner class Request internal constructor(
        private val id: Long, private val text: String, private val edit: Boolean,
        private val stored: RoutePreferences
    ) {
        private val submitted = AtomicBoolean()
        fun cancel() { generation.compareAndSet(id,id+1) }
        fun unavailable() {
            if (submitted.compareAndSet(false,true) && !closed.get() && generation.get()==id)
                report("sample=$id mode=$mode baseline_unavailable=1")
        }
        fun route(value: C7AndroidBridge.Proposal) = enqueue(value, null, null, null, false)
        fun tourist(value: C7TouristSearch) = enqueue(null, value, null, null, false)
        fun profile(value: C7ProfileChange) = enqueue(null, null, value, null, false)
        fun editor(value: ContextualRouteCommand) = enqueue(null, null, null, value, false)
        fun editorRefusal() = enqueue(null, null, null, null, true)

        private fun enqueue(route: C7AndroidBridge.Proposal?, tourist: C7TouristSearch?,
                            profile: C7ProfileChange?, editor: ContextualRouteCommand?, refusal: Boolean) {
            if (!submitted.compareAndSet(false,true) || closed.get() || generation.get()!=id) return
            if (!busy.compareAndSet(false,true)) { report("mode=$mode dropped_busy=1"); return }
            try {
                worker!!.execute {
                    val started = System.nanoTime()
                    fun log(details: String) = report("sample=$id $details")
                    fun expired() = (System.nanoTime()-started)/1_000_000L > 3000L
                    fun stale() = closed.get() || generation.get()!=id
                    var inHybrid = false
                    var stage = "crf"
                    try {
                        if (stale()) { log("mode=$mode cancelled=1"); return@execute }
                        attempts++
                        val baseline = C1062ShadowComparison.baseline(route,tourist,profile,editor,refusal,stored)
                        var unresolved = false
                        fun parse(query: String): C7AndroidBridge.Proposal {
                            if (query == text && route != null) return route
                            return C7Runtime.routeProposal(query, exact = {
                                unresolved = true; null
                            }, streetConflict = { _, _ ->
                                unresolved = true; true
                            }, localityCount = {
                                unresolved = true; -1
                            })
                        }
                        var conflicts = 0
                        fun evaluate(neural: NluMapped?): Pair<JSONObject,Boolean> {
                            unresolved = false
                            val spans = neural?.raw?.spans?.map { it.role+":"+it.text }.orEmpty()
                            val result = C1062.decide(text,edit,neural?.intent,spans,stored,
                                onGpsConflict = { conflicts++ },parse = ::parse)
                            return C1062ShadowComparison.candidate(result) to unresolved
                        }
                        val crfStart = System.nanoTime()
                        val (crf, crfUnresolved) = evaluate(null)
                        val crfMs = (System.nanoTime()-crfStart)/1_000_000L
                        if (stale()) { log("mode=$mode cancelled=1"); return@execute }
                        if (expired()) { log("mode=$mode timeout=1"); return@execute }
                        log("mode=$mode crf_ms=$crfMs compare="+C1062ShadowComparison.compare(baseline,crf,crfUnresolved)+
                            " gps_conflict=$conflicts clarify="+(if(crf.has("clarify"))1 else 0))
                        if (mode == "hybrid" && !hybridDisabled) {
                            inHybrid = true
                            val cold = !modelReady
                            val pssBefore = Debug.getPss()
                            val bertStart = System.nanoTime()
                            stage = "bert_infer"
                            val neural = try {
                                (engine ?: MotoNluEngine(app).also { engine=it }).infer(text)
                            } catch (_: NluSemanticRejection) {
                                // The model/fixture gate ran successfully; only this
                                // prediction abstained. Do not retry or disable ONNX.
                                modelReady = true
                                val bertMs = (System.nanoTime()-bertStart)/1_000_000L
                                val pssAfter = Debug.getPss()
                                if (stale()) { log("mode=$mode cancelled=1"); return@execute }
                                if (expired()) { log("mode=$mode timeout=1 cold=$cold bert_ms=$bertMs"); return@execute }
                                log("mode=$mode bert_abstains=1 cold=$cold bert_ms=$bertMs pss_before_kb=$pssBefore pss_after_kb=$pssAfter")
                                log("mode=$mode completed=1 attempts=$attempts")
                                return@execute
                            }
                            modelReady = true
                            val bertMs = (System.nanoTime()-bertStart)/1_000_000L
                            val pssAfter = Debug.getPss()
                            if (stale()) { log("mode=$mode cancelled=1 cold=$cold bert_ms=$bertMs"); return@execute }
                            // The first verified load can exceed the warm budget. Never use
                            // its result in this case; keep the loaded model for the next trial.
                            if (expired()) { log("mode=$mode timeout=1 cold=$cold bert_ms=$bertMs pss_before_kb=$pssBefore pss_after_kb=$pssAfter"); return@execute }
                            conflicts = 0
                            stage = "hybrid_policy"
                            val hybridStart = System.nanoTime()
                            val (hybrid, hybridUnresolved) = evaluate(neural)
                            val hybridMs = (System.nanoTime()-hybridStart)/1_000_000L
                            if (stale()) { log("mode=$mode cancelled=1"); return@execute }
                            if (expired()) { log("mode=$mode timeout=1"); return@execute }
                            log("mode=$mode hybrid_ms=$hybridMs bert_ms=$bertMs cold=$cold pss_before_kb=$pssBefore pss_after_kb=$pssAfter")
                            log("mode=$mode compare="+C1062ShadowComparison.compare(baseline,hybrid,hybridUnresolved)+
                                " ablation="+C1062ShadowComparison.compare(crf,hybrid,crfUnresolved||hybridUnresolved)+
                                " gps_conflict=$conflicts clarify="+(if(hybrid.has("clarify"))1 else 0))
                        }
                        if (mode == "hybrid" && hybridDisabled) log("mode=$mode hybrid_disabled=1")
                        log("mode=$mode completed=1 attempts=$attempts")
                    } catch (_: Exception) {
                        if (inHybrid) {
                            hybridDisabled = true
                            runCatching { engine?.close() }
                            engine = null
                        }
                        log("mode=$mode error=1 stage=$stage")
                    } catch (_: Throwable) {
                        // An unrecoverable model/runtime error disables the entire
                        // observer. Native process termination cannot be intercepted.
                        log("mode=$mode fatal_shadow_error=1")
                        close()
                    } finally { busy.set(false) }
                }
            } catch (_: Throwable) {
                busy.set(false)
                report("sample=$id mode=$mode enqueue_error=1")
            }
        }
    }

    fun close() {
        if (!closed.compareAndSet(false,true)) return
        invalidate()
        worker?.let {
            // No interruption of native ONNX execution; close on its owner thread.
            runCatching { it.execute { runCatching { engine?.close() }; engine=null } }
            it.shutdown()
        }
    }

    private fun report(details: String) {
        // Only fixed labels, counters, durations and process PSS. Never log inputs,
        // serialized proposals, paths, coordinates, exception text or stack traces.
        runCatching { DiagnosticLog.event("C1062Shadow",details) }
    }
}

/** In-memory semantic comparison. Unknown geography is not a mismatch. */
internal object C1062ShadowComparison {
    private fun literal(value: String?) = value?.let {
        Normalizer.normalize(it,Normalizer.Form.NFC).lowercase(Locale.ROOT).trim()
            .replace(Regex("""[\s\p{Z}]+""")," ")
    }
    private fun intentFields(i: AiRouteIntent) = fields(i).apply {
        put("dest",literal(i.destination) ?: JSONObject.NULL)
        put("wp",JSONArray(i.waypoints.map(::literal)))
        put("stop",literal(i.poiStopLocation) ?: JSONObject.NULL)
        i.roundTripOrientationDegrees?.let { put("orientation",it) }
    }
    private fun preferenceFields(p: RoutePreferences) = JSONObject()
        .put("style",p.style.name).put("avoidHighways",p.avoidHighways)
        .put("avoidTolls",p.avoidTolls).put("avoidFerries",p.avoidFerries)
        .put("preferHighways",p.preferHighways).put("curveLevel",p.curveLevel)
        .put("excludeUnpaved",p.excludeUnpaved)
    private fun tripFields(i: AiRouteIntent, explicit: Set<String>, stop: C7AndroidBridge.StopSpec?,
                           effective: RoutePreferences) = JSONObject().put("intent",intentFields(i))
        .put("explicit",JSONArray(explicit.sorted())).put("routing",preferenceFields(effective))
        .apply { stop?.let { put("smart",it.toString()) } }
    private fun zone(catalog: String, category: String, town: String?) = JSONObject().apply {
        put("poiSearch",JSONObject().put("catalog",catalog).put("category",category)
            .put("scope",if(town==null)"CURRENT_POSITION" else "NAMED_LOCALITY")
            .put("town",literal(town) ?: JSONObject.NULL))
    }
    fun baseline(route: C7AndroidBridge.Proposal?, tourist: C7TouristSearch?,
                 profile: C7ProfileChange?, editor: ContextualRouteCommand?, refusal: Boolean,
                 stored: RoutePreferences): JSONObject {
        tourist?.let { return zone("TOURIST",it.category,it.town) }
        profile?.let { return JSONObject().put("profile",it.toString()).put("routing",preferenceFields(it.applyTo(stored))) }
        editor?.let { return JSONObject().put("edit",it.toString()) }
        if (refusal) return JSONObject().put("clarify",true)
        fun trip(i: AiRouteIntent, explicit: Set<String>, stop: C7AndroidBridge.StopSpec?): JSONObject {
            if (i.poiCategory != null && !i.isRoundTrip && i.waypoints.isEmpty() && i.touristCategories.isEmpty() &&
                i.poiStopLocation==null && stop==null && explicit.isEmpty() && !i.serviceAlongRoute &&
                !i.noAction && i.maxDurationMin==null && i.targetDistanceKm==null && !i.avoidHighways &&
                !i.avoidBadWeather && !i.preferHairpins && i.curvyLevel==CurvyLevel.LOW)
                return zone("SERVICE",i.poiCategory!!,i.destination)
            return tripFields(i,explicit,stop,C7ProfilePolicy.forRoute(stored,i,explicit))
        }
        return when(route) {
            is C7AndroidBridge.Proposal.Route -> trip(route.intent,route.explicitPreferences,null)
            is C7AndroidBridge.Proposal.RouteWithStop -> trip(route.baseIntent,route.explicitPreferences,route.pendingStop)
            is C7AndroidBridge.Proposal.BareLocality -> JSONObject().put("conditional",literal(route.query))
            else -> JSONObject().put("clarify",true)
        }
    }

    fun candidate(v: Review106): JSONObject {
        if (v is Review106.Zone) return zone(v.search.catalog.name,v.search.category,v.search.town)
        if (v is Review106.Refuse) return JSONObject().put("clarify",true)
        val old = (v as Review106.Other).candidate
        if(old is Review105.Default) return JSONObject().put("profile",old.change.toString())
            .put("routing",preferenceFields(old.effective))
        val trip = when(old) {
            is Review105.Trip -> old.candidate
            is Review105.Other -> old.candidate as? Review104.Trip
            else -> null
        }
        if(trip!=null) {
            val effective=trip.effective ?: return JSONObject().put("clarify",true)
            return tripFields(trip.intent,trip.explicit,trip.stop,effective)
        }
        return C1062.export(v).apply {
            if(has("clarify")) put("clarify",true)
            remove("reason"); remove("warnings")
        }
    }

    private fun equal(a: Any?, b: Any?): Boolean = when {
        a is JSONObject && b is JSONObject -> {
            val keys=a.keys().asSequence().toSet()
            keys==b.keys().asSequence().toSet() && keys.all { equal(a.opt(it),b.opt(it)) }
        }
        a is JSONArray && b is JSONArray -> a.length()==b.length() && (0 until a.length()).all { equal(a.opt(it),b.opt(it)) }
        else -> a==b
    }

    fun compare(a: JSONObject,b: JSONObject,unresolved: Boolean): String = when {
        unresolved -> "unresolved"
        equal(a,b) -> "equal"
        a.has("clarify") && !b.has("clarify") -> "candidate_accepts"
        !a.has("clarify") && b.has("clarify") -> "candidate_refuses"
        a.keys().asSequence().toSet()!=b.keys().asSequence().toSet() -> "type_diff"
        else -> when {
            a.has("poiSearch") -> "poi_fields_diff"
            a.has("edit") -> "edit_fields_diff"
            a.has("profile") -> "profile_fields_diff"
            a.has("intent") -> {
                val parts=listOf("intent","explicit","routing","smart")
                    .filter { !equal(a.opt(it),b.opt(it)) }
                "route_diff_"+parts.joinToString("_")
            }
            else -> "fields_diff"
        }
    }
}
