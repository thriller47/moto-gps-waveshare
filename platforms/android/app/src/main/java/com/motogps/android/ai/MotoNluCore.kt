package com.motogps.android.ai

import java.text.Normalizer
import java.util.Locale
import kotlin.math.exp
import org.json.JSONObject

/** All offsets are UTF-16 indices, with source mapping retained across STT normalization. */
internal data class NluSpan(val role: String, val start: Int, val end: Int, val text: String)
internal data class NluInput(val text: String, val starts: List<Int>, val ends: List<Int>) {
    fun restore(original: String, span: NluSpan): NluSpan {
        val a = starts[span.start]
        val b = ends[span.end - 1]
        return NluSpan(span.role, a, b, original.substring(a,b))
    }
}
internal object NluText {
    fun whitespace(cp: Int) = Character.isWhitespace(cp) || Character.isSpaceChar(cp) || cp == 0x85
    fun punctuation(cp: Int) = Character.getType(cp) in setOf(20,21,22,23,24,29,30)
    fun normalize(original: String): NluInput {
        val text = StringBuilder()
        val starts = mutableListOf<Int>()
        val ends = mutableListOf<Int>()
        fun add(s: String, a: Int, b: Int) {
            text.append(s)
            repeat(s.length) { starts.add(a); ends.add(b) }
        }
        var a = 0
        while (a < original.length) {
            val cp = original.codePointAt(a)
            val b = a + Character.charCount(cp)
            val lowered = original.substring(a,b).lowercase(Locale.ROOT)
            var k = 0
            while (k < lowered.length) {
                val lc = lowered.codePointAt(k)
                val n = Character.charCount(lc)
                if (whitespace(lc) || punctuation(lc)) {
                    if (text.isNotEmpty() && text.last() != ' ') add(" ",a,b)
                } else add(lowered.substring(k,k+n),a,b)
                k += n
            }
            a = b
        }
        if (text.endsWith(" ")) {
            text.setLength(text.length-1)
            starts.removeAt(starts.lastIndex)
            ends.removeAt(ends.lastIndex)
        }
        return NluInput(text.toString(),starts,ends)
    }
}

internal data class NluTokens(val ids: LongArray, val offsets: List<Pair<Int,Int>>)
internal class NluWordPiece(private val vocab: Map<String,Long>, private val manifest: JSONObject) {
    private val norm = manifest.getJSONObject("normalizer")
    private val lowercase = norm.getBoolean("lowercase")
    private val stripAccents = if (norm.isNull("strip_accents")) lowercase else norm.getBoolean("strip_accents")
    private val clean = norm.getBoolean("clean_text")
    private val chinese = norm.getBoolean("handle_chinese_chars")
    private val maxChars = manifest.getInt("max_input_chars_per_word")
    private val unk = manifest.getLong("unk_id")
    private val cls = manifest.getLong("cls_id")
    private val sep = manifest.getLong("sep_id")
    private fun isBertPunc(c: Int) = c in 33..47 || c in 58..64 || c in 91..96 || c in 123..126 || NluText.punctuation(c)
    private fun isChinese(c: Int) = c in 0x4E00..0x9FFF || c in 0x3400..0x4DBF ||
        c in 0x20000..0x2A6DF || c in 0x2A700..0x2B73F || c in 0x2B740..0x2B81F ||
        c in 0x2B820..0x2CEAF || c in 0xF900..0xFAFF || c in 0x2F800..0x2FA1F

    fun encode(text: String): NluTokens {
        val ids = mutableListOf(cls)
        val offsets = mutableListOf(0 to 0)
        val word = StringBuilder()
        val starts = mutableListOf<Int>()
        val ends = mutableListOf<Int>()
        fun append(s: String,a: Int,b: Int) {
            word.append(s)
            repeat(s.length) { starts.add(a); ends.add(b) }
        }
        fun flush() {
            if (word.isEmpty()) return
            val str = word.toString()
            val out = mutableListOf<Long>()
            val spans = mutableListOf<Pair<Int,Int>>()
            var a = 0
            var failed = str.codePointCount(0,str.length) > maxChars
            while (a < str.length && !failed) {
                var b = str.length
                var id: Long? = null
                while (b > a) {
                    id = vocab[(if (a == 0) "" else "##") + str.substring(a,b)]
                    if (id != null) break
                    b = str.offsetByCodePoints(b,-1)
                }
                if (id == null) failed = true else {
                    out.add(id)
                    spans.add(starts[a] to ends[b-1])
                    a = b
                }
            }
            if (failed) {
                ids.add(unk); offsets.add(starts.first() to ends.last())
            } else {
                ids.addAll(out); offsets.addAll(spans)
            }
            word.setLength(0); starts.clear(); ends.clear()
        }
        var a = 0
        while (a < text.length) {
            val cp = text.codePointAt(a)
            val b = a + Character.charCount(cp)
            if (NluText.whitespace(cp)) flush()
            else if (!(clean && (cp == 0 || cp == 0xfffd || Character.getType(cp) in setOf(15,16)))) {
                var s = text.substring(a,b)
                if (lowercase) s = s.lowercase(Locale.ROOT)
                if (stripAccents) {
                    s = Normalizer.normalize(s,Normalizer.Form.NFD).replace(Regex("\\p{Mn}"),"")
                }
                if (s.isNotEmpty()) {
                    if (isBertPunc(cp) || (chinese && isChinese(cp))) {
                        flush(); append(s,a,b); flush()
                    } else append(s,a,b)
                }
            }
            a = b
        }
        flush()
        ids.add(sep); offsets.add(0 to 0)
        require(ids.size <= manifest.getInt("length")) { "Richiesta troppo lunga: dividila in comandi più brevi." }
        return NluTokens(ids.toLongArray(),offsets)
    }
}

internal data class NluPrediction(val tags: Set<String>, val spans: List<NluSpan>, val modeConfidence: Double)
internal object NluDecoder {
    val bio = listOf("O","B-LOCATION","I-LOCATION","B-DURATION","I-DURATION")
    val roles = listOf("DESTINATION","WAYPOINT","STOP_LOCATION","REJECTED_LOCATION")
    val tags = listOf("POINT_TO_POINT", "ROUND_TRIP", "NEARBY_SERVICE", "NO_ACTION", "AVOID_HIGHWAYS", "CURVY_LOW", "CURVY_MEDIUM", "CURVY_HIGH", "PREFER_HAIRPINS", "ASPHALT_ONLY", "AVOID_BAD_WEATHER", "SERVICE_ALONG_ROUTE", "MIDPOINT", "HIGHWAY_THRESHOLD", "POI_RESTAURANT", "POI_BAR", "POI_CAFE", "POI_HOTEL", "POI_FUEL", "TOURIST_BELVEDERE", "TOURIST_VETTA", "TOURIST_CASCATA", "TOURIST_CASTELLO", "TOURIST_LAGO", "TOURIST_SPIAGGIA", "TOURIST_TERME_NATURALI", "TOURIST_ROVINE", "TOURIST_ARCHEOLOGIA", "TOURIST_MONUMENTO", "TOURIST_MUSEO", "TOURIST_PARCO", "TOURIST_GIARDINO", "TOURIST_RISERVA", "TOURIST_ATTRAZIONE")
    val groups = listOf(listOf("POINT_TO_POINT","ROUND_TRIP","NEARBY_SERVICE","NO_ACTION"),
        listOf("CURVY_LOW","CURVY_MEDIUM","CURVY_HIGH"),
        listOf("POI_RESTAURANT","POI_BAR","POI_CAFE","POI_HOTEL","POI_FUEL"))
    private val word = Regex("(?U)[\\p{L}\\p{N}]+(?:['’\\-][\\p{L}\\p{N}]+)*|[^\\s]")
    private data class Group(val start: Int,var end: Int,val pieces: MutableList<Int>)
    fun decode(text: String, offsets: List<Pair<Int,Int>>, token: Array<FloatArray>,
               tag: FloatArray, role: Array<FloatArray>): NluPrediction {
        require(token.size==offsets.size && role.size==offsets.size && tag.size==tags.size &&
            token.all { it.size==bio.size && it.all(Float::isFinite) } &&
            role.all { it.size==roles.size && it.all(Float::isFinite) } && tag.all(Float::isFinite))
        val units = word.findAll(text).map { it.range.first to (it.range.last+1) }.toList()
        val words = mutableListOf<Group>()
        offsets.forEachIndexed { i,(s,e) ->
            if (s < e) {
                val overlap=units.filter { (a,b) -> a<e && b>s }
                if (overlap.isNotEmpty()) {
                    val start=overlap.first().first
                    val end=overlap.last().second
                    val last=words.lastOrNull()
                    if (last!=null && start<last.end) {
                        last.end=maxOf(last.end,end);last.pieces.add(i)
                    } else words.add(Group(start,end,mutableListOf(i)))
                }
            }
        }
        val emissions = words.map { g ->
            DoubleArray(5) { k ->
                g.pieces.mapIndexed { i,p -> token[p][if (i>0 && (k==1 || k==3)) k+1 else k].toDouble() }.average()
            }
        }
        val spans = mutableListOf<NluSpan>()
        if (emissions.isNotEmpty()) {
            var prev=emissions.first().copyOf()
            prev[2]=Double.NEGATIVE_INFINITY;prev[4]=Double.NEGATIVE_INFINITY
            val back=mutableListOf<IntArray>()
            for (row in emissions.drop(1)) {
                val pointers=IntArray(5)
                val next=DoubleArray(5)
                for (k in 0..4) {
                    val allowed=if (k==2 || k==4) listOf(k-1,k) else (0..4).toList()
                    val best=allowed.maxByOrNull { prev[it] }!!
                    pointers[k]=best;next[k]=prev[best]+row[k]
                }
                back.add(pointers);prev=next
            }
            var label=prev.indices.maxByOrNull { prev[it] }!!
            val path=mutableListOf(label)
            for (p in back.asReversed()) { label=p[label];path.add(label) }
            path.reverse()
            var active=false
            words.zip(path).forEach { (g,k) ->
                if (k==0) active=false else {
                    val r=if (k<=2) "LOCATION" else "DURATION"
                    val last=spans.lastOrNull()
                    if ((k==2 || k==4) && active && last!=null && last.role==r) {
                        spans[spans.lastIndex]=last.copy(end=g.end,text=text.substring(last.start,g.end))
                    } else spans.add(NluSpan(r,g.start,g.end,text.substring(g.start,g.end)))
                    active=true
                }
            }
        }
        val classified=spans.map { span ->
            if (span.role=="DURATION") span else {
                val pieces=offsets.indices.filter { (offsets[it].first<offsets[it].second) &&
                    offsets[it].first<span.end && offsets[it].second>span.start }
                val best=roles.indices.maxByOrNull { r -> pieces.map { role[it][r].toDouble() }.average() }!!
                span.copy(role=roles[best])
            }
        }
        val selected=tags.filterIndexed { i,_ -> tag[i]>=0 }.toMutableSet()
        for ((i,g) in groups.withIndex()) {
            val best=g.maxByOrNull { tag[tags.indexOf(it)] }!!
            selected.removeAll(g.toSet())
            if (i==0 || tag[tags.indexOf(best)]>=0) selected.add(best)
        }
        val confidence=1.0/(1.0+exp(-groups[0].maxOf { tag[tags.indexOf(it)].toDouble().coerceIn(-50.0,50.0) }))
        return if ("NO_ACTION" in selected) NluPrediction(setOf("NO_ACTION"),emptyList(),confidence)
        else NluPrediction(selected,classified,confidence)
    }
}
