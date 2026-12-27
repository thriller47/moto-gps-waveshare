package com.motogps.android.map.next

import android.content.Context
import com.motogps.android.diagnostics.DiagnosticLog
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.Process
import android.util.Log
import com.motogps.android.BuildConfig
import com.motogps.android.map.MapRoadSegment
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal data class Mn08Legacy(val keys: Set<MnSegmentKey>, val unidentified: Int, val invalid: Int)
internal fun mn08Legacy(roads: List<MapRoadSegment>, box: MnBox): Mn08Legacy {
    val keys=HashSet<MnSegmentKey>()
    var unidentified=0; var invalid=0; var vertices=0L
    for(r in roads) {
        val way=r.osmWayId; val layer=r.layer
        if(way==null || layer==null) { unidentified++; continue }
        if(way<=0 || r.points.size<2 || r.points.size!=r.nodeIds.size ||
            r.roadClass !in 0..3 || r.maxSpeedKph !in 5..140 ||
            layer !in -9..9 || r.junctionKind !in 0..2 ||
            r.nodeIds.any { it <= 0L } ||
            r.points.any { it.latitudeE6 !in -90000000..90000000 || it.longitudeE6 !in -180000000..180000000 }) {
            invalid++; continue
        }
        if(vertices+r.points.size>300000) {
            invalid++; continue
        }
        vertices+=r.points.size
        val attrs=MnAttrs(r.roadClass,r.maxSpeedKph,false,layer,r.junctionKind,false)
        val pts=r.points.mapIndexed { i,p -> MnPoint(p.longitudeE6,p.latitudeE6,r.nodeIds[i]) }
        addStructuredSegments(keys,way,pts,attrs,box)
    }
    return Mn08Legacy(keys,unidentified,invalid)
}

/** Atomic single slot, no queue. Throttle is per source (one job/s/source). */
internal class Mn08Slot {
    private val busy=AtomicBoolean(false)
    private val last=LongArray(2){Long.MIN_VALUE}
    val droppedBusy=AtomicLong()
    val droppedThrottle=AtomicLong()
    fun acquire(source: Int, now: Long): Boolean {
        if(!busy.compareAndSet(false,true)) { droppedBusy.incrementAndGet(); return false }
        if(last[source]!=Long.MIN_VALUE && now-last[source]<1_000_000_000L) {
            droppedThrottle.incrementAndGet(); busy.set(false); return false
        }
        last[source]=now
        return true
    }
    fun release(){busy.set(false)}
}

/** MN13 debug. Existing entry point retained for application startup. */
internal object Mn08Shadow {
    private const val SHA="5deea9567028added7884db3574689c2017f9823a5ac57312a49736fc8f141f3"
    private const val MAX=1800
    private val gate=Mn10Gate()
    val contextInvalidated: Boolean get() = autonomous && gate.blocked
    private val slot=Mn12Slot<JSONObject>()
    private val lastGood=List(2){Mn12LastGood<List<MapRoadSegment>>()}
    private val requests=AtomicLong()
    private var lateRows=0
    private lateinit var forceV4: File
    // Latched for the process. A marker change requires a cold restart.
    @Volatile var autonomous = BuildConfig.MN06_ENABLED && Build.SUPPORTED_ABIS.orEmpty().firstOrNull()=="arm64-v8a"
        private set
    private val started=AtomicBoolean()
    @Volatile var ready=false
        private set
    private val worker=Executors.newSingleThreadExecutor()
    private var provider: Mn06Provider?=null
    private var caches: List<MnMotionCache> = emptyList()
    private var report: File?=null
    private lateinit var disabledMarker: File
    private lateinit var tar: File
    private lateinit var delta: File
    private var stamps=emptyList<Pair<Long,Long>>()
    private var samples=0

    fun init(context: Context) {
        // 1. Verify Next reader is enabled for this build/ABI and not opted out.
        if(!autonomous ||
            !started.compareAndSet(false,true)) return
        try {
            val ext=checkNotNull(context.getExternalFilesDir(null))
            val root=File(ext,"motomap-next")
            val archiveDir=File(context.filesDir,"maps/.osm_packages")
            val heldDir=File(context.filesDir,".mn11-packages")
            disabledMarker=File(root,"mn08-shadow.disabled")
            forceV4=File(root,"mn09-v4")
            if(disabled()) {
                autonomous=false
                DiagnosticLog.event("MN13","mode=manual_v4")
                return
            }
            DiagnosticLog.event("MN13","mode=next_only preflight=start")
            val trial=File(root,"valhalla_tiles.tar")
            tar=if(trial.isFile)trial else File(ext,"routing/valhalla_tiles.tar")
            delta=File(root,MnFormat.COMPACT.dbName)
            // 2. Verify archives exist BEFORE creating/rotating logs or hashing the 1.9 GB TAR.
            if(!tar.isFile || !delta.isFile) {
                DiagnosticLog.event("MN13","unavailable=missing_archives")
                return
            }
            if(!root.isDirectory) check(root.mkdirs())
            val reportFile=File(root,"mn09.jsonl")
            worker.execute {
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    // 3. Validate SQLite schema/metadata before expensive SHA-256 hashing.
                    validateMetadata(delta,MnFormat.COMPACT)
                    stamps=listOf(stamp(tar),stamp(delta))
                    val start=System.nanoTime()
                    // 4. Verify full SHA-256 integrity (smaller delta first, then TAR).
                    check(sha(delta)==SHA) { "Delta SHA mismatch" }
                    check(sha(tar)==Mn06Provider.TAR) { "TAR SHA mismatch" }
                    // 5. Initialize native reader and bounded caches.
                    val p=Mn06Provider.open(tar,delta,MnFormat.COMPACT)
                    provider=p
                    checkUnchanged()
                    val members=MnMembershipCache(16384)
                    caches=List(2){MnMotionCache({q->
                        val x=p.queryStructured(q,members)
                        MnMotionLoad(x.keys,x.wireBytes,x.nativeMs,x.membershipMs,
                            x.parseMs,x.graphMergeMs,x.replacementSqlOtherMs,x.replacementGeometryMs)
                    },adaptive=true,directional=true)}
                    // 6. Only after preflight succeeds, rotate logs and publish the new session.
                    synchronized(this@Mn08Shadow) {
                        if(reportFile.exists()) {
                            val previous=File(root,"mn09.previous.jsonl")
                            if(previous.exists()) check(previous.delete())
                            check(reportFile.renameTo(previous))
                        }
                        report=reportFile
                        row(JSONObject().put("event","preflight").put("version","MN13").put("mode","next_only")
                            .put("v4_dir",archiveDir.exists()).put("v4_held",heldDir.isDirectory)
                            .put("pid",Process.myPid()).put("started_ms",System.currentTimeMillis()))
                        row(JSONObject().put("event","ready").put("tar_sha256",Mn06Provider.TAR)
                            .put("delta_sha256",SHA).put("preflight_ms",ms(start)))
                    }
                    ready=true
                    DiagnosticLog.event("MN13","mode=next_only ready=true")
                } catch(e: Exception) { stop("preflight",e) }
                  catch(e: LinkageError) { stop("preflight",e) }
            }
        } catch(e: Exception) { stop("initialization",e) }
    }

    private fun validateMetadata(deltaFile: File, format: MnFormat) {
        SQLiteDatabase.openDatabase(deltaFile.absolutePath,null,SQLiteDatabase.OPEN_READONLY).use { db ->
            check(db.version == format.version) { "Versione database diversa dal formato selezionato" }
            val meta=mutableMapOf<String,String>()
            db.rawQuery("SELECT key,value FROM meta",null).use { c ->
                while(c.moveToNext()) meta[c.getString(0)]=c.getString(1)
            }
            check(meta["schema"]==format.schema && meta["spatial_index"]==Mn06Provider.INDEX &&
                meta["complete"]=="1" && meta["engine"]==Mn06Provider.PIN &&
                meta["tar_sha256"]==Mn06Provider.TAR && meta["pbf_sha256"]==Mn06Provider.PBF) {
                "Wrong or incomplete Next archive"
            }
            if(format==MnFormat.COMPACT) {
                check(meta["geometry_encoding"]==MN05D_GEOMETRY &&
                    meta["attrs_encoding"]==MN05D_ATTRS &&
                    meta["source_grid_sha256"]==MN05D_BASELINE) {
                    "Wrong MN05d encoding or source"
                }
            }
        }
    }

    private fun stamp(f: File)=Pair(f.length(),f.lastModified())
    private fun checkUnchanged() {
        check(!disabled()) { "Next disabled" }
        check(stamps==listOf(stamp(tar),stamp(delta))) { "Input changed" }
    }
    private fun sha(f: File): String {
        check(f.isFile)
        val digest=MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered().use { input ->
            val bytes=ByteArray(1024*1024)
            while(true) {
                val n=input.read(bytes); if(n<0)break
                digest.update(bytes,0,n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    fun exportLogs(context: Context, zip: java.util.zip.ZipOutputStream): String {
        val ext = try { context.getExternalFilesDir(null) } catch (_: Exception) { null } ?: return ""
        return Mn09Archive.append(File(ext,"motomap-next"),zip,this)
    }

    private fun ms(start: Long)=(System.nanoTime()-start)/1e6
    @Synchronized private fun row(o: JSONObject) {
        report?.appendText(o.toString()+"\n")
    }

    private data class Candidate(val roads:List<MapRoadSegment>,val direct:Boolean?,val log:JSONObject)
    private data class Result(val candidate:Candidate?,val reason:String,val log:JSONObject)

    private fun block() {
        gate.block()
        lastGood.forEach { it.clear() }
    }

    @Synchronized private fun late(log:JSONObject) {
        try {
            // Bounded alongside the original sample cap. No location or raw keys.
            if(lateRows < 200) {
                row(log.put("event","late_completion").put("wall_ms",System.currentTimeMillis()))
                lateRows++
            }
        } catch(ex:Exception) {
            block()
            Log.w("MN13","Late log failed, Next blocked",ex)
        }
    }

    // Single native owner. The calling repository runs only on Dispatchers.IO.
    private fun read(i:Int,q:MnBox,trace:Mn09ReadTrace): Candidate {
        trace.phase="input_check"
        checkUnchanged()
        check(!gate.blocked)
        val audit=gate.audit(i)
        val start=System.nanoTime()
        trace.phase="cache_query"
        val x=if(i==1)caches[1].queryWithFallback(q,caches[0]) else caches[0].query(q)
        val cacheMs=ms(start)
        trace.keys=x.keys
        trace.phase="road_reconstruction"
        val roads=mn09Roads(x.keys)
        trace.phase="roundtrip_check"
        val converted=mn08Legacy(roads,q)
        trace.anomalies=converted.invalid+converted.unidentified
        val skipped=mn09RoundTrip(x.keys,converted)
        val vertices=roads.sumOf { it.points.size }
        trace.vertices=vertices
        val elapsed=ms(start)
        val log=JSONObject().put("mode",x.mode).put("loads",x.loads)
            .put("wire_bytes",x.wireBytes).put("native_ms",x.nativeMs)
            .put("cache_ms",cacheMs).put("next_ms",elapsed).put("convert_check_ms",elapsed-cacheMs)
            .put("membership_ms",x.membershipMs).put("parse_ms",x.parseMs)
            .put("graph_merge_ms",x.graphMergeMs).put("repl_sql_ms",x.replacementSqlOtherMs)
            .put("repl_geom_ms",x.replacementGeometryMs)
            .put("zero_length_skipped",skipped).put("drawable_keys",converted.keys.size)
            .put("next_keys",x.keys.size).put("next_roads",roads.size).put("vertices",vertices)
        if(audit){
            val t=System.nanoTime()
            trace.phase="direct_read"
            val direct=checkNotNull(provider).queryStructured(q)
            trace.phase="direct_parity"
            check(direct.keys==x.keys) { "cache_parity" }
            log.put("direct_exact",true).put("direct_ms",ms(t))
        }
        trace.phase="final_input_check"
        checkUnchanged()
        return Candidate(roads,if(audit) true else null,log)
    }

    private fun disabled()=disabledMarker.exists() || forceV4.exists()

    // No legacy supplier on this path. Empty means unavailable context, never a V4 retry.
    fun select(source:String,w:Int,s:Int,e:Int,n:Int):List<MapRoadSegment> {
        if (!autonomous || !ready) return emptyList()
        val i=when(source) { "android"->0; "ble_context"->1; else->return emptyList() }
        if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper()) return emptyList()
        val start=System.nanoTime()
        val q=MnBox(w,s,e,n)
        val requestId=requests.incrementAndGet()
        var submitted=0L
        var returned=0L
        val admission=Mn13Admission()
        fun done(reason:String,log:JSONObject=JSONObject(),roads:List<MapRoadSegment>?=null):List<MapRoadSegment>{
            val selected=roads.orEmpty()
            val beforeLock=System.nanoTime()
            try {
                synchronized(this) {
                    if(samples<MAX || (samples==MAX && reason in setOf("reader_error","cache_parity","timeout"))) {
                        log.put("log_wait_ms",ms(beforeLock))
                        log.put("admission_wait_ms",admission.waitMs)
                            .put("admission_attempts",admission.attempts)
                            .put("admission_recovered",admission.attempts>1 && submitted!=0L)
                        if(submitted!=0L) log.put("dispatch_ms",(submitted-start)/1e6)
                        if(returned!=0L) log.put("post_ms",(beforeLock-returned)/1e6)
                        log.put("reader","next_only").put("blocked",gate.blocked).put("request_id",requestId)
                        log.put("wall_ms",System.currentTimeMillis())
                        row(log.put("event","sample").put("seq",samples+1).put("source",source)
                            .put("elapsed_s",android.os.SystemClock.elapsedRealtime()/1000)
                            .put("width_e6",e-w).put("height_e6",n-s)
                            .put("selected",if(roads==null)"none" else "next")
                            .put("reason",reason).put("roads",selected.size).put("total_ms",ms(start)))
                        samples++
                        if(samples==MAX) row(JSONObject().put("event","log_cap").put("samples",samples))
                    }
                }
            } catch(ex:Exception){
                block()
                Log.w("MN13","Log failed, Next blocked",ex)
                return emptyList()
            }
            return selected
        }
        fun temporary(reason:String,log:JSONObject=JSONObject()):List<MapRoadSegment> {
            if(gate.blocked) return done("blocked",log)
            if(disabled()) return done("manual",log)
            try { checkUnchanged() } catch(_:Exception){ block();return done("input_changed",log) }
            val saved=lastGood[i].get(q,System.nanoTime())
            if(saved!=null && !gate.blocked)
                return done(reason,log.put("reuse_exact",true),saved)
            return done(reason,log)
        }

        if(gate.blocked) return done("blocked")
        if(disabled()) return done("manual")
        val lease=try {
            admission.acquire(i==0, { !gate.blocked && !disabled() }) { now ->
                slot.acquire(now,::late)
            }
        } catch(_:InterruptedException) {
            Thread.currentThread().interrupt()
            return done("interrupted")
        } ?: return temporary("busy",
            JSONObject().put("worker_age_ms",slot.ageMs(System.nanoTime())?:0))
        var abandoned=false
        try {
            val trace=Mn09ReadTrace()
            submitted=System.nanoTime()
            val future=try {
                worker.submit<Result>{
                    val entered=System.nanoTime()
                    var completion=JSONObject().put("request_id",requestId).put("source",source)
                        .put("reason","worker_failure")
                    try {
                        val candidate=read(i,q,trace)
                        val log=candidate.log.put("queue_ms",(entered-submitted)/1e6)
                            .put("worker_ms",ms(entered))
                        // Audit cadence is per completed, nonempty validated read;
                        // a slow completed audit is still a real parity check.
                        // A timed-out result is never delivered to an old caller.
                        val reason=if(gate.blocked) "blocked"
                            else if(candidate.roads.isEmpty()) "empty"
                            else gate.decide(i,candidate.direct)
                        if(gate.blocked) lastGood.forEach { it.clear() }
                        completion=JSONObject(log.toString()).put("request_id",requestId)
                            .put("source",source).put("reason",reason).put("phase",trace.phase)
                            .put("blocked",gate.blocked)
                        Result(candidate,reason,log)
                    } catch(cause:Throwable) {
                        block() // includes a mismatch/error that occurs after caller timeout
                        val reason=if(cause.message=="cache_parity") "cache_parity" else "reader_error"
                        Log.w("MN13","Next blocked",cause)
                        val log=trace.failure(cause).put("queue_ms",(entered-submitted)/1e6)
                            .put("worker_ms",ms(entered))
                        completion=JSONObject(log.toString()).put("request_id",requestId)
                            .put("source",source).put("reason",reason).put("blocked",true)
                        if(cause is VirtualMachineError) throw cause
                        Result(null,reason,log)
                    } finally {
                        lease.workerFinished(completion)
                    }
                }
            } catch(ex:Exception) {
                block()
                lease.workerFinished(JSONObject().put("request_id",requestId).put("source",source)
                    .put("reason","submission_error"))
                return done("reader_error",trace.failure(ex))
            }
            val result=try {
                future.get(250,java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch(_:java.util.concurrent.TimeoutException) {
                abandoned=true
                return temporary("timeout",JSONObject().put("phase",trace.phase))
            } catch(_:InterruptedException) {
                abandoned=true
                Thread.currentThread().interrupt()
                // Do not call Future.cancel: JNI may still own the reader.
                return done("interrupted",JSONObject().put("phase",trace.phase))
            } catch(ex:Exception) {
                block()
                return done("reader_error",JSONObject().put("error",ex.javaClass.simpleName)
                    .put("phase",trace.phase))
            }
            returned=System.nanoTime()
            val log=result.log
            log.put("handoff_ms",((returned-submitted)/1e6 -
                log.getDouble("queue_ms") - log.getDouble("worker_ms")).coerceAtLeast(0.0))
            if(result.reason!="next") return done(result.reason,log)
            if(disabled()) return done("manual",log)
            try { checkUnchanged() } catch(_:Exception){ block();return done("input_changed",log) }
            if(gate.blocked) return done("blocked",log)
            val roads=checkNotNull(result.candidate).roads
            lastGood[i].remember(q,System.nanoTime(),roads)
            return done("next",log,roads)
        } finally {
            lease.callerFinished(abandoned)
        }
    }

    /** Explicit preview probe. Separate from live caches/audit cadence;
     * one nonqueued lease per window, same timeout/late-owner rule as MN13. */
    fun coverageRoads(w:Int,s:Int,e:Int,n:Int):List<MapRoadSegment>? {
        if(!autonomous || !ready || gate.blocked || disabled() ||
            android.os.Looper.myLooper()==android.os.Looper.getMainLooper()) return null
        val requestId=requests.incrementAndGet()
        val lease=slot.acquire(System.nanoTime(),::late) ?: return null
        var abandoned=false
        try {
            val future=try {
                worker.submit<List<MapRoadSegment>> {
                    var reason="coverage_error"
                    try {
                        checkUnchanged()
                        check(!gate.blocked)
                        val q=MnBox(w,s,e,n)
                        val raw=checkNotNull(provider).queryStructured(q)
                        val roads=mn09Roads(raw.keys)
                        mn09RoundTrip(raw.keys,mn08Legacy(roads,q))
                        checkUnchanged()
                        reason="coverage_ok"
                        roads
                    } catch(t:Throwable) {
                        block()
                        throw t
                    } finally {
                        lease.workerFinished(JSONObject().put("source","preview_coverage").put("request_id",requestId).put("reason",reason))
                    }
                }
            } catch(e:Exception) {
                block()
                lease.workerFinished(JSONObject().put("source","preview_coverage").put("request_id",requestId).put("reason","submission_error"))
                return null
            }
            return try {
                future.get(250,java.util.concurrent.TimeUnit.MILLISECONDS).takeUnless { gate.blocked || disabled() }
            } catch(_:java.util.concurrent.TimeoutException) {
                abandoned=true;null
            } catch(_:InterruptedException) {
                abandoned=true;Thread.currentThread().interrupt();null
            } catch(_:Exception) {
                null
            }
        } finally {
            lease.callerFinished(abandoned)
        }
    }

    private fun stop(reason: String,error: Throwable?) {
        ready=false
        Log.w("MN13","Next unavailable: "+reason,error)
        DiagnosticLog.event("MN13","unavailable=$reason error=${error?.javaClass?.simpleName}")
        caches=emptyList()
        try { provider?.close() } catch(_: Exception) {} finally { provider=null;worker.shutdown() }
    }
}
