package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

/**
 * The taper is the "does the face sit in the layer below" fix, so its shape is pinned here:
 * hard zero at the border, hard one in the middle, monotone in between, and a width that
 * scales with the crop instead of being a fixed pixel count.
 */
class V2MaskTaperTest {
    private val side = V2Composite.N

    @Test fun theBorderIsFullyTransparent() {
        val m = V2MaskTaper.build(side)
        for (i in 0 until side) {
            assertEquals("top edge x=$i", 0f, m[i], 0f)
            assertEquals("bottom edge x=$i", 0f, m[(side - 1) * side + i], 0f)
            assertEquals("left edge y=$i", 0f, m[i * side], 0f)
            assertEquals("right edge y=$i", 0f, m[i * side + side - 1], 0f)
        }
    }

    @Test fun theMiddleIsFullyOpaque() {
        val m = V2MaskTaper.build(side)
        assertEquals(1f, m[(side / 2) * side + side / 2], 0f)
    }

    @Test fun itNeverExceedsOne() {
        for (v in V2MaskTaper.build(side)) assertTrue("value $v", v.isFinite() && v >= 0f && v <= 1f)
    }

    @Test fun goingInwardsFromTheBorderIsMonotone() {
        val m = V2MaskTaper.build(side)
        val y = side / 2
        var previous = -1f
        for (x in 0..side / 2) {
            val v = m[y * side + x]
            assertTrue("x=$x went backwards: $v after $previous", v >= previous)
            previous = v
        }
    }

    @Test fun theEdgeIsWiderThanTheOldThreePixels() {
        // The old taper faded about 3 px of a 224 crop; this must be materially wider.
        val width = V2MaskTaper.edgeWidthPx(side, V2MaskTaper.DEFAULT_INSET)
        assertTrue("edge width $width px is not wider than the old 3", width >= 20)
        assertTrue("edge width $width px is too wide to be a face edge", width <= side / 3)
    }

    @Test fun itIsSymmetric() {
        val m = V2MaskTaper.build(side)
        for (y in 0 until side) for (x in 0 until side) {
            assertEquals("mirror x at $x,$y", m[y * side + x], m[y * side + (side - 1 - x)], 1e-6f)
            assertEquals("mirror y at $x,$y", m[y * side + x], m[(side - 1 - y) * side + x], 1e-6f)
        }
    }

    @Test fun badInputIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { V2MaskTaper.build(1, 0.1f) }
        assertThrows(IllegalArgumentException::class.java) { V2MaskTaper.build(side, 0f) }
        assertThrows(IllegalArgumentException::class.java) { V2MaskTaper.build(side, 0.9f) }
        assertThrows(IllegalArgumentException::class.java) { V2MaskTaper.build(side, Float.NaN) }
    }
}
