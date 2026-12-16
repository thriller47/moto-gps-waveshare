package com.motogps.android.ai

/** Same summed-logit BIO path and first-index tie breaking as v9_bio.py. */
internal object V9Bio {
    fun decode(logits: Array<DoubleArray>, offsets: List<Pair<Int, Int>>, labels: List<String>): List<String> {
        require(logits.size == offsets.size && labels.firstOrNull() == "O" && labels.distinct().size == labels.size)
        val n = labels.size
        val begin = IntArray(n) { -1 }
        labels.forEachIndexed { j, label ->
            if (label != "O" && !(label.startsWith("B-") && label.length > 2)) {
                require(label.startsWith("I-"))
                begin[j] = labels.indexOf("B-" + label.substring(2))
                require(begin[j] >= 0)
            }
        }
        fun best(scores: DoubleArray): Int = scores.indices.maxByOrNull { scores[it] }!!
        var scores = DoubleArray(n) { if (it == 0) 0.0 else Double.NEGATIVE_INFINITY }
        val parents = Array(logits.size) { IntArray(n) }
        var previousEnd: Int? = null
        for (t in logits.indices) {
            val row = logits[t]
            val (a, b) = offsets[t]
            require(row.size == n && row.all { it.isFinite() } && a >= 0 && b >= a)
            val global = best(scores)
            val next = DoubleArray(n) { Double.NEGATIVE_INFINITY }
            for (j in 0 until n) {
                parents[t][j] = global
                if (a == b && j != 0) continue
                val k = begin[j]
                if (k >= 0 && (previousEnd == null || a < previousEnd)) continue
                val parent = if (k < 0) global else if (scores[k] >= scores[j]) k else j
                next[j] = scores[parent] + row[j]
                parents[t][j] = parent
            }
            scores = next
            previousEnd = if (a < b) b else null
        }
        var state = best(scores)
        val path = MutableList(logits.size) { "O" }
        for (t in logits.indices.reversed()) {
            path[t] = labels[state]
            state = parents[t][state]
        }
        return path
    }
}
