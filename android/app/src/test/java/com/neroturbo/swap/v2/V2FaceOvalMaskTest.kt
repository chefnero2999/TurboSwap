package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

/**
 * Build 115. The bug these tests exist for: a saturated swapper mask used to be replaced by
 * V2MaskTaper alone, which is a soft-edged RECTANGLE. The composite then blended a translucent
 * patch of the source photo across the whole crop - the owner's "the top layer's opacity looks
 * low, I can see it right away" / "peel-off mask" report, open for roughly thirty builds.
 *
 * The tests below pin the two properties that were missing:
 *  1. the fallback shape is face-like (an oval), not a rectangle;
 *  2. the face interior is fully opaque and the corners are fully transparent.
 */
class V2FaceOvalMaskTest {
    private val side = V2Composite.N

    /** A plausible frontal face: eyes a third down, mouth corners two thirds down. */
    private fun landmarks(): FloatArray {
        val cx = side * 0.5f
        return floatArrayOf(
            cx - side * 0.16f, side * 0.36f,
            cx + side * 0.16f, side * 0.36f,
            cx, side * 0.50f,
            cx - side * 0.11f, side * 0.64f,
            cx + side * 0.11f, side * 0.64f,
        )
    }

    @Test
    fun theCornersAreExactlyTransparent() {
        val m = V2FaceOvalMask.build(side, landmarks())
        assertEquals("top-left", 0f, m[0], 0f)
        assertEquals("top-right", 0f, m[side - 1], 0f)
        assertEquals("bottom-left", 0f, m[(side - 1) * side], 0f)
        assertEquals("bottom-right", 0f, m[(side - 1) * side + side - 1], 0f)
    }

    @Test
    fun theFaceCentreIsFullyOpaque() {
        val m = V2FaceOvalMask.build(side, landmarks())
        val centre = m[(side / 2) * side + side / 2]
        assertEquals("centre must not be translucent", 1f, centre, 0f)
    }

    @Test
    fun itIsAnOvalNotARectangle() {
        val m = V2FaceOvalMask.build(side, landmarks())
        // A rectangle would carry weight on the middle of an EDGE. An oval must not.
        val midTop = m[0 * side + side / 2]
        val midLeft = m[(side / 2) * side + 0]
        val midRight = m[(side / 2) * side + side - 1]
        assertEquals("mid-top must be outside the oval", 0f, midTop, 0f)
        assertEquals("mid-left must be outside the oval", 0f, midLeft, 0f)
        assertEquals("mid-right must be outside the oval", 0f, midRight, 0f)
        // ...while the row through the eyes does carry weight, so it is not a tiny dot either.
        val eyeRow = side * 2 / 5
        val weight = (0 until side).count { m[eyeRow * side + it] > 0f }
        assertTrue("eye row should be covered, got $weight px", weight > side / 3)
    }

    @Test
    fun coverageIsFaceSized() {
        val c = V2FaceOvalMask.coverage(V2FaceOvalMask.build(side, landmarks()))
        // An ellipse inscribed in the crop is pi/4 ~= 0.785. A face oval well inside it should sit
        // clearly below that. Anything near 1.0 means we are back to a rectangle.
        assertTrue("coverage $c looks like a rectangle", c < 0.70f)
        assertTrue("coverage $c is too small to be a face", c > 0.30f)
    }

    @Test
    fun valuesAreAlwaysInRange() {
        for (v in V2FaceOvalMask.build(side, landmarks())) {
            assertTrue("value $v", v.isFinite() && v >= 0f && v <= 1f)
        }
    }

    @Test
    fun noPixelOutsideTheOvalGainsWeight() {
        // The property that keeps source photo off the background, hair and clothes.
        val m = V2FaceOvalMask.build(side, landmarks())
        val cx = side / 2.0
        val cy = side * 0.5
        for (y in 0 until side) for (x in 0 until side) {
            val dx = (x - cx) / (side * 0.5)
            val dy = (y - cy) / (side * 0.5)
            if (dx * dx + dy * dy > 1.4) {
                assertEquals("far pixel ($x,$y) must be zero", 0f, m[y * side + x], 0f)
            }
        }
    }

    @Test
    fun badInputIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            V2FaceOvalMask.build(side, floatArrayOf(1f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            V2FaceOvalMask.build(side, landmarks(), 0f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            V2FaceOvalMask.build(side, landmarks(), 0.9f)
        }
    }
}

/**
 * The composite-level guarantee: whatever the swapper returns, the alpha handed to the warp must
 * never be a translucent rectangle.
 */
class V2CompositeFullMaskShapeTest {
    private val n = V2Composite.N

    private fun fullMask() = FloatArray(n * n) { 1f }

    private fun image() = FloatArray(3 * n * n) { 0.5f }

    private fun landmarks(): FloatArray {
        val cx = n * 0.5f
        return floatArrayOf(
            cx - n * 0.16f, n * 0.36f, cx + n * 0.16f, n * 0.36f,
            cx, n * 0.50f, cx - n * 0.11f, n * 0.64f, cx + n * 0.11f, n * 0.64f,
        )
    }

    /** Identity transform: crop maps straight onto a same-size frame, so alpha is readable. */
    private fun identity() = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0)

    @Test
    fun aFullMaskWithLandmarksDoesNotBlendTheCorners() {
        val w = n
        val h = n
        // Target frame is pure red, source image is pure blue. Blue anywhere near the corners
        // means source photo was blended over background.
        val original = IntArray(w * h) { 0xFFFF0000.toInt() }
        val out = V2Composite.blendProfiled(
            original, w, h, identity(), image(), fullMask(),
            false, landmarks(), null,
        )
        fun blue(x: Int, y: Int): Boolean {
            val p = out[y * w + x]
            val b = p and 0xFF
            return b > 40
        }
        assertFalse("top-left corner picked up source photo", blue(0, 0))
        assertFalse("top-right corner picked up source photo", blue(w - 1, 0))
        assertFalse("bottom-left corner picked up source photo", blue(0, h - 1))
        assertFalse("bottom-right corner picked up source photo", blue(w - 1, h - 1))
    }

    @Test
    fun aFullMaskWithNoLandmarksStillIsNotARectangle() {
        val original = IntArray(n * n) { 0xFFFF0000.toInt() }
        val out = V2Composite.blendProfiled(
            original, n, n, identity(), image(), fullMask(), false, null, null,
        )
        val corner = out[0]
        assertEquals("corner must remain untouched target", 0xFFFF0000.toInt(), corner)
    }

    @Test
    fun theFaceInteriorIsBlendedThrough() {
        val original = IntArray(n * n) { 0xFFFF0000.toInt() }
        val out = V2Composite.blendProfiled(
            original, n, n, identity(), image(), fullMask(), false, landmarks(), null,
        )
        // Centre must have taken source colour: the swap still has to happen.
        val centre = out[(n / 2) * n + n / 2]
        assertNotEquals("centre was not blended", 0xFFFF0000.toInt(), centre)
    }
}
