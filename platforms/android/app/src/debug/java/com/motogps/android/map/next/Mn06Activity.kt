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

/** Laboratory only, run at the bench without an active navigation session. */
class Mn06Activity : Activity() {
    private val worker=Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var run: Button
    private lateinit var reference: Button
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(24,32,24,24) }
        run=Button(this).apply { text="MN05d · Confronto formato compatto" }
        reference=Button(this).apply { text="MN06 · Riferimento MN05c" }
        status=TextView(this).apply { text="Solo a banco. Verifica SHA-256, 12 finestre, 20 ripetizioni.\nNon modifica le mappe in uso." }
        root.addView(run);root.addView(reference);root.addView(ScrollView(this).apply { addView(status) })
        setContentView(root)
        run.setOnClickListener { start(MnFormat.COMPACT) }
        reference.setOnClickListener { start(MnFormat.GRID) }
    }
    private fun start(format: MnFormat) {
        run.isEnabled=false
        reference.isEnabled=false
        status.text=""
        worker.submit {
            try { test(format) }
            catch(t: Throwable){ say("\nERRORE: "+t.javaClass.simpleName+": "+t.message) }
            finally{runOnUiThread { if(!isDestroyed){run.isEnabled=true;reference.isEnabled=true} }}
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
    private fun test(format: MnFormat) {
        check(BuildConfig.MN06_ENABLED) { "MN06 non incluso nel rollback Valhalla ufficiale" }
        check(Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a") { "MN06 diagnostica disponibile solo su ARM64" }
        val ext=checkNotNull(getExternalFilesDir(null))
        val root=File(ext,"motomap-next")
        check(root.isDirectory) { "Directory di prova mancante: motomap-next" }
        val previous=File(root,format.reportName)
        if(previous.exists()) {
            val archive=File(root,format.reportName.removeSuffix(".json")+".previous-${System.currentTimeMillis()}.json")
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
    override fun onDestroy(){worker.shutdownNow();super.onDestroy()}
}
