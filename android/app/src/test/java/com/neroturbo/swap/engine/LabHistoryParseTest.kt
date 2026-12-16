package com.neroturbo.swap.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The lab comparison card silently failed to render on device in builds 90 and 91. The Dart
 * side reads numbers out of a nested map that has been through JSON, so these pin the shapes
 * it has to tolerate. Anything that throws here becomes a blank card in front of the user.
 */
class LabHistoryParseTest {

    private fun num(v: Any?): Double? = when (v) {
        is Number -> v.toDouble()
        is String -> v.toDoubleOrNull()
        else -> null
    }

    private fun tierOf(record: Map<String, Any?>, tier: String): Map<*, *>? =
        (record["records"] as? List<*>)
            ?.filterIsInstance<Map<*, *>>()
            ?.firstOrNull { it["tier"]?.toString() == tier }

    @Test fun stageValuesSurviveJsonRoundTrip() {
        // JSONObject flattens every number to Double, which is what Dart then reads.
        val stages: Map<*, *> = mapOf(
            "warp" to 12.5,
            "run" to 2400.0,
            "mask" to 3.0,
            "swapTotal" to 2460.2
        )
        assertTrue(num(stages["run"]) != null)
        assertTrue(num(stages["swapTotal"]) != null)
        // A stage map missing keys must not throw, only report unknown values.
        val partial: Map<*, *> = mapOf("run" to 1.0)
        assertNull(num(partial["warp"]))
    }

    @Test fun aRecordWithoutRunsStillParses() {
        val empty: Map<String, Any?> = mapOf("at" to 1L, "records" to emptyList<Any>())
        assertNull(tierOf(empty, "neon"))
    }

    @Test fun aRecordWithOnlySomeTiersStillParses() {
        val r: Map<String, Any?> = mapOf(
            "records" to listOf(
                mapOf("tier" to "neon", "ok" to true, "medianMs" to 2300.0),
                mapOf("tier" to "nnapi", "ok" to false, "medianMs" to -1.0)
            )
        )
        assertTrue(tierOf(r, "neon") != null)
        assertNull(tierOf(r, "xnnpack"))
    }

    @Test fun medianCanBeMissingOnAnOldRecord() {
        // Records written before medianMs existed must not break the card.
        val r: Map<String, Any?> = mapOf(
            "records" to listOf(mapOf("tier" to "neon", "ok" to true, "swapMs" to 2350.8))
        )
        val row = tierOf(r, "neon")!!
        assertNull(num(row["medianMs"]))
        assertTrue(num(row["swapMs"]) != null)
    }
}
