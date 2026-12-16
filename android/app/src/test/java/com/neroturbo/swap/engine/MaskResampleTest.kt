package com.neroturbo.swap.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class MaskResampleTest {

    @Test fun identityCopyWhenSizesMatch() {
        val src = FloatArray(256 * 256) { it / (256f * 256f) }
        val dst = FloatArray(256 * 256)
        resampleMaskSquare(src, 256, dst)
        assertArrayEquals(src, dst, 0f)
    }

    @Test fun upscalesHalfSizeMaskToFullGrid() {
        val src = FloatArray(128 * 128) { 0.5f }
        val dst = FloatArray(256 * 256)
        resampleMaskSquare(src, 128, dst)
        for (v in dst) assertEquals(0.5f, v, 1e-6f)
    }

    @Test fun preservesCornersOfAStepEdge() {
        // Left half 0, right half 1. Corners must survive without bleeding to the far side.
        val src = FloatArray(128 * 128) { i -> if (i % 128 < 64) 0f else 1f }
        val dst = FloatArray(256 * 256)
        resampleMaskSquare(src, 128, dst)
        assertEquals(0f, dst[0], 1e-6f)
        assertEquals(0f, dst[85], 1e-6f)
        assertEquals(1f, dst[255], 1e-6f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMismatchedDestination() {
        resampleMaskSquare(FloatArray(128 * 128), 128, FloatArray(256 * 255))
    }
}
