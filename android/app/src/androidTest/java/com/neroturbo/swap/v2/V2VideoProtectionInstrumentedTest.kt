package com.neroturbo.swap.v2

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Tiny synthetic graphs only: tests video-frame pipeline plumbing, not actual segmentation. */
@RunWith(AndroidJUnit4::class)
class V2VideoProtectionInstrumentedTest {
    private fun copyModel(name: String): File {
        val test = InstrumentationRegistry.getInstrumentation().context
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val output = File.createTempFile("v2-video-synthetic-", ".onnx", app.cacheDir)
        try {
            test.assets.open("v2/$name.onnx").use { input -> output.outputStream().use { input.copyTo(it) } }
            return output
        } catch (t: Throwable) { output.delete(); throw t }
    }

    @Test fun syntheticVideoFramesUseProtectionWithoutSkippingMissingFaceOrChangingInput() = runBlocking {
        val files = mutableListOf<File>()
        val source = FloatArray(3 * 112 * 112) { 0.9f }
        val target = IntArray(224 * 224) { 0xff000000.toInt() }
        val landmarks = floatArrayOf(79f, 90f, 145f, 90f, 112f, 128f, 88f, 159f, 136f, 159f)
        try {
            listOf("identity", "predictor", "dynamic_swap", "synthetic_occlusion").forEach { files.add(copyModel(it)) }
            suspend fun run(path: String?): Pair<IntArray, Double> {
                val factory = V2LocalPipelineFactory(files[0].path, files[1].path, files[2].path, 1,
                    researchProtectionPath = path)
                val processor = V2VideoFrames.openAligned(factory, listOf(source), 1) { it == 1L }
                try {
                    val processed = processor.process(0, target, 224, 224, landmarks)
                    val pixels = processed.pixels.copyOf()
                    val elapsed = processed.protectionInferenceMs
                    processed.close()
                    val noFace = processor.process(33_333, target, 224, 224, null)
                    assertFalse(noFace.swapped)
                    assertEquals(0.0, noFace.protectionInferenceMs, 0.0)
                    assertArrayEquals(target, noFace.pixels)
                    noFace.close()
                    return pixels to elapsed
                } finally { processor.close() }
            }
            val (normal, normalTiming) = run(null)
            val (protected, protectionTiming) = run(files[3].path)
            assertTrue(normal.indices.any { normal[it] != target[it] })
            assertArrayEquals(target, protected)
            assertEquals(0.0, normalTiming, 0.0)
            assertTrue(protectionTiming > 0.0)
            assertTrue(target.all { it == 0xff000000.toInt() })
            normal.fill(0); protected.fill(0)
        } finally {
            source.fill(0f); target.fill(0); landmarks.fill(0f); files.forEach { it.delete() }
        }
    }
}
