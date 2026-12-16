package com.neroturbo.swap.engine

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The self-test is only useful if it states a conclusion. These pin the wording so a future
 * refactor cannot quietly turn it back into a dump of numbers, which is what the old
 * "three providers, 4.6% apart" device test was.
 */
class ProviderBenchmarkSummaryTest {

    private fun row(tier: String, ok: Boolean, ms: Double) =
        mapOf<String, Any>("tier" to tier, "ok" to ok, "swapMs" to ms)

    @Test fun flagsProviderIndistinguishableFromCpuAsFallback() {
        val out = NeuralFaceEngine.summarizeBenchmark(
            listOf(row("neon", true, 100.0), row("nnapi", true, 101.5), row("xnnpack", true, 99.0))
        )
        assertTrue("NNAPI should be called out", out.contains("likely a CPU fallback"))
    }

    @Test fun recognisesAGenuinelyFasterProvider() {
        // XNNPACK is given a real, distinct time here: at exactly CPU speed it IS reported as
        // a fallback, which the first test already covers, so asserting its absence would be
        // asserting that a genuinely fallen-back provider goes unmentioned.
        val out = NeuralFaceEngine.summarizeBenchmark(
            listOf(row("neon", true, 100.0), row("nnapi", true, 55.0), row("xnnpack", true, 88.0))
        )
        assertTrue(out, out.contains("NNAPI 55.0 ms, 45% faster than CPU"))
        assertTrue(out, !out.contains("NNAPI 55.0 ms, no better"))
    }

    @Test fun recognisesASlowerProvider() {
        val out = NeuralFaceEngine.summarizeBenchmark(
            listOf(row("neon", true, 100.0), row("xnnpack", true, 160.0))
        )
        assertTrue(out, out.contains("60% slower than CPU"))
    }

    @Test fun reportsAProviderThatDidNotRun() {
        val out = NeuralFaceEngine.summarizeBenchmark(
            listOf(row("neon", true, 100.0), row("nnapi", false, 0.0))
        )
        assertTrue(out, out.contains("NNAPI did not run"))
    }

    @Test fun neverThrowsOnEmptyInput() {
        assertTrue(NeuralFaceEngine.summarizeBenchmark(emptyList()).isNotEmpty())
    }
    // Build 122. The default swapper was never timed, so its stage map was all zeros and the
    // summary said "the model is not the bottleneck". Zero timers must never produce a verdict.
    @Test fun zeroStageTimersAreReportedAsUnavailableNotAsACheapModel() {
        val rows = listOf(
            mapOf<String, Any>(
                "tier" to "neon", "ok" to true, "swapMs" to 2400.0, "medianMs" to 2400.0,
                "stages" to mapOf<String, Any>(
                    "warp" to 0.0, "run" to 0.0, "mask" to 0.0, "swapTotal" to 2419.0,
                ),
            ),
        )
        val out = NeuralFaceEngine.summarizeBenchmark(rows)
        assertTrue(out, out.contains("stage split unavailable"))
        assertTrue(out, !out.contains("not the bottleneck"))
    }

    @Test fun measuredStageTimersGiveAVerdictFromTheRun() {
        val rows = listOf(
            mapOf<String, Any>(
                "tier" to "neon", "ok" to true, "swapMs" to 2400.0, "medianMs" to 2400.0,
                "stages" to mapOf<String, Any>(
                    "warp" to 20.0, "run" to 2200.0, "mask" to 30.0, "swapTotal" to 2420.0,
                ),
            ),
        )
        val out = NeuralFaceEngine.summarizeBenchmark(rows)
        assertTrue(out, out.contains("swapper 2200 ms"))
        assertTrue(out, out.contains("the model is the bottleneck"))
    }
}
