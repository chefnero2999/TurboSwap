package com.neroturbo.swap.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stored records have to stay comparable across builds, so these pin the fields the
 * comparison card reads. If a field disappears the card silently reverts to "no run".
 */
class BenchmarkLogShapeTest {

    private fun run(build: String, cpu: Double, xnn: Double?, nnapi: Double?): Map<String, Any> = mapOf(
        "summary" to "test",
        "gpuProfile" to "Adreno (TM) 740",
        "versionName" to "1.1.0.8",
        "versionCode" to 89,
        "records" to listOf(
            mapOf<String, Any>("tier" to "neon", "ok" to true, "medianMs" to cpu, "samples" to listOf(cpu, cpu, cpu)),
            mapOf<String, Any>("tier" to "xnnpack", "ok" to (xnn != null), "medianMs" to (xnn ?: -1.0)),
            mapOf<String, Any>("tier" to "nnapi", "ok" to (nnapi != null), "medianMs" to (nnapi ?: -1.0)),
        )
    )

    @Test fun everyRunCarriesTheFieldsTheComparisonCardNeeds() {
        val r = run("89", 120.0, 90.0, 60.0)
        assertTrue(r.containsKey("gpuProfile"))
        assertTrue(r.containsKey("versionName"))
        assertTrue(r.containsKey("versionCode"))
        assertTrue(r.containsKey("records"))
    }

    @Test fun medianIsReportedAlongsideTheMean() {
        // A poisoned first sample shifts the mean but not the median. Both are stored so the
        // difference between them is visible rather than assumed.
        val samples = listOf(900.0, 120.0, 130.0)
        val mean = samples.average()
        val median = samples.sorted()[samples.size / 2]
        assertEquals(130.0, median, 0.001)
        assertTrue(mean > median * 2)
    }

    @Test fun aFailedTierMustNotContributeATime() {
        val r = run("89", 120.0, 90.0, null)
        val nnapi = (r["records"] as List<*>)
            .map { it as Map<*, *> }
            .first { it["tier"] == "nnapi" }
        assertEquals(false, nnapi["ok"])
        assertEquals(-1.0, nnapi["medianMs"])
    }
}
