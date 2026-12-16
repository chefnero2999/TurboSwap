package com.neroturbo.swap.v2

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Optional host-only parity test. Weights/fixtures must remain outside the app. */
class V2StillJobHostParityTest {
    private fun ints(path: File): IntArray {
        val b = path.readBytes()
        require(b.size % 4 == 0)
        return IntArray(b.size / 4).also { ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(it) }
    }
    private fun floats(path: File): FloatArray {
        val b = path.readBytes()
        require(b.size % 4 == 0)
        return FloatArray(b.size / 4).also { ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
    }
    @Test fun realHostRuntimeThroughCoordinatorMatchesFictionalReference() = runBlocking {
        val models = System.getenv("V2_HOST_MODELS")
        val fixtures = System.getenv("V2_HOST_FIXTURES")
        assumeTrue("Optional external host fixtures not configured", !models.isNullOrBlank() && !fixtures.isNullOrBlank())
        val m = File(models!!); val f = File(fixtures!!)
        val sourcePixels = ints(File(f, "a_pixels.bin")); val targetPixels = ints(File(f, "b_pixels.bin"))
        val originalTarget = targetPixels.copyOf() // fixture-only; source is cleared by the job
        val sourcePoints = floats(File(f, "a_points.bin")); val targetPoints = floats(File(f, "b_points.bin"))
        val inputs = object : V2InputProvider {
            override fun captureForRender() = V2InputSnapshot(1,
                V2OwnedImage(sourcePixels, 1024, 1024, sourcePoints),
                V2OwnedImage(targetPixels, 896, 1200, targetPoints))
            override fun isCurrent(version: Long) = version == 1L
        }
        val factory = V2LocalPipelineFactory(File(m, "identity.onnx").path, File(m, "predictor.onnx").path,
            File(m, "dynamic_swap.onnx").path, 1)
        val reference = ints(File(f, "a_composite.bin"))
        val result = V2StillJob(inputs, factory).run()
        assertTrue(sourcePixels.all { it == 0 }); assertTrue(targetPixels.all { it == 0 })
        assertEquals(reference.size, result.pixels.size)
        var sum = 0L; var over2 = 0L; var max = 0
        for (i in reference.indices) for (shift in intArrayOf(0, 8, 16)) {
            val d = kotlin.math.abs(((reference[i] ushr shift) and 255) - ((result.pixels[i] ushr shift) and 255))
            sum += d; if (d > 2) over2++; max = maxOf(max, d)
        }
        val mean = sum.toDouble() / (reference.size * 3)
        // Whole-image means can be diluted by unchanged background. Evaluate the
        // reference-modified region separately; this measures parity, not quality.
        var changedPixels = 0L; var changedSum = 0L; var changedMax = 0
        for (i in reference.indices) {
            val changed = intArrayOf(0, 8, 16).any { shift ->
                kotlin.math.abs(((reference[i] ushr shift) and 255) - ((originalTarget[i] ushr shift) and 255)) > 2
            }
            if (changed) {
                changedPixels++
                for (shift in intArrayOf(0, 8, 16)) {
                    val d = kotlin.math.abs(((reference[i] ushr shift) and 255) - ((result.pixels[i] ushr shift) and 255))
                    changedSum += d; changedMax = maxOf(changedMax, d)
                }
            }
        }
        assertTrue("Fixture has no meaningfully modified region", changedPixels > 0)
        val changedMean = changedSum.toDouble() / (changedPixels * 3)
        println("V2 job host parity mean=$mean max=$max channelsOver2=$over2 modifiedPixels=$changedPixels modifiedRegionMean=$changedMean modifiedRegionMax=$changedMax")
        assertTrue("Mean channel difference too large: $mean", mean < 0.5)
        assertTrue("Too many channels differ by more than two", over2 < reference.size * 3L / 50)
        assertTrue("Modified-region mean channel difference too large: $changedMean", changedMean < 0.5)
        originalTarget.fill(0)
        result.close(); assertTrue(result.pixels.all { it == 0 })
    }
}
