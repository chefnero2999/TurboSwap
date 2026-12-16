package com.neroturbo.swap.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The three providers were reporting identical times because a tier could silently fall back
 * to a different provider. These tests pin the reporting contract that makes that visible.
 */
class ProviderBenchmarkIsolationTest {

    @Test fun failedTierIsReportedAsNotRunWithItsReason() {
        val rows = listOf(
            mapOf("tier" to "neon", "ok" to true, "swapMs" to 100.0),
            mapOf("tier" to "nnapi", "ok" to false, "error" to "NnapiInitializationFailed: unavailable")
        )
        val summary = NeuralFaceEngine.summarizeBenchmark(rows)
        assertTrue(summary.contains("CPU 100.0 ms"))
        assertTrue(summary.contains("NNAPI did not run"))
        assertTrue(summary.contains("unavailable"))
    }

    @Test fun aTierMarkedSuccessfulButUnopenedIsStillDescribedFromItsOwnRow() {
        // ok=true with a CPU-equal time is the silent-fallback shape. The summary must not
        // upgrade that to a speed claim.
        val rows = listOf(
            mapOf("tier" to "neon", "ok" to true, "swapMs" to 2350.8),
            mapOf("tier" to "xnnpack", "ok" to true, "swapMs" to 2417.6)
        )
        val summary = NeuralFaceEngine.summarizeBenchmark(rows)
        assertTrue(summary.contains("no better than CPU"))
        assertFalse(summary.contains("faster than CPU"))
    }

    @Test fun allThreeTiersAppearWhenAllThreeRan() {
        val rows = listOf(
            mapOf("tier" to "neon", "ok" to true, "swapMs" to 300.0),
            mapOf("tier" to "xnnpack", "ok" to true, "swapMs" to 200.0),
            mapOf("tier" to "nnapi", "ok" to true, "swapMs" to 150.0)
        )
        val summary = NeuralFaceEngine.summarizeBenchmark(rows)
        assertTrue(summary.contains("XNNPACK 200.0 ms"))
        assertTrue(summary.contains("NNAPI 150.0 ms"))
        assertTrue(summary.contains("faster than CPU"))
    }
}
