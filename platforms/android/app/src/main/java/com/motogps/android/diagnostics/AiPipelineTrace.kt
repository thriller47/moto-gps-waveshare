package com.motogps.android.diagnostics

import com.motogps.android.ai.AiRouteIntent
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asContextElement

/** Observability only: no cached search results, no extra requests, no
 * transcript, place names, coordinates or exception messages in the log.
 * Request-local duplicate keys are bounded and never serialized. */
internal object AiPipelineTrace {
    data class Lookup(val number: Int,val repeatedQuery: Boolean,val repeatedKey: Boolean)
    private data class Key(val query: String,val bias: Pair<Double,Double>?)
    class Request(val id: Long,val source: String) {
        private val queries=HashSet<String>()
        private val keys=HashSet<Key>()
        private var calls=0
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
