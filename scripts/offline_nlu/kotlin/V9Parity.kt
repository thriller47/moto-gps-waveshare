package com.motogps.android.ai

import java.io.File

/** Fixture rows contain labels, offsets, logits, and Python's expected path. */
fun main(args: Array<String>) {
    require(args.size == 1)
    var count = 0
    File(args.single()).forEachLine { line ->
        val fields = line.split('\t')
        require(fields.size == 4)
        val labels = fields[0].split(',')
        val offsets = fields[1].split(';').map { token ->
            val p = token.split(':').map(String::toInt)
            require(p.size == 2)
            p[0] to p[1]
        }
        val logits = fields[2].split(';').map { it.split(',').map(String::toDouble).toDoubleArray() }.toTypedArray()
        check(V9Bio.decode(logits, offsets, labels) == fields[3].split(',')) { "Python/Kotlin mismatch at fixture ${count + 1}" }
        count++
    }
    check(count > 0)
    println("Python/Kotlin BIO parity: $count/$count")
}
