package com.neroturbo.swap.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.util.Random

class FaceMaskReductionTest {
    private fun previousMask(logits: FloatArray, width: Int, height: Int): FloatArray {
        val plane = width * height
        val keep = FloatArray(plane)
        for (p in 0 until plane) {
            var bestClass = 0
            var bestValue = logits[p]
            for (c in 1 until 19) {
                val value = logits[c * plane + p]
                if (value > bestValue) { bestValue = value; bestClass = c }
            }
            keep[p] = when (bestClass) {
                1, 2, 3, 4, 5, 10, 11, 12, 13 -> 1f
                else -> 0f
            }
        }
        return FloatArray(plane / 4) { i ->
            val y = i / (width / 2)
            val x = i % (width / 2)
            val p = 2 * y * width + 2 * x
            .25f * (keep[p] + keep[p + 1] + keep[p + width] + keep[p + width + 1])
        }
    }

    @Test fun byteScratchMatchesOriginalMaskExactly() {
        val w = 16; val h = 12; val rng = Random(824)
        repeat(12) {
            val logits = FloatArray(19 * w * h) { rng.nextFloat() * 4f - 2f }
            val result = FloatArray(w * h / 4)
            reduceFaceClassLogits2x(logits, w, h, result)
            assertArrayEquals(previousMask(logits, w, h), result, 0f)
        }
    }

    @Test fun tiesAndNanFollowOriginalClassSelection() {
        val w = 4; val h = 4; val logits = FloatArray(19 * w * h)
        logits[1] = Float.NaN
        logits[w * h + 2] = 1f
        logits[2 * w * h + 2] = 1f
        val result = FloatArray(w * h / 4)
        reduceFaceClassLogits2x(logits, w, h, result)
        assertArrayEquals(previousMask(logits, w, h), result, 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOddDimensions() {
        reduceFaceClassLogits2x(FloatArray(19 * 3 * 4), 3, 4, FloatArray(4))
    }
}
