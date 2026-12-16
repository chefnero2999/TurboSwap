package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2PerformanceSamplerTest {
    @Test fun samplesAtIntervalsAndAggregatesWithoutKeepingHistory() {
        var now = 100L; var calls = 0
        val readings = listOf(V2PerformanceSampler.Sample(1000, 5000, 1), V2PerformanceSampler.Sample(1500, 4500, 3),
            V2PerformanceSampler.Sample(1200, 4800, 2))
        val s = V2PerformanceSampler({ now }, { readings[calls++] }, 2000)
        s.sample(); now = 2099; s.sample(); assertEquals(1, calls)
        now = 2100; s.sample(); now = 2200; s.sample(force = true)
        assertEquals(3, calls)
        assertEquals(mapOf("samples" to 3L, "failures" to 0L, "maxProcessPssKiB" to 1500L,
            "minSystemAvailableKiB" to 4500L, "maxThermalStatus" to 3L), s.summary())
    }
    @Test fun failuresAndPartialSamplesDoNotAbortJob() {
        var now = 0L; var calls = 0
        val s = V2PerformanceSampler({ now }, {
            calls++; when(calls) {
                1 -> throw IllegalStateException("not available")
                2 -> V2PerformanceSampler.Sample(-1, -1, 99)
                else -> V2PerformanceSampler.Sample(null, 200, null)
            }
        }, 10)
        s.sample(); now = 10; s.sample(); now = 20; s.sample()
        assertEquals(mapOf("samples" to 1L, "failures" to 2L, "minSystemAvailableKiB" to 200L), s.summary())
    }
    @Test fun nonMonotonicClockResumesSafelyAndInvalidClockIsCounted() {
        var now = 100L; var calls = 0
        val s = V2PerformanceSampler({ now }, { calls++; V2PerformanceSampler.Sample(1, 2, 0) }, 10)
        s.sample(); now = 90; s.sample(); now = -1; s.sample(); now = 95; s.sample()
        assertEquals(2, calls); assertEquals(1L, s.summary()["failures"])
        now = 100; s.sample(); assertEquals(3, calls)
    }
    @Test fun reportSanitizationKeepsOnlyAggregateMetricsAndExplicitLimitations() {
        val report = V2RenderReport.completed("0.21.0+47", "11111111-2222-3333-4444-555555555555", 1280, 720, 0,
            1000, false, 1, false, false, 2, false, false, 0, 0, false, 1, emptyMap(),
            statusOverride = "Failed: stage unknown; counters are partial", performance = mapOf("samples" to 1, "failures" to 0,
                "maxProcessPssKiB" to 300_000, "minSystemAvailableKiB" to 800_000, "maxThermalStatus" to 2,
                "secret" to 42))
        val safe = V2ReportHistoryPolicy.sanitize(report)
        assertEquals(report, safe)
        val data = safe["v2Report"] as Map<*, *>
        assertEquals(300_000L, data["Maximum sampled app-process PSS (KiB)"])
        assertFalse(data.toString().contains("secret"))
        assertTrue(data["Memory sampling note"].toString().contains("not a true peak"))
    }
}
