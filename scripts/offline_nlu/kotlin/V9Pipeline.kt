package com.motogps.android.ai

import java.io.File
import java.util.Base64

private fun un64(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)
private fun csv(s: String) = if (s.isEmpty()) emptyList() else s.split(',')
private fun slots(s: String, text: String) = if (s.isEmpty()) emptyList() else s.split(';').map {
    val a = it.split(':'); require(a.size == 3)
    val start = a[1].toInt(); val end = a[2].toInt()
    V9Slot(a[0], start, end, text.substring(start, end))
}
private fun decision(d: V9Decision) = listOf(d.disposition.name, d.reason, d.pendingIndex?.toString().orEmpty(),
    d.quantities.toSortedMap().entries.joinToString(",") { "${it.key}:${it.value}" }, d.preferences.sorted().joinToString(","))

fun main(args: Array<String>) {
    val flags = args.drop(1)
    val detailed = "--effective" in flags
    val policy = if ("--v9f1" in flags) V9Guard::checkF1 else V9Guard::check
    require(args.isNotEmpty() && flags.all { it == "--effective" || it == "--v9f1" })
    File(args[0]).forEachLine { line ->
        val f = line.split('\t'); require(f.size == 17)
        val text = un64(f[1]); val labels = csv(f[2])
        val offsets = f[3].split(';').map { val a = it.split(':'); a[0].toInt() to a[1].toInt() }
        val logits = f[4].split(';').map { csv(it).map(String::toDouble).toDoubleArray() }.toTypedArray()
        val path = V9Bio.decode(logits, offsets, labels)
        check(path == csv(f[5])) { "BIO mismatch: ${f[0]}" }
        val actual = mutableListOf<V9Slot>()
        path.zip(offsets).forEach { (label, offset) ->
            val (a,b) = offset
            if (a < b && label != "O") {
                val role = label.substring(2)
                if (label.startsWith("I-")) {
                    val old = actual.removeAt(actual.lastIndex)
                    check(old.role == role && old.end <= a)
                    actual.add(V9Slot(role, old.start, b, text.substring(old.start,b)))
                } else actual.add(V9Slot(role,a,b,text.substring(a,b)))
            }
        }
        check(actual == slots(f[8],text)) { "Span mismatch: ${f[0]}" }
        if (f[9] == "-") println(f[0]) else {
            val state = V9RouteState(f[9] == "1", csv(f[12]).map(::un64), f[10].toInt(), f[11].takeIf { it.isNotEmpty() }?.let(::un64))
            val predicted = policy(V9Input(text,f[6],actual,csv(f[7]).toSet()),state)
            val oracle = policy(V9Input(text,f[13],slots(f[15],text),csv(f[14]).toSet()),state)
            val extra = if (detailed) listOf(predicted, oracle).map { d ->
                d.effectiveSlots.joinToString(";") { "${it.role}:${it.start}:${it.end}" }
            } else emptyList()
            println((listOf(f[0]) + decision(predicted) + decision(oracle) + extra).joinToString("\t"))
        }
    }
}
