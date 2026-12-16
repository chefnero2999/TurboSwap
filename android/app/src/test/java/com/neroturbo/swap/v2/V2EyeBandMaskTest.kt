package com.neroturbo.swap.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Build 114. The eye guard shipped with no test at all, which is how a switch sitting directly
 * in the face-compositing path stayed unmeasured for two builds. This measures the only two
 * facts anybody actually needs: how much of the face the band consumes, and that "off" is a
 * literal no-op rather than a mask full of near-ones.
 */
class V2EyeBandMaskTest {

    private val n = V2Composite.N

    @Test
    fun offIsAnExactNoOp() {
        val r = V2EyeBandMask.build(n, false)
        assertEquals(n * n, r.mask.size)
        assertTrue(V2EyeBandMask.isNoop(r.mask))
        // Not "close to 1" - exactly 1 everywhere, so the compositor can skip the multiply.
        assertTrue(r.mask.all { it == 1f })
        assertFalse(r.clamped)
    }

    @Test
    fun theBandIsSmallAndSitsOnTheEyes() {
        val r = V2EyeBandMask.build(n, true)
        val consumed = r.mask.count { it < 1f }
        val fraction = consumed.toDouble() / (n * n)
        println("eye band consumes ${"%.2f".format(fraction * 100)}% of the ${n}x${n} crop")

        // Measured geometry: y 82..110, x 68..156 -> 4.9% fully dropped, 11.7% including the
        // feather. A guard that eats a quarter of the face would hide the swap, which is the
        // owner's complaint, so the ceiling is a real assertion rather than a comment.
        //
        // This assertion is what caught the real defect: before the 1-fill fix the band
        // consumed 1.0 (100%) because the array was zero-filled everywhere outside the band.
        assertTrue("band must bite somewhere", fraction > 0.01)
        assertTrue("band must not swallow the face: $fraction", fraction < 0.20)

        // Outside the band must be exactly 1, not merely non-zero: it is a multiplier, and
        // anything below 1 there is the face being silently dimmed.
        assertEquals("top-left corner must be untouched", 1f, r.mask[0], 0f)
        assertEquals("bottom-right corner must be untouched", 1f, r.mask[n * n - 1], 0f)

        // The eye line is what the band is for, so its centre row must be fully consumed.
        val eyeRow = (V2EyeBandMask.EYE_LINE * n).toInt()
        val centre = eyeRow * n + n / 2
        assertEquals("the eye line itself must be dropped", 0f, r.mask[centre], 0.001f)

        // The mouth must never be touched: the model mask owns it and the crop sliders trim it.
        val mouthRow = 0.6405f * n
        for (x in 0 until n) {
            assertEquals(
                "row at the nose base must be untouched",
                1f,
                r.mask[mouthRow.toInt() * n + x],
                0f,
            )
        }
    }

    @Test
    fun theEdgesAreFeatheredSoNoRectangleIsDrawn() {
        val r = V2EyeBandMask.build(n, true)
        // Walk down the centre column: 1 outside the band, 0 inside, and at least one
        // intermediate value on the way in. A hard step is the seam this guard must not create.
        val column = (0 until n).map { r.mask[it * n + n / 2] }
        assertTrue("band has no interior", column.any { it < 0.05f })
        assertTrue("no feather anywhere on the transition", column.any { it > 0.05f && it < 0.95f })
    }

    @Test
    fun everyValueIsAMultiplierInRange() {
        val r = V2EyeBandMask.build(n, true)
        assertTrue(r.mask.all { it in 0f..1f })
    }
}
