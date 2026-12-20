package com.motogps.android.map.next

import android.content.Context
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

/** Read-only laboratory observer. The legacy list is freshly created by the repository
 * and is never mutated here. All hashing, DB/JNI, comparison and disk writes run
 * on one background worker with a separate native reader, never on the routing actor. */
internal object Mn08Shadow {
    private const val SHA="5deea9567028added7884db3574689c2017f9823a5ac57312a49736fc8f141f3"
    private const val MAX=1800
    private val slot=Mn08Slot()
    private val started=AtomicBoolean()
    private val droppedInvalid=AtomicLong()
    @Volatile var ready=false
        private set
    private val worker=Executors.newSingleThreadExecutor()
    private var provider: Mn06Provider?=null
    private var caches: List<MnMotionCache> = emptyList()
    private var members: List<MnMembershipCache> = emptyList()
    private var report: File?=null
    private lateinit var disabledMarker: File
    private lateinit var tar: File
    private lateinit var delta: File
    private var stamps=emptyList<Pair<Long,Long>>()
    private var samples=0
    private val perSource=IntArray(2)

    fun init(context: Context) {
        // 1. Verify shadow observer is enabled for this build/ABI and not opted out.
        if(!BuildConfig.MN06_ENABLED || Build.SUPPORTED_ABIS.firstOrNull()!="arm64-v8a" ||
            !started.compareAndSet(false,true)) return
        try {
            val ext=context.getExternalFilesDir(null) ?: return
            val root=File(ext,"motomap-next")
            disabledMarker=File(root,"mn08-shadow.disabled")
            if(disabledMarker.exists()) return
            val trial=File(root,"valhalla_tiles.tar")
            tar=if(trial.isFile)trial else File(ext,"routing/valhalla_tiles.tar")
            delta=File(root,MnFormat.COMPACT.dbName)
            // 2. Verify archives exist BEFORE creating/rotating logs or hashing the 1.9 GB TAR.
            if(!tar.isFile || !delta.isFile) {
                Log.i("MN08Shadow","Archives absent; shadow observer skipped")
                return
            }
            if(!root.isDirectory) check(root.mkdirs())
            val reportFile=File(root,"mn08-shadow.jsonl")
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
                    members=List(2){MnMembershipCache()}
                    caches=List(2){i->MnMotionCache({q->
                        val x=p.queryStructured(q,members[i])
                        MnMotionLoad(x.keys,x.wireBytes,x.nativeMs,x.membershipMs)
                    },adaptive=true)}
                    // 6. Only after preflight succeeds, rotate logs and publish the new session.
                    if(reportFile.exists()) {
                        val previous=File(root,"mn08-shadow.previous.jsonl")
                        if(previous.exists()) check(previous.delete())
                        check(reportFile.renameTo(previous))
                    }
                    report=reportFile
                    row(JSONObject().put("event","preflight").put("version","MN08a"))
                    row(JSONObject().put("event","ready").put("tar_sha256",Mn06Provider.TAR)
                        .put("delta_sha256",SHA).put("preflight_ms",ms(start)))
                    ready=true
                } catch(e: Exception) { stop("preflight",e) }
                  catch(e: LinkageError) { stop("preflight",e) }
            }
        } catch(e: Exception) { Log.w("MN08Shadow","Initialization skipped",e) }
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
        check(!disabledMarker.exists()) { "Shadow disabled" }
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
    private fun ms(start: Long)=(System.nanoTime()-start)/1e6
    private fun row(o: JSONObject) { report?.appendText(o.toString()+"\n") }

    fun offer(source: String,w: Int,s: Int,e: Int,n: Int,roads: List<MapRoadSegment>,legacyMs: Double) {
        if(!ready) return
        val i=when(source) { "android"->0; "ble_context"->1; else->return }
        // Match strict bounds enforced by mn06.cpp and Mn07MotionCache.validNativeBox().
        if(w>=e || s>=n || w<= -180000000 || e>=180000000 || s<= -90000000 || n>=90000000 ||
            e.toLong()-w>250000 || n.toLong()-s>250000) return
        if(!slot.acquire(i,System.nanoTime())) return
        try {
            worker.execute {
                try {
                    checkUnchanged()
                    val q=MnBox(w,s,e,n)
                    val start=System.nanoTime()
                    val next=caches[i].query(q)
                    val nextMs=ms(start)
                    val compareStart=System.nanoTime()
                    val old=mn08Legacy(roads,q)
                    val onlyOld=old.keys.count{it !in next.keys}
                    val onlyNext=next.keys.count{it !in old.keys}
                    val compareMs=ms(compareStart)
                    // First and every tenth accepted observation per source.
                    val audit=perSource[i]%10==0
                    var directMs: Double?=null
                    var directExact: Boolean?=null
                    if(audit) {
                        val t=System.nanoTime()
                        val direct=checkNotNull(provider).queryStructured(q)
                        directMs=ms(t); directExact=direct.keys==next.keys
                    }
                    checkUnchanged()
                    samples++;perSource[i]++
                    row(JSONObject().put("event","sample").put("seq",samples)
                        .put("source",source).put("source_seq",perSource[i])
                        .put("elapsed_s",android.os.SystemClock.elapsedRealtime()/1000)
                        .put("width_e6",e-w).put("height_e6",n-s)
                        .put("legacy_ms",legacyMs).put("next_ms",nextMs).put("compare_ms",compareMs)
                        .put("legacy_roads",roads.size).put("legacy_keys",old.keys.size)
                        .put("legacy_unidentified",old.unidentified).put("legacy_invalid",old.invalid)
                        .put("next_keys",next.keys.size).put("only_legacy",onlyOld).put("only_next",onlyNext)
                        .put("mode",next.mode).put("loads",next.loads).put("wire_bytes",next.wireBytes)
                        .put("native_ms",next.nativeMs).put("membership_ms",next.membershipMs)
                        .put("retained",next.retainedKeys).put("direct_ms",directMs ?: JSONObject.NULL)
                        .put("direct_exact",directExact ?: JSONObject.NULL)
                        .put("dropped_busy",slot.droppedBusy.get()).put("dropped_throttle",slot.droppedThrottle.get())
                        .put("dropped_invalid",droppedInvalid.get()))
                    if(directExact==false) stop("cache_parity",null)
                    else if(samples>=MAX) stop("sample_cap",null)
                } catch(ex: IllegalArgumentException) {
                    // An isolated invalid sample must not permanently disable the shadow observer.
                    val dropped=droppedInvalid.incrementAndGet()
                    Log.w("MN08Shadow","Invalid sample skipped ($dropped)",ex)
                } catch(ex: Exception) { stop("sample",ex) }
                  catch(ex: LinkageError) { stop("sample",ex) }
                finally { slot.release() }
            }
        } catch(ex: Exception) { slot.release(); ready=false; Log.w("MN08Shadow","Observer unavailable",ex) }
    }

    private fun stop(reason: String,error: Throwable?) {
        ready=false
        try {
            row(JSONObject().put("event","stopped").put("reason",reason)
                .put("samples",samples).put("error",error?.javaClass?.simpleName ?: "")
                .put("dropped_busy",slot.droppedBusy.get()).put("dropped_throttle",slot.droppedThrottle.get())
                .put("dropped_invalid",droppedInvalid.get()))
        } catch(_: Exception) {}
        Log.w("MN08Shadow","Stopped: "+reason,error)
        caches=emptyList();members=emptyList()
        try { provider?.close() } catch(_: Exception) {} finally { provider=null;worker.shutdown() }\n    }\n}
