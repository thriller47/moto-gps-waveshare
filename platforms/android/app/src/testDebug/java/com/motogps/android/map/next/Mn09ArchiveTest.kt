package com.motogps.android.map.next

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Test

class Mn09ArchiveTest {
    private fun snapshot(root: File): Map<String, String> {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { Mn09Archive.append(root,it,Any()) }
        return ZipInputStream(bytes.toByteArray().inputStream()).use { input ->
            buildMap {
                while (true) {
                    val entry = input.nextEntry ?: break
                    put(entry.name, input.readBytes().toString(Charsets.UTF_8))
                }
            }
        }
    }

    @Test fun onlyTwoNamedLogsAndOnlyFinishedRows() {
        val dir = Files.createTempDirectory("mn09-archive").toFile()
        try {
            check(snapshot(dir).isEmpty())
            File(dir,"unrelated.jsonl").writeText("{}\n")
            File(dir,"mn09.previous.jsonl").writeText("42\n")
            check(snapshot(dir)==mapOf("mn09/mn09.previous.jsonl" to "42\n"))
            val current = File(dir,"mn09.jsonl")
            current.writeText("{}\n{")
            check(snapshot(dir)==mapOf("mn09/mn09.previous.jsonl" to "42\n","mn09/mn09.jsonl" to "{}\n"))
            check(current.readText()=="{}\n{")
        } finally { dir.deleteRecursively() }
    }

    @Test fun unusablePreviousSessionDoesNotBlockCurrent() {
        val dir = Files.createTempDirectory("mn09-limit").toFile()
        try {
            File(dir,"mn09.jsonl").writeText("{}\n")
            val previous = File(dir,"mn09.previous.jsonl")
            val expected = mapOf("mn09/mn09.jsonl" to "{}\n")
            previous.writeText("{")
            check(snapshot(dir)==expected)
            RandomAccessFile(previous,"rw").use { it.setLength(5L*1024*1024) }
            check(snapshot(dir)==expected)
        } finally { dir.deleteRecursively() }
    }
}
