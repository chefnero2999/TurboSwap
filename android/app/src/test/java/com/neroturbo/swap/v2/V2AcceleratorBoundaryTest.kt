package com.neroturbo.swap.v2

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Boundary test: the accelerator setting (CPU Only / XNNPACK / NNAPI) belongs to the Video-tab
 * engine. V2 has its own ONNX runtime and must never pick it up.
 *
 * This is a source-level assertion on purpose. A behavioural test cannot catch the case that
 * matters here — somebody adding `addNnapi()` or reading `settings.acceleratorMode` inside
 * `v2/` — because on the JVM there is no NPU to observe. Checking the source is crude, and it
 * is the only check that actually fails when the rule is broken.
 *
 * Why the rule exists: V2's sessions were deliberately opened with plain CPU threads, and both
 * XNNPACK and NNAPI have caused crashes and lag on the target phone. V2 is also the one part of
 * the app where the per-frame model is 376 KB, so accelerators buy little and risk everything.
 */
class V2AcceleratorBoundaryTest {
    private fun v2Sources(): List<File> {
        // Gradle runs unit tests with the module dir as the working directory.
        val dir = File("src/main/java/com/neroturbo/swap/v2")
        assertTrue("V2 source directory not found at ${dir.absolutePath}", dir.isDirectory)
        return dir.walkTopDown().filter { it.isFile && (it.extension == "java" || it.extension == "kt") }.toList()
    }

    @Test fun v2NeverRegistersAnAcceleratorProvider() {
        val offenders = v2Sources().filter { file ->
            val text = file.readText()
            text.contains("addXnnpack") || text.contains("addNnapi") || text.contains("addQnn")
        }.map { it.name }
        assertTrue("V2 must open plain CPU sessions, found provider registration in: $offenders", offenders.isEmpty())
    }

    @Test fun v2NeverReadsTheVideoTabAcceleratorSetting() {
        val offenders = v2Sources().filter { it.readText().contains("acceleratorMode") }.map { it.name }
        assertTrue("V2 must not depend on the Video-tab accelerator setting: $offenders", offenders.isEmpty())
    }

    @Test fun v2StillOwnsItsThreadCount() {
        // The thread count V2 uses is its own (the modelThreads argument), not onnxThreads.
        val runtime = v2Sources().first { it.name == "V2TensorRuntime.java" }.readText()
        assertTrue("V2 should set its own intra-op threads", runtime.contains("setIntraOpNumThreads"))
        assertTrue("V2 must not read the Video-tab thread setting", !runtime.contains("onnxThreads"))
    }
}
