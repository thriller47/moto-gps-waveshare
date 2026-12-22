package com.motogps.android.map.next

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/** Debug only. Pin both files and lengths during rotation, compress outside the writer lock. */
internal object Mn09Archive {
    private const val LIMIT = 4L * 1024 * 1024
    private val names = listOf("mn09.jsonl", "mn09.previous.jsonl")

    fun append(root: File, zip: ZipOutputStream, lock: Any): String {
        val notes = StringBuilder()
        val inputs = mutableListOf<Triple<String, RandomAccessFile, Int>>()
        try {
            synchronized(lock) {
                for (name in names) {
                    val file = File(root, name)
                    try {
                        if (!file.isFile || file.canonicalFile != file.absoluteFile) continue
                        val handle = RandomAccessFile(file, "r")
                        try {
                            val size = handle.length()
                            if (size in 1L..LIMIT) inputs.add(Triple(name,handle,size.toInt()))
                            else {
                                handle.close()
                                notes.append("MN09 $name escluso per dimensione.\n")
                            }
                        } catch (e: Exception) {
                            runCatching { handle.close() }
                            throw e
                        }
                    } catch (_: Exception) { notes.append("MN09 $name non accessibile.\n") }
                }
            }
            for ((name,handle,size) in inputs) {
                val bytes = ByteArray(size)
                try { handle.readFully(bytes) } catch (_: Exception) {
                    notes.append("MN09 $name non leggibile.\n")
                    continue
                }
                // Every committed row ends in LF. Ignore a torn suffix after a crash.
                val end = bytes.indexOfLast { it == 10.toByte() } + 1
                if (end < size) notes.append("MN09 $name coda incompleta omessa.\n")
                if (end == 0) continue
                zip.putNextEntry(ZipEntry("mn09/$name"))
                zip.write(bytes,0,end)
                zip.closeEntry()
                notes.append("mn09/$name incluso. Verificare started_ms, anche per sessioni precedenti.\n")
            }
        } finally {
            inputs.forEach { runCatching { it.second.close() } }
        }
        return notes.toString()
    }
}

/** Per-request state. A timeout may leave JNI running, so never inspect its mutable buffers. */
internal class Mn09ReadTrace {
    @Volatile var phase = "queue"
    var keys: Set<MnSegmentKey>? = null
    var vertices: Int? = null
    var anomalies: Int? = null

    fun failure(cause: Throwable): JSONObject {
        val frames = cause.stackTrace.take(32)
        // No exception messages, coordinate values, paths or arbitrary payloads.
        val out = JSONObject().put("error",cause.javaClass.simpleName).put("phase",phase)
            .put("stack",frames.joinToString("\n") { it.toString().take(240) })
            .put("origin",frames.firstOrNull { it.className.startsWith("com.motogps.") }?.toString()
                ?: frames.firstOrNull()?.toString() ?: "unknown")
            .put("key_limit",MN07D_MAX_KEYS)
        keys?.let { k ->
            out.put("next_keys",k.size).put("segment_endpoints",2L*k.size)
                .put("same_node",k.count { it.a.id == it.b.id })
                .put("same_position",k.count { it.a.x == it.b.x && it.a.y == it.b.y })
        }
        vertices?.let { out.put("vertices",it) }
        anomalies?.let { out.put("invalid_roads",it) }
        return out
    }
}
