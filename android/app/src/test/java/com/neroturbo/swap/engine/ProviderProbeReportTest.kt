package com.neroturbo.swap.engine

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The probe exists so a failing backend reports a reason. These pin the report shape the lab
 * reads, including the case where the runtime gives no message at all.
 */
class ProviderProbeReportTest {

    private fun describe(r: Map<String, Any?>): String {
        val t = r["tier"]?.toString() ?: "?"
        return if (r["ok"] == true) {
            "$t: opened in ${(r["openMs"] as? Number)?.toInt() ?: 0} ms"
        } else {
            "$t: FAILED — ${r["error"]?.toString() ?: "no reason given"}"
        }
    }

    @Test fun openedProviderReportsItsOpenTime() {
        val s = describe(mapOf("tier" to "xnnpack", "ok" to true, "openMs" to 421.0))
        assertTrue(s.contains("xnnpack"))
        assertTrue(s.contains("opened in 421 ms"))
    }

    @Test fun failedProviderReportsTheRuntimeMessage() {
        val s = describe(mapOf(
            "tier" to "nnapi", "ok" to false,
            "error" to "OrtException: NNAPI feature level too low"
        ))
        assertTrue(s.contains("FAILED"))
        assertTrue(s.contains("feature level too low"))
    }

    @Test fun aFailureWithoutAMessageStillSaysItFailed() {
        val s = describe(mapOf("tier" to "xnnpack", "ok" to false))
        assertTrue(s.contains("FAILED"))
        assertTrue(s.contains("no reason given"))
    }

    @Test fun openMsMayBeMissingWithoutBreakingTheRow() {
        val s = describe(mapOf("tier" to "neon", "ok" to true))
        assertTrue(s.contains("opened in 0 ms"))
    }
}
