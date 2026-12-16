package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

/**
 * The crop sliders are the user-facing version of "stop rendering the mouth": dragging bottom
 * down must drop the mouth and chin, keep the eyes, and never draw a line across the face.
 */
class V2MaskCropTest {
    private val n = V2Composite.N
    private fun at(r: V2MaskCrop.Result, x: Int, y: Int) = r.mask!![y * n + x]

    @Test fun allZeroIsAnExplicitNoop() {
        val r = V2MaskCrop.build(n, 0f, 0f, 0f, 0f)
        assertTrue(r.noop)
        assertNull("a noop must not allocate a mask", r.mask)
        assertEquals("off", V2MaskCrop.describe(0f, 0f, 0f, 0f))
    }

    @Test fun draggingBottomDownDropsTheMouthAndKeepsTheEyes() {
        // 30% off the bottom of the crop is roughly chin + mouth in a 224 aligned face.
        val r = V2MaskCrop.build(n, 0f, 30f, 0f, 0f)
        assertFalse(r.noop)
        assertEquals("bottom of the crop is fully dropped", 0f, at(r, n / 2, n - 1), 0f)
        assertEquals("the mouth band is dropped", 0f, at(r, n / 2, (n * 0.78f).toInt()), 0f)
        assertEquals("the eye line is untouched", 1f, at(r, n / 2, (n * 0.42f).toInt()), 0f)
        assertEquals("the top edge is untouched", 1f, at(r, n / 2, 0), 0f)
    }

    @Test fun everyCutEdgeIsFeatheredOverTheDeclaredWidth() {
        val r = V2MaskCrop.build(n, 0f, 30f, 0f, 0f)
        var partial = 0
        for (y in 0 until n) {
            val v = at(r, n / 2, y)
            if (v > 0.001f && v < 0.999f) partial++
        }
        // The feather is FEATHER of the crop, so the test states the arithmetic rather than
        // asserting a number nobody can check: 0.06 * 224 is about 13 rows, allow +-2.
        val expected = (n * V2MaskCrop.FEATHER).toInt()
        assertTrue("edge is hard: $partial feathered rows, expected about $expected",
            partial >= expected - 2 && partial <= expected + 2)
    }

    @Test fun itIsAMultiplyMaskBetweenZeroAndOne() {
        val r = V2MaskCrop.build(n, 20f, 30f, 10f, 5f)
        for (v in r.mask!!) assertTrue("value $v", v.isFinite() && v >= 0f && v <= 1f)
    }

    @Test fun eachSideActsOnItsOwnAxis() {
        val left = V2MaskCrop.build(n, 0f, 0f, 25f, 0f)
        assertEquals("left edge dropped", 0f, at(left, 0, n / 2), 0f)
        assertEquals("right edge kept", 1f, at(left, n - 1, n / 2), 0f)
        assertEquals("uncut axis is untouched at its far edge", 1f, at(left, n / 2, 0), 0f)
        val topDone = V2MaskCrop.build(n, 25f, 0f, 0f, 0f)
        assertEquals("top edge dropped", 0f, at(topDone, n / 2, 0), 0f)
        assertEquals("bottom edge kept", 1f, at(topDone, n / 2, n - 1), 0f)
    }

    @Test fun itStaysSymmetricWhenTheCropIsSymmetric() {
        val r = V2MaskCrop.build(n, 10f, 10f, 0f, 0f)
        for (y in (n * 0.10f).toInt() + 4..n / 2) {
            assertEquals("row pair $y", at(r, n / 2, y), at(r, n / 2, n - 1 - y), 1e-6f)
        }
    }

    @Test fun aCropThatWouldEatTheWholeFaceIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { V2MaskCrop.build(n, 60f, 60f, 0f, 0f) }
        assertThrows(IllegalArgumentException::class.java) { V2MaskCrop.build(n, 0f, 0f, 60f, 60f) }
        assertThrows(IllegalArgumentException::class.java) { V2MaskCrop.build(n, -1f, 0f, 0f, 0f) }
        assertThrows(IllegalArgumentException::class.java) { V2MaskCrop.build(n, 0f, 101f, 0f, 0f) }
        assertThrows(IllegalArgumentException::class.java) { V2MaskCrop.build(n, Float.NaN, 0f, 0f, 0f) }
    }

    @Test fun theReportLineIsReadable() {
        assertEquals("top 0% / bottom 30% / left 0% / right 0%", V2MaskCrop.describe(0f, 30f, 0f, 0f))
    }
}
