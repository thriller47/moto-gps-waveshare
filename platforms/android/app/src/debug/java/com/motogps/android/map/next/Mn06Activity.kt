package com.motogps.android.map.next

import android.app.Activity
import android.os.Bundle
import android.os.Build
import com.motogps.android.BuildConfig
import android.os.Debug
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.motogps.android.map.HybridMapRepository
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.ceil

private const val MN07_COMPACT_SHA="5deea9567028added7884db3574689c2017f9823a5ac57312a49736fc8f141f3"

/** Laboratory only, run at the bench without an active navigation session. */
class Mn06Activity : Activity() {
    private val worker=Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var run: Button
    private lateinit var reference: Button
    private lateinit var binary: Button
    private lateinit var structured: Button
    private lateinit var motion: Button
    private lateinit var adaptiveMotion: Button
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(24,32,24,24) }
        adaptiveMotion=Button(this).apply { text="MN07d.1 · A/B/C cache adattiva" }
        motion=Button(this).apply { text="MN07d · A/B cache in movimento" }
        structured=Button(this).apply { text="MN07b/c · A/B chiavi strutturate" }
        binary=Button(this).apply { text="MN07a · A/B testo vs binario" }
        run=Button(this).apply { text="MN05d · Confronto formato compatto" }
        reference=Button(this).apply { text="MN06 · Riferimento MN05c" }
        status=TextView(this).apply { text="Solo a banco. Verifica SHA-256, 12 finestre, 20 ripetizioni.\nNon modifica le mappe in uso." }
        root.addView(adaptiveMotion);root.addView(motion);root.addView(structured);root.addView(binary);root.addView(run);root.addView(reference);root.addView(ScrollView(this).apply { addView(status) })
        setContentView(root)
        adaptiveMotion.setOnClickListener { start(MnFormat.COMPACT,true,true,true,true) }
        motion.setOnClickListener { start(MnFormat.COMPACT,true,true,true) }
        structured.setOnClickListener { start(MnFormat.COMPACT,true,true) }
        binary.setOnClickListener { start(MnFormat.COMPACT,true) }
        run.setOnClickListener { start(MnFormat.COMPACT) }
        reference.setOnClickListener { start(MnFormat.GRID) }
    }
    private fun start(format: MnFormat, paired: Boolean=false, optimized: Boolean=false, moving: Boolean=false, adaptive: Boolean=false) {
        adaptiveMotion.isEnabled=false
        motion.isEnabled=false
        structured.isEnabled=false
        binary.isEnabled=false
        run.isEnabled=false
        reference.isEnabled=false
        status.text=""
        worker.submit {
            try { test(format,paired,optimized,moving,adaptive) }
            catch(t: Throwable){ say("\nERRORE: "+t.javaClass.simpleName+": "+t.message) }
            finally{runOnUiThread { if(!isDestroyed){adaptiveMotion.isEnabled=true;motion.isEnabled=true;structured.isEnabled=true;binary.isEnabled=true;run.isEnabled=true;reference.isEnabled=true} }}
        }
    }
    private fun say(text: String){runOnUiThread { if(!isDestroyed)status.append(text+"\n") }}
    private fun sha(file: File): String {
        check(file.isFile && file.length()>0) { "File mancante: "+file.name }
        val md=MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(1024*1024).use { input ->
            val buf=ByteArray(1024*1024)
            while(true){check(!Thread.currentThread().isInterrupted);val n=input.read(buf);if(n<0)break;md.update(buf,0,n)}
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private fun stats(values: List<Double>): JSONObject {
        val sorted=values.sorted()
        fun p(q: Double)=sorted[(ceil(q*sorted.size).toInt()-1).coerceIn(sorted.indices)]
        return JSONObject().put("samples",JSONArray(values)).put("p50",p(.50)).put("p95",p(.95)).put("max",sorted.last())
    }
    private fun test(format: MnFormat, paired: Boolean, optimized: Boolean, moving: Boolean, adaptive: Boolean) {
        check(BuildConfig.MN06_ENABLED) { "MN06 non incluso nel rollback Valhalla ufficiale" }
        check(Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a") { "MN06 diagnostica disponibile solo su ARM64" }
        val ext=checkNotNull(getExternalFilesDir(null))
        val root=File(ext,"motomap-next")
        check(root.isDirectory) { "Directory di prova mancante: motomap-next" }
        val reportName=if(adaptive) "mn07d1-android-report.json" else if(moving) "mn07d-android-report.json" else if(optimized) "mn07bc-android-report.json" else if(paired) "mn07a-android-report.json" else format.reportName
        val previous=File(root,reportName)
        if(previous.exists()) {
            val archive=File(root,reportName.removeSuffix(".json")+".previous-${System.currentTimeMillis()}.json")
            check(previous.renameTo(archive)) { "Impossibile archiviare il precedente report" }
        }
        val delta=File(root,format.dbName)
        val spec=JSONObject(File(root,format.specName).readText())
        require(spec.optString("schema")==format.schema &&
                spec.optString("spatial_index")==Mn06Provider.INDEX) {
            "Delta non compatibile con il formato scelto. Copiare database e report corrispondenti."
        }
        require(spec.getBoolean("complete") &&
                spec.getString("engine")==Mn06Provider.PIN && spec.getString("tar_sha256")==Mn06Provider.TAR &&
                spec.getString("pbf_sha256")==Mn06Provider.PBF && spec.getInt("rows_verified")==4106642)
        if(format==MnFormat.COMPACT) {
            require(spec.optString("geometry_encoding")==MN05D_GEOMETRY && spec.optString("attrs_encoding")==MN05D_ATTRS &&
                spec.optString("source_grid_sha256")==MN05D_BASELINE && spec.getInt("compact_rows_verified")==4106642 &&
                spec.getInt("compact_oracle_windows")==12) { "MN05d non verificato o provenienza errata" }
        }
        say("Formato: "+format.schema)
        require(delta.length()==spec.getLong("db_bytes"))
        val trialTar=File(root,"valhalla_tiles.tar")
        val tar=if(trialTar.isFile)trialTar else File(ext,"routing/valhalla_tiles.tar")
        say("Controllo SHA-256 TAR (circa 2 GB) e Delta…")
        val hashStart=System.nanoTime()
        require(sha(tar)==Mn06Provider.TAR) { "TAR diverso da Italia V7; usare la copia sperimentale, NON sostituire il routing." }
        require(sha(delta)==spec.getString("db_sha256")) { "Delta danneggiato o diverso dal report" }
        val hashMs=(System.nanoTime()-hashStart)/1e6
        val oracle=spec.getJSONArray("oracle")
        require(oracle.length()==12)
        if(paired) {
            require(format==MnFormat.COMPACT && spec.getString("db_sha256")==MN07_COMPACT_SHA) {
                "MN07a richiede lo stesso MN05d del benchmark precedente."
            }
            if(adaptive) compareAdaptiveMotion(root,tar,delta,spec,oracle,hashMs,reportName)
            else if(moving) compareMotion(root,tar,delta,spec,oracle,hashMs,reportName)
            else if(optimized) compareGeometry(root,tar,delta,spec,oracle,hashMs,reportName)
            else compareTransports(root,tar,delta,spec,oracle,hashMs,reportName)
            return
        }
        val repository=HybridMapRepository(applicationContext)
        val pss0=Debug.getPss()
        val openStart=System.nanoTime()
        val results=JSONArray()
        var passed=0
        var openMs=0.0
        Mn06Provider.open(tar,delta,format).use { provider ->
            openMs=(System.nanoTime()-openStart)/1e6
            for(i in 0 until oracle.length()) {
                check(!Thread.currentThread().isInterrupted)
                val win=oracle.getJSONObject(i);val q=win.getJSONArray("box")
                val box=MnBox(q.getInt(0),q.getInt(1),q.getInt(2),q.getInt(3))
                val name=win.getString("name")
                repository.clearTileCache()
                val native=ArrayList<Double>();val merge=ArrayList<Double>();val decode=ArrayList<Double>();val full=ArrayList<Double>();val legacy=ArrayList<Double>()
                var nextKeys=emptySet<String>();var legacyKeys=emptySet<String>()
                var firstNext=0.0;var firstLegacy=0.0
                var graph=0;var replacements=0;var suppressed=0;var excluded=0
                var stable=true;var stableV4=true
                // Alternate order every repetition; first queries reported separately.
                for(rep in 0..20){
                    check(!Thread.currentThread().isInterrupted)
                    fun next(){
                        val t=System.nanoTime();val x=provider.query(box);val elapsed=(System.nanoTime()-t)/1e6
                        if(rep==0){nextKeys=x.keys;firstNext=elapsed;graph=x.graphRecords;replacements=x.replacementWays;suppressed=x.suppressedRecords;excluded=x.excludedRecords}
                        else{stable=stable && nextKeys==x.keys;native.add(x.nativeMs);merge.add(x.mergeMs);decode.add(x.decodeMs);full.add(elapsed)}
                    }
                    fun old(){
                        val t=System.nanoTime()
                        val k=v4Keys(repository.loadFromRegionalFiles(box.s,box.w,box.n,box.e),box)
                        val elapsed=(System.nanoTime()-t)/1e6
                        if(rep==0){legacyKeys=k;firstLegacy=elapsed}
                        else{stableV4=stableV4 && legacyKeys==k;legacy.add(elapsed)}
                    }
                    if((rep+i)%2==0){next();old()}else{old();next()}
                }
                val nextHash=digest(nextKeys);val v4Hash=digest(legacyKeys)
                val ok=stable && nextKeys.size==win.getInt("count") && nextHash==win.getString("sha256")
                if(ok)passed++
                val missingV4=legacyKeys-nextKeys;val extraV4=nextKeys-legacyKeys
                val row=JSONObject().put("name",name).put("oracle_count",win.getInt("count"))
                    .put("oracle_sha256",win.getString("sha256")).put("next_count",nextKeys.size).put("next_sha256",nextHash)
                    .put("oracle_pass",ok).put("next_repeat_stable",stable).put("v4_repeat_stable",stableV4)
                    .put("v4_count",legacyKeys.size).put("v4_sha256",v4Hash)
                    .put("only_v4",missingV4.size).put("only_next",extraV4.size)
                    .put("only_v4_examples",JSONArray(missingV4.sorted().take(10))).put("only_next_examples",JSONArray(extraV4.sorted().take(10)))
                    .put("first_next_ms",firstNext).put("first_v4_ms",firstLegacy)
                    .put("warm_next_ms",stats(full)).put("warm_v4_ms",stats(legacy))
                    .put("warm_native_ms",stats(native)).put("warm_merge_ms",stats(merge)).put("warm_delta_decode_ms",stats(decode))
                    .put("graph_records",graph).put("replacement_ways",replacements)
                    .put("suppressed_graph_records",suppressed).put("excluded_graph_records",excluded)
                    .put("process_pss_kib",Debug.getPss())
                results.put(row)
                say("$name: oracle "+(if(ok)"OK" else "MISMATCH")+
                    "; Next ${nextKeys.size}, v4 ${legacyKeys.size}; warm p95 "+
                    "%.2f/%.2f ms".format(stats(full).getDouble("p95"),stats(legacy).getDouble("p95")))
            }
        }
        val report=JSONObject().put("schema",if(format==MnFormat.COMPACT) "mn05d-shadow-1" else "mn06-shadow-1")
            .put("archive_schema",format.schema)
            .put("geometry_encoding",if(format==MnFormat.COMPACT) MN05D_GEOMETRY else "e6-id-fixed16")
            .put("attrs_encoding",if(format==MnFormat.COMPACT) MN05D_ATTRS else "sqlite-columns")
            .put("source_grid_sha256",if(format==MnFormat.COMPACT) MN05D_BASELINE else spec.getString("db_sha256"))
            .put("pbf_sha256",Mn06Provider.PBF).put("complete",true)
            .put("wrapper_mode","integrated-arm64").put("oracle_passed",passed).put("oracle_total",oracle.length()).put("tar_sha256",Mn06Provider.TAR)
            .put("spatial_index",Mn06Provider.INDEX).put("db_sha256",spec.getString("db_sha256")).put("data_bytes",tar.length()+delta.length())
            .put("tar_bytes",tar.length()).put("delta_bytes",delta.length())
            .put("hash_ms",hashMs).put("reader_open_ms",openMs).put("process_pss_before_kib",pss0)
            .put("process_pss_after_kib",Debug.getPss()).put("windows",results)
            .put("limitations","No OS-cache reset, no live route/BLE; installed v4 may come from different extract. PSS is whole process, not isolated delta.")
        val out=File(root,format.reportName)
        val tmp=File(root,format.reportName+".partial")
        tmp.writeText(report.toString(2));check(tmp.renameTo(out))
        say("Fine: $passed/${oracle.length()} oracle OK. Report: ${out.name}.")
    }
    private class TransportSamples {
        val full=ArrayList<Double>()
        val native=ArrayList<Double>()
        val parse=ArrayList<Double>()
        val member=ArrayList<Double>()
        val graph=ArrayList<Double>()
        val replacement=ArrayList<Double>()
        val decode=ArrayList<Double>()
        val bytes=ArrayList<Double>()
        val sqlOther=ArrayList<Double>()
        val geometry=ArrayList<Double>()
        fun add(x: MnResult<*>,elapsed: Double) {
            full.add(elapsed);native.add(x.nativeMs);parse.add(x.parseMs);member.add(x.membershipMs)
            graph.add(x.graphMergeMs);replacement.add(x.replacementMs);decode.add(x.decodeMs);bytes.add(x.wireBytes.toDouble())
            sqlOther.add(x.replacementSqlOtherMs);geometry.add(x.replacementGeometryMs)
        }
    }
    private fun summarize(s: TransportSamples,first: Double): JSONObject =
        JSONObject().put("first_query_ms",first).put("warm_full_ms",stats(s.full))
            .put("warm_native_ms",stats(s.native)).put("warm_parse_ms",stats(s.parse))
            .put("warm_membership_ms",stats(s.member)).put("warm_graph_merge_ms",stats(s.graph))
            .put("warm_replacement_ms",stats(s.replacement)).put("warm_delta_decode_ms",stats(s.decode))
            .put("wire_bytes",stats(s.bytes))

    // Same database, reader and worker for both transports; alternate order.
    // Avoid the V4 tile cache and compare both outputs with the original oracle.
    private fun compareTransports(root: File,tar: File,delta: File,spec: JSONObject,oracle: JSONArray,
                                  hashMs: Double,reportName: String) {
        val pss0=Debug.getPss()
        val openStart=System.nanoTime()
        var openMs=0.0
        val results=JSONArray()
        var passed=0
        var rawPassed=0
        var textPassed=0
        var binaryPassed=0
        Mn06Provider.open(tar,delta,MnFormat.COMPACT).use { provider ->
            openMs=(System.nanoTime()-openStart)/1e6
            for(i in 0 until oracle.length()) {
                check(!Thread.currentThread().isInterrupted)
                val win=oracle.getJSONObject(i);val q=win.getJSONArray("box")
                val box=MnBox(q.getInt(0),q.getInt(1),q.getInt(2),q.getInt(3))
                val name=win.getString("name")
                val textSamples=TransportSamples();val binarySamples=TransportSamples()
                var firstText=0.0;var firstBinary=0.0
                var textKeys=emptySet<String>();var binaryKeys=emptySet<String>()
                var stableText=true;var stableBinary=true;var samePairs=true
                var referenceCounts=emptyList<Int>()
                val differences=ArrayList<Double>()
                fun counts(x: MnResult<*>)=listOf(x.graphRecords,x.replacementWays,x.suppressedRecords,x.excludedRecords)
                for(rep in 0..20) {
                    check(!Thread.currentThread().isInterrupted)
                    fun measure(t: MnTransport): Pair<MnResult<String>,Double> {
                        val start=System.nanoTime()
                        val x=provider.query(box,t)
                        return x to (System.nanoTime()-start)/1e6
                    }
                    val t: Pair<MnResult<String>,Double>
                    val b: Pair<MnResult<String>,Double>
                    if((rep+i)%2==0){t=measure(MnTransport.TEXT);b=measure(MnTransport.BINARY)}
                    else{b=measure(MnTransport.BINARY);t=measure(MnTransport.TEXT)}
                    val tx=t.first;val bx=b.first
                    samePairs=samePairs && tx.keys==bx.keys && counts(tx)==counts(bx)
                    if(rep==0) {
                        textKeys=tx.keys;binaryKeys=bx.keys;firstText=t.second;firstBinary=b.second
                        referenceCounts=counts(tx)
                    } else {
                        stableText=stableText && textKeys==tx.keys && referenceCounts==counts(tx)
                        stableBinary=stableBinary && binaryKeys==bx.keys
                        textSamples.add(tx,t.second);binarySamples.add(bx,b.second)
                        differences.add(b.second-t.second)
                    }
                }
                // Outside timing: compare every raw graph record, even those replaced/excluded.
                val wire=provider.auditWire(box)
                if(wire.exact)rawPassed++
                val textHash=digest(textKeys);val binaryHash=digest(binaryKeys)
                val expected=win.getString("sha256");val expectedCount=win.getInt("count")
                val textOk=stableText && textHash==expected && textKeys.size==expectedCount
                val binaryOk=stableBinary && binaryHash==expected && binaryKeys.size==expectedCount
                if(textOk)textPassed++
                if(binaryOk)binaryPassed++
                val ok=textOk && binaryOk && samePairs && wire.exact
                if(ok)passed++
                val textStats=summarize(textSamples,firstText);val binaryStats=summarize(binarySamples,firstBinary)
                val row=JSONObject().put("name",name).put("oracle_count",expectedCount).put("oracle_sha256",expected)
                    .put("text_count",textKeys.size).put("binary_count",binaryKeys.size)
                    .put("text_sha256",textHash).put("binary_sha256",binaryHash)
                    .put("text_oracle_pass",textOk).put("binary_oracle_pass",binaryOk).put("oracle_pass",ok)
                    .put("text_repeat_stable",stableText).put("binary_repeat_stable",stableBinary)
                    .put("all_pairs_exact",samePairs).put("raw_wire_exact",wire.exact)
                    .put("raw_text_bytes",wire.textBytes).put("raw_binary_bytes",wire.binaryBytes)
                    .put("graph_records",referenceCounts[0]).put("replacement_ways",referenceCounts[1])
                    .put("suppressed_graph_records",referenceCounts[2]).put("excluded_graph_records",referenceCounts[3])
                    .put("text",textStats).put("binary",binaryStats)
                    .put("warm_paired_binary_minus_text_ms",stats(differences))
                    .put("process_pss_kib",Debug.getPss())
                results.put(row)
                say("$name: "+(if(ok)"OK" else "MISMATCH")+"; p95 testo/binario "+
                    "%.2f/%.2f ms".format(stats(textSamples.full).getDouble("p95"),stats(binarySamples.full).getDouble("p95")))
            }
        }
        val report=JSONObject().put("schema","mn07a-shadow-ab-1").put("complete",true)
            .put("archive_schema",MnFormat.COMPACT.schema).put("db_sha256",spec.getString("db_sha256"))
            .put("tar_sha256",Mn06Provider.TAR).put("pbf_sha256",Mn06Provider.PBF)
            .put("wire_format","mn07-le-v1").put("oracle_passed",passed).put("oracle_total",oracle.length())
            .put("text_oracle_passed",textPassed).put("binary_oracle_passed",binaryPassed).put("raw_wire_passed",rawPassed)
            .put("warm_pairs_per_window",20).put("tar_bytes",tar.length()).put("delta_bytes",delta.length())
            .put("hash_ms",hashMs).put("reader_open_ms",openMs).put("process_pss_before_kib",pss0)
            .put("process_pss_after_kib",Debug.getPss()).put("windows",results)
            .put("limitations","Shared reader/cache; first pair is ordered, not OS-cold. PSS whole process for both arms. No V4 query, routing concurrency, live or energy test. Raw wire audit outside timing.")
        val tmp=File(root,reportName+".partial")
        tmp.writeText(report.toString(2));check(tmp.renameTo(File(root,reportName)))
        say("Fine MN07a: $passed/${oracle.length()} oracle + A/B + raw OK. Report: $reportName.")
    }
    private fun compareGeometry(root: File,tar: File,delta: File,spec: JSONObject,oracle: JSONArray,
                                hashMs: Double,reportName: String) {
        val pss0=Debug.getPss()
        val openStart=System.nanoTime()
        var openMs=0.0
        val results=JSONArray()
        var passed=0
        var exactWarmPairs=0
        var rawPassed=0
        Mn06Provider.open(tar,delta,MnFormat.COMPACT).use { provider ->
            openMs=(System.nanoTime()-openStart)/1e6
            for(i in 0 until oracle.length()) {
                val win=oracle.getJSONObject(i);val q=win.getJSONArray("box")
                val box=MnBox(q.getInt(0),q.getInt(1),q.getInt(2),q.getInt(3))
                val name=win.getString("name")
                val baseline=TransportSamples();val optimized=TransportSamples()
                val differences=ArrayList<Double>();val canonicalMs=ArrayList<Double>()
                val withStringsMs=ArrayList<Double>()
                var firstA=0.0;var firstB=0.0
                var keysA=emptySet<String>();var keysB=emptySet<String>()
                var stableA=true;var stableB=true;var samePairs=true
                var exactPairs=0
                var referenceCounts=emptyList<Int>()
                fun counts(x: MnResult<*>)=listOf(x.graphRecords,x.replacementWays,x.suppressedRecords,x.excludedRecords,x.wireBytes)
                for(rep in 0..20) {
                    check(!Thread.currentThread().isInterrupted)
                    fun old(): Pair<MnResult<String>,Double> {
                        val t=System.nanoTime();val x=provider.query(box,MnTransport.BINARY,true)
                        return x to (System.nanoTime()-t)/1e6
                    }
                    fun new(): Pair<MnResult<MnSegmentKey>,Double> {
                        val t=System.nanoTime();val x=provider.queryStructured(box)
                        return x to (System.nanoTime()-t)/1e6
                    }
                    val a: Pair<MnResult<String>,Double>
                    val b: Pair<MnResult<MnSegmentKey>,Double>
                    if((rep+i)%2==0){a=old();b=new()}else{b=new();a=old()}
                    // Outside both query timers: materialize the diagnostic representation,
                    // report its cost separately. Never let a hash collision prove equality.
                    val t=System.nanoTime()
                    val strings=canonicalKeys(b.first.keys)
                    val convert=(System.nanoTime()-t)/1e6
                    val exact=a.first.keys==strings && b.first.keys.size==strings.size && counts(a.first)==counts(b.first)
                    samePairs=samePairs && exact
                    if(rep==0) {
                        keysA=a.first.keys;keysB=strings;referenceCounts=counts(a.first)
                        firstA=a.second;firstB=b.second
                    } else {
                        if(exact) { exactPairs++;exactWarmPairs++ }
                        stableA=stableA && keysA==a.first.keys && referenceCounts==counts(a.first)
                        stableB=stableB && keysB==strings && referenceCounts==counts(b.first)
                        baseline.add(a.first,a.second);optimized.add(b.first,b.second)
                        differences.add(b.second-a.second)
                        canonicalMs.add(convert);withStringsMs.add(b.second+convert)
                    }
                }
                val wire=provider.auditWire(box)
                if(wire.exact)rawPassed++
                val expected=win.getString("sha256");val count=win.getInt("count")
                val hashA=digest(keysA);val hashB=digest(keysB)
                val oracleA=stableA && keysA.size==count && hashA==expected
                val oracleB=stableB && keysB.size==count && hashB==expected
                val ok=oracleA && oracleB && samePairs && wire.exact
                if(ok)passed++
                fun profile(samples: TransportSamples,first: Double)=summarize(samples,first)
                    .put("warm_replacement_sql_other_ms",stats(samples.sqlOther))
                    .put("warm_replacement_geometry_ms",stats(samples.geometry))
                results.put(JSONObject().put("name",name).put("oracle_count",count).put("oracle_sha256",expected)
                    .put("baseline_count",keysA.size).put("structured_count",keysB.size)
                    .put("baseline_sha256",hashA).put("structured_sha256",hashB)
                    .put("baseline_oracle_pass",oracleA).put("structured_oracle_pass",oracleB)
                    .put("oracle_pass",ok).put("baseline_repeat_stable",stableA).put("structured_repeat_stable",stableB)
                    .put("all_pairs_exact",samePairs).put("exact_warm_pairs",exactPairs).put("raw_wire_exact",wire.exact)
                    .put("graph_records",referenceCounts[0]).put("replacement_ways",referenceCounts[1])
                    .put("suppressed_graph_records",referenceCounts[2]).put("excluded_graph_records",referenceCounts[3])
                    .put("baseline",profile(baseline,firstA)).put("structured",profile(optimized,firstB))
                    .put("warm_paired_structured_minus_baseline_ms",stats(differences))
                    .put("warm_structured_canonicalization_ms",stats(canonicalMs))
                    .put("warm_structured_query_plus_canonicalization_ms",stats(withStringsMs))
                    .put("process_pss_kib",Debug.getPss()))
                say("$name: "+(if(ok)"OK" else "MISMATCH")+"; p95 MN07a/strutturato "+
                    "%.2f/%.2f ms".format(stats(baseline.full).getDouble("p95"),stats(optimized.full).getDouble("p95")))
            }
        }
        val report=JSONObject().put("schema","mn07bc-shadow-ab-1").put("complete",true)
            .put("archive_schema",MnFormat.COMPACT.schema).put("db_sha256",spec.getString("db_sha256"))
            .put("tar_sha256",Mn06Provider.TAR).put("pbf_sha256",Mn06Provider.PBF).put("wire_format","mn07-le-v1")
            .put("oracle_passed",passed).put("oracle_total",oracle.length()).put("raw_wire_passed",rawPassed)
            .put("warm_pairs_per_window",20).put("exact_warm_pairs",exactWarmPairs)
            .put("tar_bytes",tar.length()).put("delta_bytes",delta.length())
            .put("hash_ms",hashMs).put("reader_open_ms",openMs).put("process_pss_before_kib",pss0)
            .put("process_pss_after_kib",Debug.getPss()).put("windows",results)
            .put("limitations","Shared binary reader/cache and profiling in both arms. First pair not OS-cold. Structured output differs in representation; canonical conversion outside query timing, separately reported. SQL/other residual includes query setup, cursor/blob/attrs, bookkeeping and timers; geometry includes decode and add. PSS whole process; no live, energy or routing concurrency test.")
        val tmp=File(root,reportName+".partial")
        tmp.writeText(report.toString(2));check(tmp.renameTo(File(root,reportName)))
        say("Fine MN07b/c: $passed/${oracle.length()} oracle, $exactWarmPairs/${oracle.length()*20} coppie warm. Report: $reportName.")
    }
    private fun compareMotion(root: File,tar: File,delta: File,spec: JSONObject,oracle: JSONArray,
                              hashMs: Double,reportName: String) {
        val pss0=Debug.getPss()
        val openStart=System.nanoTime()
        var openMs=0.0
        val results=JSONArray()
        var oraclePassed=0;var exactTotal=0;var pairTotal=0
        var rawPassed=0;var loadsTotal=0;var peakKeys=0;var hitTotal=0
        var baselineWireTotal=0L;var cacheWireTotal=0L
        Mn06Provider.open(tar,delta,MnFormat.COMPACT).use { provider ->
            openMs=(System.nanoTime()-openStart)/1e6
            for(i in 0 until oracle.length()) {
                check(!Thread.currentThread().isInterrupted)
                val win=oracle.getJSONObject(i);val q=win.getJSONArray("box")
                val box=MnBox(q.getInt(0),q.getInt(1),q.getInt(2),q.getInt(3))
                val name=win.getString("name")
                val expected=win.getString("sha256");val count=win.getInt("count")
                val membership=MnMembershipCache()
                val cache=MnMotionCache({ region ->
                    val x=provider.queryStructured(region,membership)
                    MnMotionLoad(x.keys,x.wireBytes,x.nativeMs,x.membershipMs)
                })
                val steps=motionSteps(box)
                val rows=JSONArray()
                val baseline=ArrayList<Double>();val cached=ArrayList<Double>();val differences=ArrayList<Double>()
                val hitTimes=ArrayList<Double>();val loadTimes=ArrayList<Double>()
                val modes=linkedMapOf<String,Int>()
                var exact=0;var anchorOk=true;var anchorChecks=0
                var sources=0;var maxKeys=0;var maxAttrs=0
                var baseWire=0L;var cacheWire=0L
                for((j,step) in steps.withIndex()) {
                    check(!Thread.currentThread().isInterrupted)
                    fun direct(): Pair<MnResult<MnSegmentKey>,Double> {
                        val t=System.nanoTime();val x=provider.queryStructured(step.box)
                        return x to (System.nanoTime()-t)/1e6
                    }
                    fun increment(): Pair<MnMotionResult,Double> {
                        val t=System.nanoTime();val x=cache.query(step.box)
                        return x to (System.nanoTime()-t)/1e6
                    }
                    val a: Pair<MnResult<MnSegmentKey>,Double>
                    val b: Pair<MnMotionResult,Double>
                    if((i+j)%2==0){a=direct();b=increment()}else{b=increment();a=direct()}
                    val ax=a.first;val bx=b.first
                    val same=ax.keys==bx.keys
                    if(same)exact++
                    if(step.box==box) {
                        anchorChecks++
                        anchorOk=anchorOk && ax.keys.size==count && bx.keys.size==count &&
                            digest(canonicalKeys(ax.keys))==expected && digest(canonicalKeys(bx.keys))==expected
                    }
                    baseline.add(a.second);cached.add(b.second);differences.add(b.second-a.second)
                    if(bx.loads==0)hitTimes.add(b.second)else loadTimes.add(b.second)
                    modes[bx.mode]=(modes[bx.mode]?:0)+1
                    sources+=bx.loads;maxKeys=maxOf(maxKeys,bx.retainedKeys);maxAttrs=maxOf(maxAttrs,membership.size)
                    baseWire+=ax.wireBytes;cacheWire+=bx.wireBytes
                    val r=JSONObject().put("step",j).put("phase",step.name)
                        .put("box",JSONArray(listOf(step.box.w,step.box.s,step.box.e,step.box.n)))
                        .put("mode",bx.mode).put("baseline_ms",a.second).put("cached_ms",b.second)
                        .put("baseline_native_ms",ax.nativeMs).put("cached_native_ms",bx.nativeMs)
                        .put("baseline_membership_ms",ax.membershipMs).put("cached_membership_ms",bx.membershipMs)
                        .put("baseline_wire_bytes",ax.wireBytes).put("cached_wire_bytes",bx.wireBytes)
                        .put("source_queries",bx.loads).put("retained_keys",bx.retainedKeys)
                        .put("membership_entries",membership.size).put("baseline_count",ax.keys.size)
                        .put("cached_count",bx.keys.size).put("exact",same)
                    if(!same) {
                        val missing=ax.keys-bx.keys;val extra=bx.keys-ax.keys
                        r.put("missing_count",missing.size).put("extra_count",extra.size)
                            .put("missing_examples",JSONArray(missing.take(5).map { it.canonicalLine() }))
                            .put("extra_examples",JSONArray(extra.take(5).map { it.canonicalLine() }))
                    }
                    rows.put(r)
                }
                val wire=provider.auditWire(box)
                if(wire.exact)rawPassed++
                val ok=anchorChecks>=3 && anchorOk && exact==steps.size && wire.exact
                if(ok)oraclePassed++
                exactTotal+=exact;pairTotal+=steps.size;loadsTotal+=sources;hitTotal+=hitTimes.size
                peakKeys=maxOf(peakKeys,maxKeys);baselineWireTotal+=baseWire;cacheWireTotal+=cacheWire
                val modeCounts=JSONObject();for((k,v) in modes)modeCounts.put(k,v)
                val row=JSONObject().put("name",name).put("oracle_count",count).put("oracle_sha256",expected)
                    .put("oracle_pass",ok).put("anchor_oracle_pass",anchorOk).put("anchor_checks",anchorChecks)
                    .put("raw_wire_exact",wire.exact).put("exact_pairs",exact).put("total_pairs",steps.size)
                    .put("mode_counts",modeCounts).put("baseline_source_queries",steps.size).put("cached_source_queries",sources)
                    .put("baseline_wire_bytes",baseWire).put("cached_wire_bytes",cacheWire)
                    .put("retained_keys_peak",maxKeys).put("membership_entries_peak",maxAttrs)
                    .put("membership_hits",membership.hits).put("membership_misses",membership.misses)
                    .put("membership_evictions",membership.evictions)
                    .put("first_baseline_ms",baseline.first()).put("first_cached_ms",cached.first())
                    .put("all_baseline_ms",stats(baseline)).put("all_cached_ms",stats(cached))
                    .put("moving_baseline_ms",stats(baseline.drop(1))).put("moving_cached_ms",stats(cached.drop(1)))
                    .put("all_paired_cached_minus_baseline_ms",stats(differences))
                    .put("baseline_total_ms",baseline.sum()).put("cached_total_ms",cached.sum())
                    .put("process_pss_kib",Debug.getPss()).put("steps",rows)
                if(hitTimes.isNotEmpty())row.put("cache_hit_ms",stats(hitTimes))
                if(loadTimes.isNotEmpty())row.put("cache_load_ms",stats(loadTimes))
                results.put(row)
                say("$name: $exact/${steps.size} coppie; "+(if(ok)"OK" else "MISMATCH")+
                    "; $sources query cache; p95 integrale/cache "+
                    "%.2f/%.2f ms".format(stats(baseline).getDouble("p95"),stats(cached).getDouble("p95")))
            }
        }
        val report=JSONObject().put("schema","mn07d-motion-ab-1").put("complete",true)
            .put("archive_schema",MnFormat.COMPACT.schema).put("db_sha256",spec.getString("db_sha256"))
            .put("tar_sha256",Mn06Provider.TAR).put("pbf_sha256",Mn06Provider.PBF).put("wire_format","mn07-le-v1")
            .put("oracle_passed",oraclePassed).put("oracle_total",oracle.length()).put("raw_wire_passed",rawPassed)
            .put("exact_pairs",exactTotal).put("total_pairs",pairTotal).put("cache_hit_steps",hitTotal)
            .put("cached_source_queries",loadsTotal).put("baseline_source_queries",pairTotal)
            .put("baseline_wire_bytes",baselineWireTotal).put("cached_wire_bytes",cacheWireTotal)
            .put("retained_keys_peak",peakKeys).put("retained_keys_cap",MN07D_MAX_KEYS)
            .put("pad_x_e6",MN07D_PAD_X).put("pad_y_e6",MN07D_PAD_Y).put("membership_cap",8192)
            .put("tar_bytes",tar.length()).put("delta_bytes",delta.length())
            .put("hash_ms",hashMs).put("reader_open_ms",openMs).put("process_pss_before_kib",pss0)
            .put("process_pss_after_kib",Debug.getPss()).put("windows",results)
            .put("limitations","Synthetic translations/zoom/jump, not GPS replay. Cache and membership reset per window; same immutable reader/SQLite used by alternating arms, not OS-cold or independent memory. All misses, initial fill and jumps included. Direct comparison is MN07b/c structured keys; original PBF oracle only at anchor; shifted windows compare direct, not independent OSM ground truth. Cache mismatches counted, never hidden by parity fallback. No live, routing concurrency, energy or FPS test.")
        val tmp=File(root,reportName+".partial")
        tmp.writeText(report.toString(2));check(tmp.renameTo(File(root,reportName)))
        say("Fine MN07d: $oraclePassed/${oracle.length()} finestre, $exactTotal/$pairTotal coppie; report $reportName.")
    }
    private class MotionArmSamples {
        val full=ArrayList<Double>()
        val hit=ArrayList<Double>()
        val refill=ArrayList<Double>()
        val zoomOut=ArrayList<Double>()
        val native=ArrayList<Double>()
        val membership=ArrayList<Double>()
        val modes=linkedMapOf<String,Int>()
        var queries=0;var bytes=0L;var peakKeys=0;var peakAttrs=0
        fun add(x: MnMotionResult, elapsed: Double, phase: String, attrs: Int) {
            full.add(elapsed);native.add(x.nativeMs);membership.add(x.membershipMs)
            if(x.loads==0) hit.add(elapsed) else refill.add(elapsed)
            if(phase=="zoom_out")zoomOut.add(elapsed)
            modes[x.mode]=(modes[x.mode]?:0)+1
            queries+=x.loads;bytes+=x.wireBytes
            peakKeys=maxOf(peakKeys,x.retainedKeys);peakAttrs=maxOf(peakAttrs,attrs)
        }
    }

    private fun motionSummary(s: MotionArmSamples): JSONObject {
        val modes=JSONObject();for((k,v) in s.modes)modes.put(k,v)
        val r=JSONObject().put("all_ms",stats(s.full)).put("total_ms",s.full.sum())
            .put("native_ms",stats(s.native)).put("membership_ms",stats(s.membership))
            .put("source_queries",s.queries).put("wire_bytes",s.bytes)
            .put("hit_steps",s.hit.size).put("load_steps",s.refill.size).put("mode_counts",modes)
            .put("retained_keys_peak",s.peakKeys).put("membership_entries_peak",s.peakAttrs)
        if(s.hit.isNotEmpty())r.put("hit_ms",stats(s.hit))
        if(s.refill.isNotEmpty())r.put("load_ms",stats(s.refill))
        if(s.zoomOut.isNotEmpty())r.put("zoom_out_ms",stats(s.zoomOut))
        return r
    }

    private fun compareAdaptiveMotion(root: File,tar: File,delta: File,spec: JSONObject,oracle: JSONArray,
                                      hashMs: Double,reportName: String) {
        val names=listOf("direct","strips","adaptive")
        val aggregate=List(3){MotionArmSamples()}
        val pairedDelta=ArrayList<Double>();val multiStripDelta=ArrayList<Double>()
        val zoomOutDelta=ArrayList<Double>()
        val pss0=Debug.getPss();val openStart=System.nanoTime()
        var openMs=0.0
        val windows=JSONArray()
        var exactTotal=0;var total=0;var rawPassed=0;var passed=0
        var stripsExactTotal=0;var adaptiveExactTotal=0
        Mn06Provider.open(tar,delta,MnFormat.COMPACT).use { provider ->
            openMs=(System.nanoTime()-openStart)/1e6
            for(i in 0 until oracle.length()) {
                check(!Thread.currentThread().isInterrupted)
                val win=oracle.getJSONObject(i);val q=win.getJSONArray("box")
                val box=MnBox(q.getInt(0),q.getInt(1),q.getInt(2),q.getInt(3))
                val count=win.getInt("count");val expected=win.getString("sha256")
                val name=win.getString("name")
                // Separate geometry and membership caches; only native reader and DB shared.
                val membership=List(2){MnMembershipCache()}
                fun load(region: MnBox,m: MnMembershipCache): MnMotionLoad {
                    val x=provider.queryStructured(region,m)
                    return MnMotionLoad(x.keys,x.wireBytes,x.nativeMs,x.membershipMs)
                }
                val strips=MnMotionCache({region->load(region,membership[0])})
                val adaptive=MnMotionCache({region->load(region,membership[1])},adaptive=true)
                val samples=List(3){MotionArmSamples()}
                val rows=JSONArray()
                val steps=motionSteps(box)
                var exact=0;var stripsExact=0;var adaptiveExact=0
                var anchors=0;var anchorOk=true
                val deltaMs=ArrayList<Double>();val multiMs=ArrayList<Double>();val zoomMs=ArrayList<Double>()
                for((j,step) in steps.withIndex()) {
                    check(!Thread.currentThread().isInterrupted)
                    val order=motionArmOrder(i,j)
                    val measured=arrayOfNulls<MnMotionResult>(3)
                    val millis=DoubleArray(3)
                    for(arm in order) {
                        val t=System.nanoTime()
                        if(arm==0) {
                            val x=provider.queryStructured(step.box)
                            millis[arm]=(System.nanoTime()-t)/1e6
                            measured[arm]=MnMotionResult(x.keys,"direct",1,x.wireBytes.toLong(),
                                x.nativeMs,x.membershipMs,0,null)
                        } else {
                            val x=if(arm==1) strips.query(step.box) else adaptive.query(step.box)
                            millis[arm]=(System.nanoTime()-t)/1e6
                            measured[arm]=x
                        }
                    }
                    val a=checkNotNull(measured[0])
                    val b=checkNotNull(measured[1])
                    val c=checkNotNull(measured[2])
                    val oldOk=a.keys==b.keys;val newOk=a.keys==c.keys
                    if(oldOk)stripsExact++
                    if(newOk)adaptiveExact++
                    if(oldOk && newOk)exact++
                    if(step.box==box) {
                        anchors++
                        for(x in listOf(a,b,c)) {
                            val current=x.keys.size==count && digest(canonicalKeys(x.keys))==expected
                            anchorOk=anchorOk && current
                        }
                    }
                    val r=JSONObject().put("step",j).put("phase",step.name)
                        .put("box",JSONArray(listOf(step.box.w,step.box.s,step.box.e,step.box.n)))
                        .put("order",JSONArray(order.map { names[it] }))
                        .put("strips_exact",oldOk).put("adaptive_exact",newOk)
                    for(arm in 0..2) {
                        val x=checkNotNull(measured[arm])
                        val attrs=if(arm==0)0 else membership[arm-1].size
                        samples[arm].add(x,millis[arm],step.name,attrs)
                        aggregate[arm].add(x,millis[arm],step.name,attrs)
                        val v=JSONObject().put("ms",millis[arm]).put("mode",x.mode)
                            .put("native_ms",x.nativeMs).put("membership_ms",x.membershipMs)
                            .put("source_queries",x.loads).put("wire_bytes",x.wireBytes)
                            .put("retained_keys",x.retainedKeys).put("membership_entries",attrs)
                            .put("count",x.keys.size)
                        if(arm!=0 && x.keys!=a.keys) {
                            val missing=a.keys-x.keys;val extra=x.keys-a.keys
                            v.put("missing_count",missing.size).put("extra_count",extra.size)
                                .put("missing_examples",JSONArray(missing.take(5).map { it.canonicalLine() }))
                                .put("extra_examples",JSONArray(extra.take(5).map { it.canonicalLine() }))
                        }
                        r.put(names[arm],v)
                    }
                    val diff=millis[2]-millis[1]
                    pairedDelta.add(diff);deltaMs.add(diff)
                    if(b.mode=="incremental" && b.loads>=2) {
                        multiStripDelta.add(diff);multiMs.add(diff)
                    }
                    if(step.name=="zoom_out"){zoomOutDelta.add(diff);zoomMs.add(diff)}
                    rows.put(r)
                }
                val wire=provider.auditWire(box);if(wire.exact)rawPassed++
                val ok=anchors>=3 && anchorOk && exact==steps.size && wire.exact
                if(ok)passed++
                exactTotal+=exact;stripsExactTotal+=stripsExact;adaptiveExactTotal+=adaptiveExact;total+=steps.size
                val r=JSONObject().put("name",name).put("oracle_count",count).put("oracle_sha256",expected)
                    .put("oracle_pass",ok).put("anchor_oracle_pass",anchorOk).put("anchor_checks",anchors)
                    .put("raw_wire_exact",wire.exact).put("exact_triples",exact).put("total_steps",steps.size)
                    .put("strips_exact_steps",stripsExact).put("adaptive_exact_steps",adaptiveExact)
                    .put("adaptive_minus_strips_ms",stats(deltaMs)).put("zoom_out_adaptive_minus_strips_ms",stats(zoomMs))
                    .put("process_pss_kib",Debug.getPss()).put("steps",rows)
                if(multiMs.isNotEmpty())r.put("multi_strip_adaptive_minus_strips_ms",stats(multiMs))
                for(arm in 0..2) {
                    val v=motionSummary(samples[arm]).put("first_ms",samples[arm].full.first())
                        .put("after_first_ms",stats(samples[arm].full.drop(1)))
                    if(arm!=0) {
                        val m=membership[arm-1]
                        v.put("membership_hits",m.hits).put("membership_misses",m.misses)
                            .put("membership_evictions",m.evictions)
                    }
                    r.put(names[arm],v)
                }
                windows.put(r)
                say("$name: $exact/${steps.size} triple; "+(if(ok)"OK" else "MISMATCH")+
                    "; p95 integrale/strisce/adattiva "+"%.2f/%.2f/%.2f ms".format(
                        stats(samples[0].full).getDouble("p95"),stats(samples[1].full).getDouble("p95"),
                        stats(samples[2].full).getDouble("p95")))
            }
        }
        val report=JSONObject().put("schema","mn07d1-motion-abc-1").put("complete",true)
            .put("archive_schema",MnFormat.COMPACT.schema).put("db_sha256",spec.getString("db_sha256"))
            .put("tar_sha256",Mn06Provider.TAR).put("pbf_sha256",Mn06Provider.PBF).put("wire_format","mn07-le-v1")
            .put("oracle_passed",passed).put("oracle_total",oracle.length()).put("raw_wire_passed",rawPassed)
            .put("exact_triples",exactTotal).put("total_steps",total)
            .put("strips_exact_steps",stripsExactTotal).put("adaptive_exact_steps",adaptiveExactTotal)
            .put("adaptive_minus_strips_ms",stats(pairedDelta)).put("zoom_out_adaptive_minus_strips_ms",stats(zoomOutDelta))
            .put("retained_keys_cap_per_cache",MN07D_MAX_KEYS).put("pad_x_e6",MN07D_PAD_X)
            .put("pad_y_e6",MN07D_PAD_Y).put("membership_cap_per_cache",8192)
            .put("tar_bytes",tar.length()).put("delta_bytes",delta.length())
            .put("hash_ms",hashMs).put("reader_open_ms",openMs).put("process_pss_before_kib",pss0)
            .put("process_pss_after_kib",Debug.getPss()).put("windows",windows)
            .put("limitations","Synthetic same 480 steps as MN07d, all six ABC orders balanced across windows. Separate caches and LRU per arm, shared immutable native reader/SQLite; no isolated memory, OS-cold or runtime energy. All misses and jumps included. Direct comparison is MN07b/c; PBF oracle only at anchor. No live/FPS/routing concurrency test. Multi-strip subset is based on the original strips arm; adaptive rebuild uses padded target, not unpadded direct window.")
        if(multiStripDelta.isNotEmpty())report.put("multi_strip_adaptive_minus_strips_ms",stats(multiStripDelta))
        for(arm in 0..2)report.put(names[arm],motionSummary(aggregate[arm]))
        val tmp=File(root,reportName+".partial")
        tmp.writeText(report.toString(2));check(tmp.renameTo(File(root,reportName)))
        say("Fine MN07d.1: $passed/${oracle.length()} finestre, $exactTotal/$total triple; report $reportName.")
    }
    override fun onDestroy(){worker.shutdownNow();super.onDestroy()}
}
