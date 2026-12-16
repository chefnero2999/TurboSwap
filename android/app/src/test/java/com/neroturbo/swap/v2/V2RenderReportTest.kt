package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2RenderReportTest {
    @Test fun completedReportIncludesCoverageSettingsAndNestedTimingWithoutPrivateInputs() {
        val report = V2RenderReport.completed("0.18.9", "random-run-id", 1920, 1080, 90, 5000, true,
            2, true, false, 4, true, false, 100, 80, true, 20_000,
            mapOf("detect" to 9000, "process" to 6000, "composite" to 4000, "yuvConversion" to 3000))
        @Suppress("UNCHECKED_CAST") val details = report["v2Report"] as Map<String, Any>
        assertEquals(20, details["Frames unchanged"])
        assertEquals(80.0, details["Swap coverage (%)"])
        assertEquals(5.0, details["Processed FPS"])
        assertEquals(4000L, details["  Blending (ms)"])
        assertEquals(true, details["First-face lock"])
        assertTrue(details["Timing note"].toString().contains("inside processing"))
        assertFalse(report.toString().contains("content://"))
        assertFalse(report.toString().contains("/storage/"))
    }
    @Test fun failureReportNeverClaimsAudioWasRemuxed() {
        val report = V2RenderReport.completed("test", "local-id", 100, 200, 0, 1000, true, 1,
            false, false, 2, false, false, 5, 4, false, 1000, emptyMap(),
            statusOverride = "Failed: stage unknown; counters are partial")
        @Suppress("UNCHECKED_CAST") val details = report["v2Report"] as Map<String, Any>
        assertEquals("Unknown: no finished output", details["Audio handling"])
        assertEquals("Unknown: no finished output", details["Output video codec"])
        assertEquals(1, details["Frames unchanged"])
    }
    @Test fun reportsMoreThanFourSourcesAndActualPreparationPolicy() {
        val report = V2RenderReport.completed("test", "id", 100, 200, 0, 1000, false, 6,
            false, false, 8, false, false, 2, 2, false, 1000, emptyMap(), smallDetectorInput = true)
        @Suppress("UNCHECKED_CAST") val details = report["v2Report"] as Map<String, Any>
        assertEquals(6, details["Source photos"])
        assertEquals(8, details["Model CPU threads"])
        assertTrue(
            "report must name the actual ceiling, not a stale one",
            details["Detector input"].toString().contains(V2DetectorScale.maxExperimentalSide.toString())
        )
        assertTrue(details["Source handling"].toString().contains("downsampled"))
    }
    @Test fun smoothingWithoutLockIsReportedAccurately() {
        val report = V2RenderReport.completed("test", "id", 100, 200, 0, 1000, false, 1,
            false, false, 4, false, false, 2, 2, false, 1000, emptyMap(), smoothLandmarks = true)
        @Suppress("UNCHECKED_CAST") val details = report["v2Report"] as Map<String, Any>
        assertEquals(false, details["First-face lock"])
        assertEquals(true, details["Landmark smoothing (experimental)"])
    }
    @Test fun badCountsRejected() {
        try {
            V2RenderReport.completed("x", "x", 10, 10, 0, 0, false, 1,
                false, false, 2, false, false, 1, 2, false, 1, emptyMap())
            fail("accepted more swapped than processed")
        } catch (_: IllegalArgumentException) { }
    }
}
