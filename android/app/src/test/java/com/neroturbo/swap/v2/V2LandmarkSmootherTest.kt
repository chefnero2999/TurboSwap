package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class V2LandmarkSmootherTest {
    private fun face(dx: Float = 0f): FloatArray = floatArrayOf(20f+dx, 20f, 40f+dx, 20f, 30f+dx, 30f, 23f+dx, 40f, 37f+dx, 40f)
    @Test fun initialOutputIsAnOwnedUnchangedCopy() {
        val f = V2LandmarkSmoother(); val input = face(); val out = f.filter(input, 0)
        assertNotSame(input, out); assertArrayEquals(input, out, 0f); out.fill(0f)
        assertArrayEquals(input, f.filter(input, 33_333), 0f)
    }
    @Test fun reducesSyntheticSmallJitterWithoutClaimingRealVideoQuality() {
        val f = V2LandmarkSmoother(); f.filter(face(), 0)
        val shifted = face(1f); val result = f.filter(shifted, 33_333)
        assertTrue(result[0] > 20f && result[0] < shifted[0])
        V2Alignment.affine(result)
    }
    @Test fun resetsAfterMissingGapOrNonMonotonicPts() {
        val f = V2LandmarkSmoother(); f.filter(face(), 0); f.filter(face(2f), 33_333)
        val changed = face(5f)
        assertArrayEquals(changed, f.filter(changed, 600_000), 0f)
        val earlier = face(7f)
        assertArrayEquals(earlier, f.filter(earlier, 100_000), 0f)
        f.reset()
        assertArrayEquals(face(9f), f.filter(face(9f), 120_000), 0f)
    }
    @Test fun higherMotionAdaptsMoreQuicklyThanFixedCutoff() {
        val adaptive = V2LandmarkSmoother(beta = .01); val fixed = V2LandmarkSmoother(beta = 0.0)
        adaptive.filter(face(), 0); fixed.filter(face(), 0)
        val target = face(5f)
        val a = adaptive.filter(target, 33_333); val b = fixed.filter(target, 33_333)
        assertTrue(abs(target[0]-a[0]) < abs(target[0]-b[0]))
    }
    @Test fun suddenJumpAndScaleChangeResetWithoutBlending() {
        val f = V2LandmarkSmoother()
        f.filter(face(), 0)
        val cut = face(100f)
        assertArrayEquals(cut, f.filter(cut, 33_333), 0f)
        val large = face(100f).also { points ->
            for (i in points.indices step 2) points[i] = 110f + (points[i] - 110f) * 2f
        }
        assertArrayEquals(large, f.filter(large, 66_666), 0f)
    }
    @Test fun rejectsInvalidLandmarksAndNegativeTime() {
        val f = V2LandmarkSmoother()
        try { f.filter(face().also { it[0] = Float.NaN }, 1); fail() } catch (_: IllegalArgumentException) {}
        try { f.filter(face(), -1); fail() } catch (_: IllegalArgumentException) {}
        try { f.filter(FloatArray(10), 1); fail() } catch (_: IllegalArgumentException) {}
    }
}
