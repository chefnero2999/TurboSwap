package com.neroturbo.swap.v2

/** Builds an allowlisted, local-only result report; never accepts a path, URI or exception text. */
internal object V2RenderReport {
    fun completed(build: String, runId: String, width: Int, height: Int, rotation: Int,
                  inputDurationMs: Long, hasAudio: Boolean, sourceCount: Int,
                  lock: Boolean, fastDetector: Boolean, threads: Int,
                  preserveGaps: Boolean, preserveMouth: Boolean, frames: Int, swapped: Int,
                  trackingLost: Boolean, elapsedMs: Long, timings: Map<String, Long>,
                  partial: Boolean = false, outputDurationMs: Long? = null,
                  previewEnabled: Boolean = false, previewUpdates: Int = 0, previewWorkMs: Long = 0,
                  statusOverride: String? = null, inputCodec: String? = null, inputNominalFps: Double? = null,
                  outputWidth: Int? = null, outputHeight: Int? = null, audioSamples: Int? = null,
                  previewFailures: Int = 0, smallDetectorInput: Boolean = false,
                  detectorCounts: Map<String, Long> = emptyMap(), wideTargetMouth: Boolean = false, allowReacquire: Boolean = false, testClip: Boolean = false,
                  releaseVideoPreparation: Boolean = false, protectForeground: Boolean = false,
                  smoothLandmarks: Boolean = false, recoverPartialLandmarks: Boolean = false,
                  performance: Map<String, Long>? = null): Map<String, Any> {
        require(frames >= 0 && swapped in 0..frames && sourceCount >= 0)
        val data = linkedMapOf<String, Any>(
            "Report schema" to 1,
            "Run ID" to runId,
            "App version" to build,
            "Status" to (statusOverride ?: if (testClip) "Short test clip completed" else if (partial) "Partial: stopped by user" else "Completed"),
            "Estimated output duration (ms)" to (outputDurationMs ?: "Not recorded"),
            "Source photos" to sourceCount,
            "Source handling" to "Photos decoded, aligned and processed sequentially; aligned tensors cleared between sources; images over 12 megapixels downsampled for video preparation; encoded file limit 24 MiB",
            "Input size (before rotation)" to "${width}x${height}",
            "Input rotation (degrees)" to rotation,
            "Input duration (ms)" to inputDurationMs,
            "Input video codec" to (inputCodec ?: "Unknown"),
            "Input nominal FPS" to (inputNominalFps ?: "Unknown"),
            "Output video codec" to if (statusOverride == null) "AVC/H.264" else "Unknown: no finished output",
            "Output size" to if (outputWidth != null && outputHeight != null) "${outputWidth}x${outputHeight}" else "Unknown",
            "Input audio track present" to hasAudio,
            "Audio handling" to if (statusOverride != null) "Unknown: no finished output" else if (hasAudio) "Original audio remuxed; playback and sync not independently verified" else "No input audio track",
            "Audio samples written" to (audioSamples ?: "Unknown"),
            "Detector" to if (fastDetector) "Fast" else "Accurate",
            "Detector input" to if (smallDetectorInput) "Experimental: longest side at most 640 pixels" else "Full decoded frame",
            "First-face lock" to lock,
            "Landmark smoothing (experimental)" to smoothLandmarks,
            "Partial landmark recovery (experimental)" to (recoverPartialLandmarks && !lock),
            "Lock behavior" to if (!lock) "Largest face selected independently per frame" else if (allowReacquire) "Experimental geometry-only reacquisition; may switch people" else "Geometry-only; permanent loss does not reacquire",
            "Model CPU threads" to threads,
            "Model execution backend" to "ONNX Runtime CPU",
            "Release source sessions (experimental)" to releaseVideoPreparation,
            "Foreground protection requested (experimental)" to protectForeground,
            "Preserve mask gaps (experimental)" to preserveGaps,
            "Keep target mouth (experimental)" to preserveMouth,
            "Wider target mouth area (experimental)" to (preserveMouth && wideTargetMouth),
            "Live preview enabled" to previewEnabled,
            "Preview updates" to previewUpdates,
            "Preview generation errors" to previewFailures,
            "Preview thumbnail work (ms)" to previewWorkMs,
            "Frames processed" to frames,
            "Frames swapped" to swapped,
            "Frames unchanged" to (frames - swapped),
            "Swap coverage (%)" to if (frames > 0) swapped * 100.0 / frames else 0.0,
            "Face lock lost at completion" to trackingLost,
            "Render elapsed (ms)" to elapsedMs,
            "Processed FPS" to if (elapsedMs > 0) frames * 1000.0 / elapsedMs else 0.0,
            "Save time (ms)" to "Not recorded in this report",
            "Timing note" to "Detector subtimings are inside detection; alignment/model/blend and any research protection stages are inside processing; blend subtimings are inside blend; conversion/codec wait/frame clear are inside decode/other. Do not add nested values."
        )
        if (performance != null) {
            data["Memory sampling note"] = "Periodic snapshots only; not a true peak, reservation, GPU allocation or whole-device memory budget. Sampling adds overhead."
            val metrics = linkedMapOf("samples" to "Memory samples", "failures" to "Memory sampling failures",
                "maxProcessPssKiB" to "Maximum sampled app-process PSS (KiB)",
                "minSystemAvailableKiB" to "Minimum sampled system available (KiB)",
                "maxThermalStatus" to "Maximum sampled thermal status (0–6)")
            for ((key, label) in metrics) performance[key]?.takeIf { it >= 0 && (key != "maxThermalStatus" || it <= 6) }?.let { data[label] = it }
        }
        val countLabels = linkedMapOf(
            "callsCompleted" to "Detector calls completed", "noFace" to "  No face detected",
            "missingLandmarks" to "  Face found but required landmarks missing",
            "invalidGeometry" to "  Face found but geometry invalid",
            "usableFace" to "  At least one usable face",
            "recoveredPartial" to "  Missing-landmark calls recovered (subset)",
            "trackerReject" to "Tracker rejected usable candidates",
            "lockLostSkip" to "Detection skipped after permanent lock loss",
            "ambiguousSkip" to "Face visible but tracker could not choose between candidates",
            "framesWithFace" to "Frames encoded with a face present",
            "framesSwapped" to "Frames that actually received a swap"
        )
        if (detectorCounts.isNotEmpty()) {
            data["Detection counts note"] = "Counts are completed detector calls, not necessarily encoded frames. Tracker rejection and lock-loss skips are separate."
            for ((key, label) in countLabels) detectorCounts[key]?.takeIf { it >= 0 }?.let { data[label] = it }
        }
        val keys = linkedMapOf(
            "setup" to "Setup (ms)", "detect" to "Detection (ms)",
            "detectBitmap" to "  Detector bitmap creation (ms)", "detectMlWait" to "  ML Kit call and wait (ms)",
            "detectExtraction" to "  Detector result extraction (ms)",
            "process" to "Processing (ms)", "alignment" to "  Alignment (ms)",
            "inference" to "  Model inference (ms)", "composite" to "  Blending (ms)",
            "protectionPrepare" to "  Research protection preprocessing (ms)",
            "protectionInference" to "  Research protection inference (ms)",
            "protectionPost" to "  Research protection postprocessing (ms)",
            "blendRgb" to "    Blend RGB preparation (ms)", "blendMask" to "    Blend mask preparation (ms)",
            "blendCopy" to "    Blend bounds and copy (ms)", "blendWarp" to "    Blend warp and pixel mixing (ms)",
            "decodeOther" to "Decode/other (ms)", "yuvConversion" to "  Pixel conversion (ms)",
            "codecWait" to "  Codec wait (ms)", "frameClear" to "  Frame clearing (ms)",
            "encode" to "Encoding (ms)", "finish" to "Finish/audio (ms)"
        )
        for ((key, label) in keys) timings[key]?.let { data[label] = it }
        return mapOf("kind" to "video", "v2Report" to data)
    }
}
