package com.motogps.android.diagnostics

import com.motogps.android.ai.AiRouteIntent
import com.motogps.android.viewmodel.PlaceSearchResult
import kotlin.math.*
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asContextElement

/** Request-scoped diagnostics and validated-place memoization; no extra requests, no
 * transcript, place names, coordinates or exception messages in the log.
 * Request-local duplicate keys are bounded and never serialized. */
internal object AiPipelineTrace {
    data class Lookup(val number: Int,val repeatedQuery: Boolean,val repeatedKey: Boolean)
    private data class Key(val query: String,val bias: Pair<Double,Double>?)
    class Request(val id: Long,val source: String) {
        private val queries=HashSet<String>()
        private val keys=HashSet<Key>()
        private var calls=0
        private val started=System.nanoTime()
        private val resolved=LinkedHashMap<Key,List<PlaceSearchResult>>()
        private var anchor: Pair<Double,Double>?=null
        private fun fresh()=System.nanoTime()-started in 0L..300_000_000_000L
        @Synchronized fun setAnchor(bias: Pair<Double,Double>?) { anchor=bias }
        // Preserve the geographic ranking the user just reviewed, unless
        // their position changed materially during the confirmation.
        @Synchronized fun confirmationBias(bias: Pair<Double,Double>?): Pair<Double,Double>? {
            val a=anchor ?: return bias
            if(!fresh() || bias==null) return bias
            val distance=hypot((a.first-bias.first)*111195.0,
                (a.second-bias.second)*111195.0*cos(Math.toRadians(a.first)))
            return if(distance<=50.0) a else bias
        }
        @Synchronized fun cached(query: String,bias: Pair<Double,Double>?): List<PlaceSearchResult>? =
            if(fresh()) resolved[Key(query.trim(),bias)] else null
        @Synchronized fun remember(query: String,bias: Pair<Double,Double>?,places: List<PlaceSearchResult>) {
            if(fresh() && places.isNotEmpty() && (resolved.size<128 || Key(query.trim(),bias) in resolved))
                resolved[Key(query.trim(),bias)]=places.toList()
        }
        @Synchronized fun lookup(query: String,bias: Pair<Double,Double>?): Lookup {
            val q=query.trim()
            val key=Key(q,bias)
            val repeatQuery=q in queries
            val repeatKey=key in keys
            if(queries.size<128) queries.add(q)
            if(keys.size<128) keys.add(key)
            return Lookup(++calls,repeatQuery,repeatKey)
        }
    }
    data class Scope(val request: Request,val phase: String)
    private val serial=AtomicLong()
    private val intents=WeakHashMap<AiRouteIntent,Request>()
    private val current=ThreadLocal<Scope?>()
    fun newRequest(source: String)=Request(serial.incrementAndGet(),source)
    @Synchronized fun attach(intent: AiRouteIntent,request: Request) {
        intents[intent]=request
    }
    @Synchronized fun forIntent(intent: AiRouteIntent): Request?=intents[intent]
    fun context(request: Request,phase: String): CoroutineContext =
        current.asContextElement(Scope(request,phase))
    fun inherited(phase: String?=null): CoroutineContext {
        val scope=current.get() ?: return EmptyCoroutineContext
        return current.asContextElement(if(phase==null) scope else scope.copy(phase=phase))
    }
    fun scope()=current.get()
    fun confirmationBias(bias: Pair<Double,Double>?): Pair<Double,Double>? =
        current.get()?.request?.confirmationBias(bias) ?: bias
    inline fun <T> scoped(request: Request,phase: String,block: ()->T): T {
        val previous=current.get()
        current.set(Scope(request,phase))
        try { return block() } finally { current.set(previous) }
    }
    fun event(type: String,details: String="") {
        val s=current.get() ?: return
        DiagnosticLog.event(type,"req=${s.request.id} source=${s.request.source} phase=${s.phase} $details")
    }
    fun lookup(query: String,bias: Pair<Double,Double>?) {
        val s=current.get() ?: return
        val l=s.request.lookup(query,bias)
        event("AI_CACHE","lookup=${l.number} repeat_query=${l.repeatedQuery} repeat_key=${l.repeatedKey} reused=false")
    }
    inline fun <T> measure(type: String,details: String="",block: ()->T): T {
        if(scope()==null) return block()
        val start=System.nanoTime()
        var outcome="ok"
        try { return block() }
        catch(e: CancellationException) { outcome="cancelled";throw e }
        catch(e: Throwable) { outcome="error_${e.javaClass.simpleName}";throw e }
        finally { event(type,"duration_ms=${(System.nanoTime()-start)/1_000_000L} outcome=$outcome $details") }
    }
}
