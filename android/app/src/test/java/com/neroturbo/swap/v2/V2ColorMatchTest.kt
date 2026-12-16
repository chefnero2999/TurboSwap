package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

/**
 * The colour match is the fix for "the face looks pasted on". These tests pin the two
 * properties that matter: it must correct a real brightness/contrast difference, and it
 * must leave an already-matching face exactly alone.
 */
class V2ColorMatchTest {
    private val n = V2Composite.N      // 224
    private val plane = n * n

    /** A crop whose masked interior has [mean] and [spread] in every channel. */
    private fun face(mean: Int, spread: Int): Pair<FloatArray, FloatArray> {
        val rgb = FloatArray(3 * plane)
        val alpha = FloatArray(plane)
        val rnd = java.util.Random(4242)
        for (y in 0 until n) for (x in 0 until n) {
            val p = y * n + x
            // Slightly inside the +/-80% statistics window the matcher samples.
            val inFace = x > n / 2 - 70 && x < n / 2 + 70 && y > n / 2 - 70 && y < n / 2 + 70
            if (!inFace) continue
            alpha[p] = 1f
            val jitter = if (spread == 0) 0 else (rnd.nextInt(2 * spread + 1) - spread)
            val v = (mean + jitter).coerceIn(0, 255) / 255f
            for (c in 0 until 3) rgb[c * plane + p] = v
        }
        return rgb to alpha
    }

    /** A target frame of grey [grey] with +/-[spread] texture. Real faces are never flat. */
    private fun frame(grey: Int, spread: Int = 18): IntArray {
        val rnd = java.util.Random(99)
        return IntArray(n * n) {
            val v = (grey + rnd.nextInt(2 * spread + 1) - spread).coerceIn(0, 255)
            (0xff shl 24) or (v shl 16) or (v shl 8) or v
        }
    }

    /** A flat patch carries no texture to match, so the matcher must decline to act. */
    @Test fun aFlatTargetIsLeftAloneRatherThanFlatteningTheFace() {
        val (rgb, alpha) = face(mean = 90, spread = 20)
        val stats = V2ColorMatch.Stats()
        V2ColorMatch.match(frame(180, spread = 0), n, n, rgb, alpha, stats)
        for (c in 0 until 3) assertEquals("channel $c must not be flattened", 1.0, stats.gain[c], 1e-9)
    }

    @Test fun aDarkFaceIsBrightenedTowardsTheTarget() {
        val (rgb, alpha) = face(mean = 90, spread = 20)
        val stats = V2ColorMatch.Stats()
        val corrected = V2ColorMatch.match(frame(180), n, n, rgb, alpha, stats)

        assertTrue("statistics must be usable", stats.usable)
        // STAGE 2: a dark face is no longer brightened by gain. The correction now matches the
        // spread with a gain (here < 1, because the target is tighter) and moves the mean with
        // an offset. Asserting gain > 1 was asserting the old mechanism; the property that
        // matters is that the face gets brighter.
        assertTrue("a dark face must be gained up or lifted", stats.gain[0] > 1.02 || stats.offset[0] > 10.0)
        // Measure the result where the mask covers.
        var before = 0.0; var after = 0.0; var count = 0
        for (p in 0 until plane) if (alpha[p] > .5f) { before += rgb[p]; after += corrected[p]; count++ }
        assertTrue("the mean must move towards the target", after / count > before / count)
    }

    @Test fun anAlreadyMatchingFaceIsReturnedUntouched() {
        // Build the face out of the target frame itself, so its statistics cannot differ:
        // any gain other than exactly 1 would be the matcher inventing a correction.
        val target = frame(150, spread = 18)
        val rgb = FloatArray(3 * plane)
        val alpha = FloatArray(plane)
        for (y in n / 2 - 70 until n / 2 + 70) for (x in n / 2 - 70 until n / 2 + 70) {
            val p = y * n + x
            alpha[p] = 1f
            val v = ((target[p] shr 16) and 255) / 255f
            for (c in 0 until 3) rgb[c * plane + p] = v
        }
        val stats = V2ColorMatch.Stats()
        val out = V2ColorMatch.match(target, n, n, rgb, alpha, stats)
        assertTrue(stats.usable)
        for (c in 0 until 3) assertEquals("channel $c must not be touched", 1.0, stats.gain[c], 1e-6)
        assertSame("an unneeded correction must not even copy the image", rgb, out)
    }

    @Test fun tooFewMaskedPixelsMeansNoChange() {
        val rgb = FloatArray(3 * plane) { 0.5f }
        val alpha = FloatArray(plane)                  // empty mask
        val stats = V2ColorMatch.Stats()
        val out = V2ColorMatch.match(frame(200), n, n, rgb, alpha, stats)
        assertSame("must return the input unchanged", rgb, out)
        assertFalse(stats.usable)
    }

    @Test fun gainStaysInsideTheSafetyRange() {
        // A nearly black target would otherwise demand a huge gain and blow the face out.
        val (rgb, alpha) = face(mean = 240, spread = 8)
        val stats = V2ColorMatch.Stats()
        V2ColorMatch.match(frame(4), n, n, rgb, alpha, stats)
        for (c in 0 until 3) {
            assertTrue("gain $c too low: ${stats.gain[c]}", stats.gain[c] >= 0.7)
            assertTrue("gain $c too high: ${stats.gain[c]}", stats.gain[c] <= 1.4)
        }
    }

    @Test fun outputStaysInsideTheUnitRange() {
        val (rgb, alpha) = face(mean = 20, spread = 30)
        val stats = V2ColorMatch.Stats()
        val out = V2ColorMatch.match(frame(255), n, n, rgb, alpha, stats)
        for (v in out) assertTrue("value out of range: $v", v.isFinite() && v >= 0f && v <= 1f)
    }

    @Test fun aMaskThatBarelyCoversTheFaceIsNotTrusted() {
        // A thin crescent of mask: measuring mostly background would smear it onto the face.
        val n = V2Composite.N
        val rgb = FloatArray(3 * n * n) { 0.2f }
        val alpha = FloatArray(n * n) { if (it % n < 12) 1f else 0f }
        val stats = V2ColorMatch.Stats()
        val out = V2ColorMatch.match(frame(200), n, n, rgb, alpha, stats)
        assertSame("a poor mask must disable the correction", rgb, out)
        assertFalse(stats.usable)
    }

    @Test fun malformedInputIsRejected() {
        val (rgb, alpha) = face(150, 10)
        assertThrows(IllegalArgumentException::class.java) { V2ColorMatch.match(IntArray(3), 2, 2, rgb, alpha, null) }
        assertThrows(IllegalArgumentException::class.java) { V2ColorMatch.match(frame(150), n, n, FloatArray(3), alpha, null) }
        assertThrows(IllegalArgumentException::class.java) { V2ColorMatch.match(frame(150), n, n, rgb, FloatArray(3), null) }
        val bad = rgb.copyOf(); bad[0] = Float.NaN
        assertThrows(IllegalArgumentException::class.java) { V2ColorMatch.match(frame(150), n, n, bad, alpha, null) }
    }
}
