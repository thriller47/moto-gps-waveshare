package com.motogps.android.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal class MotoNluEngine(context: Context) : AutoCloseable {
    private val app=context.applicationContext
    companion object {
        private const val DIR="motonlu"
        private const val CHECKPOINT="37cdd1b9d6d46f3cf67a28454f5cf05a8751d3747c665e7404d226ccaf920f73"
        private val sha256Regex = Regex("[0-9a-f]{64}")
        private val requiredAssets = setOf("manifest.json","model.onnx","vocab.json","fixtures.json")
        fun available(context:Context)=runCatching {
            (context.assets.list(DIR) ?: emptyArray()).toSet().containsAll(requiredAssets)
        }.getOrDefault(false)
        fun bytes(context:Context)=runCatching { JSONObject(context.assets.open("$DIR/manifest.json").bufferedReader().use { it.readText() }).getLong("model_bytes") }.getOrDefault(0L)
    }
    private var verified=false
    private var cachedManifest:JSONObject?=null
    private var cachedTokenizer:NluWordPiece?=null
    private var cachedEnv:OrtEnvironment?=null
    private var cachedSession:OrtSession?=null

    private fun sha(input:InputStream):String {
        val md=MessageDigest.getInstance("SHA-256")
        input.use { stream ->
            val buf=ByteArray(65536)
            while(true) { val n=stream.read(buf);if(n<0)break;md.update(buf,0,n) }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private fun readAsset(name:String,expected:String?=null):String {
        val bytes=app.assets.open("$DIR/$name").use { it.readBytes() }
        if(expected!=null) require(sha(bytes.inputStream())==expected) { "Pacchetto NLU non integro: $name" }
        return bytes.toString(Charsets.UTF_8)
    }
    private fun strings(a:JSONArray)=List(a.length()) { a.getString(it) }
    private fun spanArray(a:JSONArray)=List(a.length()) {
        val s=a.getJSONObject(it);NluSpan(s.getString("role"),s.getInt("start"),s.getInt("end"),s.getString("text"))
    }
    private fun model(manifest:JSONObject):File {
        val hash=manifest.getString("model_sha256")
        require(hash.matches(sha256Regex))
        val target=File(app.cacheDir,"motonlu-$hash.onnx")
        if(!target.isFile || sha(target.inputStream())!=hash) {
            val tmp=File.createTempFile("motonlu-", ".tmp",app.cacheDir)
            try {
                app.assets.open("$DIR/model.onnx").use { input -> tmp.outputStream().use { input.copyTo(it) } }
                require(sha(tmp.inputStream())==hash) { "Modello ONNX non integro" }
                if(target.exists() && !target.delete()) error("Impossibile sostituire modello NLU corrotto")
                require(tmp.renameTo(target)) { "Impossibile installare modello NLU nella cache" }
            } finally { tmp.delete() }
        }
        return target
    }
    private fun ensureSession():Triple<JSONObject,NluWordPiece,OrtSession> {
        val m=cachedManifest
        val tok=cachedTokenizer
        val sess=cachedSession
        if(m!=null && tok!=null && sess!=null) return Triple(m,tok,sess)
        val manifest=JSONObject(readAsset("manifest.json"))
        require(manifest.getInt("version")==1 && manifest.getString("checkpoint_sha256")==CHECKPOINT &&
            strings(manifest.getJSONArray("bio"))==NluDecoder.bio &&
            strings(manifest.getJSONArray("tags"))==NluDecoder.tags &&
            strings(manifest.getJSONArray("roles"))==NluDecoder.roles) { "Pacchetto NLU incompatibile" }
        val vocabJson=JSONObject(readAsset("vocab.json",manifest.getString("vocab_sha256")))
        val vocab=vocabJson.keys().asSequence().associateWith { vocabJson.getLong(it) }
        val tokenizer=NluWordPiece(vocab,manifest)
        val env=OrtEnvironment.getEnvironment()
        val session=OrtSession.SessionOptions().use { opts ->
            opts.setIntraOpNumThreads(2)
            opts.setInterOpNumThreads(1)
            env.createSession(model(manifest).absolutePath,opts)
        }
        cachedManifest=manifest
        cachedTokenizer=tokenizer
        cachedEnv=env
        cachedSession=session
        return Triple(manifest,tokenizer,session)
    }
    @Synchronized override fun close() {
        runCatching { cachedSession?.close() }
        cachedSession=null
        cachedTokenizer=null
        cachedManifest=null
        cachedEnv=null
        verified=false
    }
    private data class NluOutputs(val token:Array<FloatArray>,val tag:FloatArray,val role:Array<FloatArray>)
    private fun run(env:OrtEnvironment,session:OrtSession,text:String,tokens:NluTokens,
                    capture: ((NluOutputs) -> Unit)? = null):NluPrediction {
        OnnxTensor.createTensor(env,arrayOf(tokens.ids)).use { ids ->
            OnnxTensor.createTensor(env,arrayOf(LongArray(tokens.ids.size){1L})).use { mask ->
                session.run(mapOf("input_ids" to ids,"attention_mask" to mask)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val token=(result.get("token_logits").get().value as Array<Array<FloatArray>>)[0]
                    @Suppress("UNCHECKED_CAST")
                    val tag=(result.get("tag_logits").get().value as Array<FloatArray>)[0]
                    @Suppress("UNCHECKED_CAST")
                    val role=(result.get("role_logits").get().value as Array<Array<FloatArray>>)[0]
                    capture?.invoke(NluOutputs(token,tag,role))
                    return NluDecoder.decode(text,tokens.offsets,token,tag,role)
                }
            }
        }
    }
    @Synchronized fun infer(original:String):NluMapped {
        val normalized=NluText.normalize(original)
        require(normalized.text.isNotBlank()) { "Richiesta vuota" }
        val (manifest,tokenizer,session)=ensureSession()
        val env=checkNotNull(cachedEnv)
        if(!verified) {
            val fixtures=JSONArray(readAsset("fixtures.json",manifest.getString("fixtures_sha256")))
            require(fixtures.length()==manifest.getInt("fixture_count") && fixtures.length()>0)
            var exact=0
            var extensions=0
            var different=0
            val divergences=JSONArray()
            var firstBlocking:JSONObject?=null
            for(i in 0 until fixtures.length()) {
                val f=fixtures.getJSONObject(i)
                val text=NluText.normalize(f.getString("original")).text
                val tokens=tokenizer.encode(text)
                val ids=f.getJSONArray("ids")
                val offsets=f.getJSONArray("offsets")
                require(text==f.getString("text") && ids.length()==tokens.ids.size && offsets.length()==tokens.offsets.size &&
                    tokens.ids.indices.all { j -> ids.getLong(j)==tokens.ids[j] &&
                        offsets.getJSONArray(j).getInt(0)==tokens.offsets[j].first &&
                        offsets.getJSONArray(j).getInt(1)==tokens.offsets[j].second }) { "Parità tokenizer NLU fallita (caso $i)" }
                var output:NluOutputs?=null
                val p=run(env,session,text,tokens) { output=it }
                val spans=(spanArray(f.getJSONArray("entities"))+spanArray(f.getJSONArray("rejected"))).sortedBy { it.start }
                val match=NluFixtureParity.classify(text,strings(f.getJSONArray("tags")).toSet(),spans,p)
                when(match) {
                    NluFixtureMatch.EXACT -> exact++
                    NluFixtureMatch.REJECTED_BOUNDARY_EXTENSION -> extensions++
                    NluFixtureMatch.DIFFERENT -> different++
                }
                if(match!=NluFixtureMatch.EXACT) {
                    val tensors=requireNotNull(output)
                    val report=JSONObject().apply {
                        put("fixture_index",i)
                        put("match",match.name)
                        put("model_sha256",manifest.getString("model_sha256"))
                        put("ort_version",env.version)
                        put("abi",JSONArray(android.os.Build.SUPPORTED_ABIS.toList()))
                        put("expected",f)
                        put("actual_tags",JSONArray(p.tags.sorted()))
                        put("actual_spans",JSONArray(p.spans.map { span -> JSONObject().apply {
                            put("role",span.role);put("start",span.start);put("end",span.end);put("text",span.text)
                        } }))
                        fun matrix(rows:Array<FloatArray>)=JSONArray(rows.map { row -> JSONArray(row.map { it.toDouble() }) })
                        put("token_logits",matrix(tensors.token))
                        put("tag_logits",JSONArray(tensors.tag.map { it.toDouble() }))
                        put("role_logits",matrix(tensors.role))
                    }
                    // Bundled synthetic fixture only; not a live utterance.
                    divergences.put(report)
                    if(match==NluFixtureMatch.DIFFERENT && firstBlocking==null) firstBlocking=report
                    android.util.Log.w("MotoNLU","Fixture $i: ${match.name}; expected=$spans; actual=${p.spans}")
                }
            }
            val passed=NluFixtureParity.accepted(fixtures.length(),exact,extensions,different)
            val summary=JSONObject().apply {
                put("model_sha256",manifest.getString("model_sha256"))
                put("ort_version",env.version)
                put("abi",JSONArray(android.os.Build.SUPPORTED_ABIS.toList()))
                put("fixture_count",fixtures.length())
                put("tokenizer_exact",fixtures.length())
                put("exact",exact)
                put("rejected_boundary_extensions",extensions)
                put("different",different)
                put("passed",passed)
                put("divergences",divergences)
            }
            val savedSummary=runCatching {
                File(app.filesDir,"motonlu-parity-summary.json").writeText(summary.toString(2))
            }.isSuccess
            android.util.Log.i("MotoNLU","Fixture gate: $exact/${fixtures.length()} exact, $extensions rejected boundary extensions, $different other differences; passed=$passed; summary saved=$savedSummary")
            if(!passed) {
                val failing=firstBlocking ?: divergences.optJSONObject(0)
                val saved=runCatching {
                    requireNotNull(failing)
                    File(app.filesDir,"motonlu-parity-failure.json").writeText(failing.toString(2))
                }.isSuccess
                close()
                error("Parità decoder/ONNX NLU fallita: $exact/${fixtures.length()} esatti, $extensions confini rifiutati, $different altre divergenze. " +
                    if(saved) "Report diagnostico salvato." else "Controlla logcat.")
            }
            File(app.filesDir,"motonlu-parity-failure.json").delete()
            verified=true
        }
        val prediction=run(env,session,normalized.text,tokenizer.encode(normalized.text))
        return NluIntentMapper.map(original,prediction,normalized).copy(raw=prediction)
    }
}
