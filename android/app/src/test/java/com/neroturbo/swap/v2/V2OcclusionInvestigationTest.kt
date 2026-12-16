package com.neroturbo.swap.v2

import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Synthetic investigation only: no claim about real model mask quality or device behavior. */
class V2OcclusionInvestigationTest {
    @Test fun narrowHoleInModelMaskCanBeFilledByExistingMorphology() {
        val n = 224
        val originalColor = 0xff112233.toInt()
        val original = IntArray(n * n) { originalColor }
        val generated = FloatArray(3 * n * n)
        java.util.Arrays.fill(generated, 0, n * n, 1f)
        val mask = FloatArray(n * n) { 1f }
        for (y in 100..106) for (x in 100..106) mask[y * n + x] = 0f
        val result = V2Composite.blend(original, n, n,
            doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0), generated, mask)
        // This synthetic hole, although zero in the supplied mask, is not protected
        // after the compositor's binary threshold, dilation and smoothing.
        assertNotEquals(originalColor, result[103 * n + 103])
    }
}

class V2MaskGapsExperimentTest {
    @org.junit.Test fun optionalMaskGapProtectionPreservesSyntheticHole() {
        val n = 224
        val base = 0xff112233.toInt()
        val src = IntArray(n*n) { base }
        val generated = FloatArray(3*n*n)
        java.util.Arrays.fill(generated, 0, n*n, 1f)
        val mask = FloatArray(n*n) { 1f }
        for (y in 100..106) for (x in 100..106) mask[y*n+x] = 0f
        val forward = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0)
        val result = V2Composite.blendPreservingMaskGaps(src, n, n, forward, generated, mask)
        org.junit.Assert.assertEquals(base, result[103*n+103])
        org.junit.Assert.assertNotEquals(base, result[80*n+80])
    }
}
