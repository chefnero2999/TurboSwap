package com.neroturbo.swap.v2

/** Coarse observed stage only; it does not diagnose an exception or infer root cause. */
internal enum class V2VideoStage(val reportLabel: String) {
    SETUP("model and source preparation"),
    DECODE("video decoding"),
    DETECT("face detection"),
    PROCESS("frame processing"),
    ENCODE("video encoding"),
    PROGRESS("preview and progress"),
    FINISH("video and audio finalization");

    fun failureStatus(memory: Boolean): String =
        if (memory) "Failed: memory after reaching $reportLabel; counters are partial"
        else "Failed after reaching $reportLabel; cause unknown; counters are partial"
}
