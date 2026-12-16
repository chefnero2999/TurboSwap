package com.neroturbo.swap.v2

/** Allowlist boundary for persisted failure reports. Media paths and exception text are never accepted. */
internal object V2ReportHistoryPolicy {
    const val SAVE_FAILED = "Rendered; App Gallery save not confirmed; check Gallery before retrying"
    const val SAVE_INTERRUPTED = "Interrupted during App Gallery save; check Gallery before retrying"
    private val statuses = setOf("Cancelled and discarded; counters are partial",
        "Failed: memory; stage unknown; counters are partial",
        "Failed: a source photo exceeds the 12-megapixel per-photo limit",
        "Failed: no audio samples overlap rendered frames", "Failed: stage unknown; counters are partial", SAVE_FAILED, SAVE_INTERRUPTED) +
        V2VideoStage.values().flatMap { listOf(it.failureStatus(memory = false), it.failureStatus(memory = true)) }
    private val fields = setOf(
        "Report schema", "Run ID", "App version", "Status", "Estimated output duration (ms)",
        "Source photos", "Source handling", "Input size (before rotation)", "Input rotation (degrees)",
        "Input duration (ms)", "Input video codec", "Input nominal FPS", "Output video codec", "Output size",
        "Input audio track present", "Audio handling", "Audio samples written", "Detector", "Detector input",
        "First-face lock", "Landmark smoothing (experimental)", "Partial landmark recovery (experimental)", "Lock behavior", "Model CPU threads", "Model execution backend", "Release source sessions (experimental)",
        "Foreground protection requested (experimental)", "Preserve mask gaps (experimental)",
        "Keep target mouth (experimental)", "Wider target mouth area (experimental)", "Live preview enabled", "Preview updates", "Preview generation errors",
        "Preview thumbnail work (ms)", "Frames processed", "Frames swapped", "Frames unchanged", "Swap coverage (%)",
        "Face lock lost at completion", "Render elapsed (ms)", "Processed FPS", "Save time (ms)", "Timing note",
        "Memory sampling note", "Memory samples", "Memory sampling failures", "Maximum sampled app-process PSS (KiB)",
        "Minimum sampled system available (KiB)", "Maximum sampled thermal status (0–6)",
        "Detection counts note", "Detector calls completed", "  No face detected",
        "  Face found but required landmarks missing", "  Face found but geometry invalid",
        "  At least one usable face", "  Missing-landmark calls recovered (subset)", "Tracker rejected usable candidates", "Detection skipped after permanent lock loss",
        "Setup (ms)", "Detection (ms)", "  Detector bitmap creation (ms)", "  ML Kit call and wait (ms)",
        "  Detector result extraction (ms)", "Processing (ms)", "  Alignment (ms)", "  Model inference (ms)",
        "  Blending (ms)", "  Research protection preprocessing (ms)", "  Research protection inference (ms)",
        "  Research protection postprocessing (ms)", "    Blend RGB preparation (ms)", "    Blend mask preparation (ms)",
        "    Blend bounds and copy (ms)", "    Blend warp and pixel mixing (ms)", "Decode/other (ms)",
        "  Pixel conversion (ms)", "  Codec wait (ms)", "  Frame clearing (ms)", "Encoding (ms)", "Finish/audio (ms)",
        "Gallery file copy (ms)"
    )
    // All other text originates in V2RenderReport, not media metadata or exceptions.
    private val fixedText = setOf(
        "Not recorded", "Not recorded in this report", "Unknown", "Unknown: no finished output", "AVC/H.264",
        "Original audio remuxed; playback and sync not independently verified", "No input audio track",
        "Fast", "Accurate", "ONNX Runtime CPU", "Experimental: longest side at most 480 pixels", "Full decoded frame",
        "Geometry-only; permanent loss does not reacquire", "Largest face selected independently per frame",
        "Photos decoded, aligned and processed sequentially; aligned tensors cleared between sources; images over 12 megapixels downsampled for video preparation; encoded file limit 24 MiB",
        "Photos decoded sequentially; images over 12 megapixels downsampled for video preparation; encoded file limit 24 MiB",
        "Detector subtimings are inside detection; alignment/model/blend and any research protection stages are inside processing; blend subtimings are inside blend; conversion/codec wait/frame clear are inside decode/other. Do not add nested values.",
        "Detector subtimings are inside detection; alignment/model/blend are inside processing; blend subtimings are inside blend; conversion/codec wait/frame clear are inside decode/other. Do not add nested values.",
        "Counts are completed detector calls, not necessarily encoded frames. Tracker rejection and lock-loss skips are separate.",
        "Periodic snapshots only; not a true peak, reservation, GPU allocation or whole-device memory budget. Sampling adds overhead."
    )
    private val uuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private val version = Regex("[A-Za-z0-9.+_-]{1,80}")
    // Container metadata is untrusted; unknown MIME strings are not persisted verbatim.
    private val knownCodecs = setOf("video/avc", "video/hevc", "video/av01", "video/3gpp", "video/mp4v-es",
        "video/x-vnd.on2.vp8", "video/x-vnd.on2.vp9", "video/dolby-vision", "video/mpeg2", "video/raw")
    private val dimensions = Regex("[0-9]{1,6}x[0-9]{1,6}")

    /** Produces only fields derived from report data, and strictly vetted strings. */
    fun sanitize(report: Map<String, Any?>): Map<String, Any> {
        require(report["kind"] == "video")
        val details = report["v2Report"] as? Map<*, *> ?: throw IllegalArgumentException("Invalid report")
        val data = linkedMapOf<String, Any>()
        for ((rawKey, value) in details) {
            val key = rawKey as? String ?: continue
            if (key !in fields || value == null) continue
            val safe: Any? = when (value) {
                is Boolean -> value
                is Int -> value.takeIf { it >= 0 }
                is Long -> value.takeIf { it >= 0 }
                is Double -> value.takeIf { it.isFinite() && it >= 0 }
                is Float -> value.toDouble().takeIf { it.isFinite() && it >= 0 }
                is String -> when (key) {
                    "Run ID" -> value.takeIf { uuid.matches(it) }
                    "App version" -> value.takeIf { version.matches(it) }
                    "Status" -> value.takeIf { it in statuses }
                    "Input video codec" -> if (value in knownCodecs) value else "Unknown"
                    "Input size (before rotation)", "Output size" -> value.takeIf { dimensions.matches(it) || it == "Unknown" }
                    else -> value.takeIf { it in fixedText }
                }
                else -> null
            }
            if (safe != null) data[key] = safe
        }
        require(data["Run ID"] is String && data["Status"] is String) { "Invalid report identity or status" }
        return mapOf("kind" to "video", "v2Report" to data)
    }
    private fun saveStatus(report: Map<String, Any?>, status: String): Map<String, Any> {
        val details = report["v2Report"] as? Map<*, *> ?: throw IllegalArgumentException("Invalid report")
        val copy = details.entries.filter { it.key is String }.associate { it.key as String to it.value }.toMutableMap()
        copy["Status"] = status
        return sanitize(mapOf("kind" to "video", "v2Report" to copy))
    }
    fun saveFailure(report: Map<String, Any?>): Map<String, Any> = saveStatus(report, SAVE_FAILED)
    fun saveInterrupted(report: Map<String, Any?>): Map<String, Any> = saveStatus(report, SAVE_INTERRUPTED)
}
