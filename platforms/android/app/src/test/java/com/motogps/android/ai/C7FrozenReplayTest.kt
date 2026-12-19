package com.motogps.android.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/** Regression only: C6/C7 frozen suites + targeted B2 tests, not training or a new holdout. */
class C7FrozenReplayTest {
    private fun rows(name: String): List<JSONObject> =
        requireNotNull(javaClass.getResourceAsStream("/c7/$name.jsonl")) { name }
            .bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.map { JSONObject(it) }.toList()
            }

    private fun canonical(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is JSONObject -> value.keys().asSequence().associateWith { canonical(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { canonical(value.get(it)) }
        else -> value
    }

    private fun replay(name: String, count: Int) {
        val input = rows("benchmark-$name")
        val expected = rows("reference-$name")
        check(input.size == count && expected.size == count)
        input.zip(expected).forEach { (row, old) ->
            val id = row.getString("id")
            val now = C7Parser.parse(row.getString("text"), row.getBoolean("editable"))
            check(id == old.getString("id") && now.status == old.getString("status")) { id }
            check(canonical(now.draft?.let { JSONObject(it) }) == canonical(old.get("draft"))) { "$id draft" }
            val spans = JSONArray(now.querySpans.map { span ->
                JSONObject(mapOf("role" to span.role, "start" to span.start, "end" to span.end, "text" to span.text))
            })
            check(canonical(spans) == canonical(old.get("query_spans"))) { "$id spans" }
        }
    }

    @Test fun frozenC6() = replay("c6", 80)
    @Test fun frozenC7() = replay("c7", 24)
    @Test fun targetedB2() = replay("b2", 24)
}
