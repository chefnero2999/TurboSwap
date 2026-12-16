package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2DetectorCountsTest {
    @Test fun completedCallsArePartitionedWithoutConflatingEncodedFrames() {
        val counts = V2DetectorCounts()
        assertEquals(0L, counts.snapshot()["callsCompleted"])
        counts.record(V2DetectorCounts.Outcome.NO_FACE)
        counts.record(V2DetectorCounts.Outcome.NO_FACE)
        counts.record(V2DetectorCounts.Outcome.MISSING_LANDMARKS)
        counts.recordRecovered()
        counts.record(V2DetectorCounts.Outcome.INVALID_GEOMETRY)
        counts.record(V2DetectorCounts.Outcome.USABLE_FACE)
        val out = counts.snapshot()
        assertEquals(5L, out["callsCompleted"])
        assertEquals(2L, out["noFace"])
        assertEquals(1L, out["missingLandmarks"])
        assertEquals(1L, out["recoveredPartial"])
        assertEquals(1L, out["invalidGeometry"])
        assertEquals(1L, out["usableFace"])
    }
    @Test fun reportSeparatesResearchProtectionStageTimingsAndOmitsThemWhenInactive() {
        fun report(timings: Map<String, Long>): Map<String, Any> {
            val result = V2RenderReport.completed("test", "random", 100, 100, 0, 1000, false, 1,
                false, false, 2, false, false, 5, 3, false, 1000, timings)
            @Suppress("UNCHECKED_CAST") return result["v2Report"] as Map<String, Any>
        }
        val inactive = report(mapOf("process" to 200L))
        assertFalse(inactive.containsKey("  Research protection inference (ms)"))
        val active = report(mapOf("process" to 200L, "protectionPrepare" to 12L,
            "protectionInference" to 78L, "protectionPost" to 5L, "unexpected" to 9L))
        assertEquals(12L, active["  Research protection preprocessing (ms)"])
        assertEquals(78L, active["  Research protection inference (ms)"])
        assertEquals(5L, active["  Research protection postprocessing (ms)"])
        assertFalse(active.containsKey("unexpected"))
        assertTrue(active["Timing note"].toString().contains("inside processing"))
    }

    @Test fun reportUsesAllowlistedCountsNotTimingFields() {
        val report = V2RenderReport.completed("test", "random", 100, 100, 0, 1000, false, 1,
            false, false, 2, false, false, 5, 3, false, 1000, emptyMap(),
            detectorCounts = mapOf("callsCompleted" to 5L, "noFace" to 2L, "usableFace" to 3L,
                "recoveredPartial" to 1L, "trackerReject" to 0L, "lockLostSkip" to 0L, "unexpected-private-key" to 1L),
            recoverPartialLandmarks = true)
        @Suppress("UNCHECKED_CAST") val details = report["v2Report"] as Map<String, Any>
        assertEquals(5L, details["Detector calls completed"])
        assertEquals(2L, details["  No face detected"])
        assertEquals(3L, details["  At least one usable face"])
        assertEquals(1L, details["  Missing-landmark calls recovered (subset)"])
        assertEquals(true, details["Partial landmark recovery (experimental)"])
        assertEquals(2, details["Frames unchanged"])
        assertFalse(details.toString().contains("unexpected-private-key"))
        assertTrue(details["Detection counts note"].toString().contains("not necessarily encoded"))
    }
}
