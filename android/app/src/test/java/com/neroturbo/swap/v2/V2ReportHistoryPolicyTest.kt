package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2ReportHistoryPolicyTest {
    private val uuid = "11111111-2222-3333-4444-555555555555"
    private fun report(): Map<String, Any> = V2RenderReport.completed("0.19.0+35", uuid, 1376, 768, 0, 10000,
        true, 6, false, true, 8, true, true, 260, 233, false, 109674,
        mapOf("setup" to 1L, "detect" to 2L, "detectBitmap" to 3L, "detectMlWait" to 4L,
            "detectExtraction" to 5L, "process" to 6L, "alignment" to 7L, "inference" to 8L, "composite" to 9L,
            "blendRgb" to 10L, "blendMask" to 11L, "blendCopy" to 12L, "blendWarp" to 13L,
            "decodeOther" to 14L, "yuvConversion" to 15L, "codecWait" to 16L, "frameClear" to 17L,
            "encode" to 18L, "finish" to 19L, "protectionPrepare" to 20L, "protectionInference" to 21L, "protectionPost" to 22L),
        statusOverride = "Failed: stage unknown; counters are partial", inputCodec = "video/avc", inputNominalFps = 24.0,
        previewEnabled = true, previewUpdates = 15, previewWorkMs = 10,
        detectorCounts = mapOf("callsCompleted" to 260, "noFace" to 1, "missingLandmarks" to 1,
            "invalidGeometry" to 1, "usableFace" to 257, "trackerReject" to 0, "lockLostSkip" to 0))

    @Test fun keepsCompleteKnownFailureReportWithoutPaths() {
        val report=report()
        val sanitized=V2ReportHistoryPolicy.sanitize(report)
        assertEquals(report,sanitized)
        @Suppress("UNCHECKED_CAST") val details=sanitized["v2Report"] as Map<String,Any>
        assertEquals(260,details["Frames processed"])
        assertFalse(details.toString().contains("content://"))
    }
    @Test fun rejectsIdentityStatusAndScrubsUntrustedFields() {
        @Suppress("UNCHECKED_CAST") val details=(report()["v2Report"] as Map<String,Any>).toMutableMap()
        details["unrecognized path"]="/sdcard/private.mp4"
        details["Input video codec"]="video/private-filename.mp4"
        details["Audio handling"]="error at /sdcard/private.mp4"
        val cleaned=V2ReportHistoryPolicy.sanitize(mapOf("kind" to "video", "v2Report" to details))
        @Suppress("UNCHECKED_CAST") val safe=cleaned["v2Report"] as Map<String,Any>
        assertFalse(safe.toString().contains("private.mp4"));assertEquals("Unknown",safe["Input video codec"])
        assertFalse(safe.containsKey("Audio handling"));assertFalse(safe.containsKey("unrecognized path"))
        details["Status"]="error at /private/path"
        try { V2ReportHistoryPolicy.sanitize(mapOf("kind" to "video", "v2Report" to details));fail("unsafe status accepted") }
        catch (_: IllegalArgumentException) { }
        details["Status"]="Failed: stage unknown; counters are partial";details["Run ID"]="/private/path"
        try { V2ReportHistoryPolicy.sanitize(mapOf("kind" to "video", "v2Report" to details));fail("unsafe identity accepted") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun allCoarseStagesAreAllowedButDoNotAssertRootCause() {
        @Suppress("UNCHECKED_CAST") val original = report()["v2Report"] as Map<String,Any>
        for (stage in V2VideoStage.values()) for (memory in listOf(false,true)) {
            val status=stage.failureStatus(memory)
            val changed=original.toMutableMap().also { it["Status"]=status }
            val cleaned=V2ReportHistoryPolicy.sanitize(mapOf("kind" to "video", "v2Report" to changed))
            @Suppress("UNCHECKED_CAST") val data=cleaned["v2Report"] as Map<String,Any>
            assertEquals(status,data["Status"])
            assertTrue(status.contains("after reaching"))
            if (!memory) assertTrue(status.contains("cause unknown"))
        }
    }
    @Test fun saveFailureKeepsKnownOutputMetadataButNotUntrustedMetadata() {
        val result=V2ReportHistoryPolicy.saveFailure(report())
        @Suppress("UNCHECKED_CAST") val data=result["v2Report"] as Map<String,Any>
        assertEquals(V2ReportHistoryPolicy.SAVE_FAILED,data["Status"])
        assertEquals("video/avc",data["Input video codec"])
        val interrupted=V2ReportHistoryPolicy.saveInterrupted(report())
        @Suppress("UNCHECKED_CAST") val interruptedData=interrupted["v2Report"] as Map<String,Any>
        assertEquals(V2ReportHistoryPolicy.SAVE_INTERRUPTED,interruptedData["Status"])
        assertFalse(interruptedData["Status"].toString().contains("discarded"))
        assertEquals(260,interruptedData["Frames processed"])
    }
}
