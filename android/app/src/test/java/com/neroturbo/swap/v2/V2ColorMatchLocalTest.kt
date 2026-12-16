package com.neroturbo.swap.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The seam that reads as a drawn-on face.
 *
 * A single global gain is correct at the middle of the face and wrong at the jaw whenever light
 * falls across it, because one number cannot describe a gradient. These tests fix a lighting
 * gradient in the target frame and assert that the LOCAL correction lands closer to the target
 * than the GLOBAL one does. If it does not, the local path is not doing anything and the seam
 * is unchanged.
 */
class V2ColorMatchLocalTest {

    private val n = V2Composite.N   // 224
    private val plane = n * n

    /** A face-shaped mask: everything inside a centred ellipse. */
    private fun ellipseMask(): FloatArray {
        val m = FloatArray(plane)
        val cx = n / 2.0
        val cy = n / 2.0
        val rx = n * 0.36
        val ry = n * 0.44
        for (y in 0 until n) for (x in 0 until n) {
            val dx = (x - cx) / rx
            val dy = (y - cy) / ry
            m[y * n + x] = if (dx * dx + dy * dy <= 1.0) 1f else 0f
        }
        return m
    }

    /**
     * Target frame whose brightness ramps left to right, like light from one side.
     * [darkLeft] true ramps dark -> bright.
     */
    private fun gradientFrame(darkLeft: Boolean): IntArray {
        val w = 224
        val h = 224
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val t = x / (w - 1.0)
            val v = if (darkLeft) (100 + 70 * t).toInt() else (170 - 70 * t).toInt()
            px[y * w + x] = (0xff shl 24) or (v shl 16) or (v shl 8) or v
        }
        return px
    }

    /**
     * Model output: a source face with real texture around [value].
     *
     * Texture is not decoration here. The correction matches the *spread* of the two faces, so a
     * perfectly flat image has zero standard deviation, the spread match is undefined, and the
     * correction correctly declines to guess. An earlier version of this test used a flat image
     * and measured nothing at all - the local and global paths were both returned untouched.
     */
    private fun texturedImage(value: Float): FloatArray {
        val rgb = FloatArray(3 * plane)
        val amp = 0.09
        for (c in 0 until 3) for (i in 0 until plane) {
            val x = i % n
            val y = i / n
            val ripple = Math.sin(x * 0.11) * Math.cos(y * 0.13)
            rgb[c * plane + i] = (value + ripple * amp).toFloat().coerceIn(0f, 1f)
        }
        return rgb
    }

    /**
     * Mean absolute error between the corrected model output and the target frame, measured only
     * where the mask covers. This is the seam in numbers: the smaller the better.
     */
    private fun seamError(corrected: FloatArray, target: IntArray, mask: FloatArray): Double {
        var total = 0.0
        var count = 0
        for (y in 0 until n) for (x in 0 until n) {
            val p = y * n + x
            if (mask[p] <= 0.5f) continue
            val o = target[y * n + x]
            for (c in 0 until 3) {
                val want = ((o shr (16 - 8 * c)) and 255) / 255.0
                val got = corrected[c * plane + p].toDouble()
                total += Math.abs(got - want)
                count++
            }
        }
        return if (count == 0) Double.MAX_VALUE else total / count
    }

    /**
     * An independent single-gain reference: the correction this class used to apply.
     * Written out here rather than by asking the production code for a "global" mode, because
     * the first version of this test compared `match()` against itself and "proved" the two
     * paths were equal because they were the same call.
     */
    private fun referenceGlobal(image: FloatArray, target: IntArray, mask: FloatArray): FloatArray {
        val crop = Math.min(n, Math.max(8, Math.round(n * 80 / 100f)))
        val half = crop / 2
        val left = n / 2 - half
        val top = n / 2 - half
        val ns = DoubleArray(3); val nq = DoubleArray(3)
        val os = DoubleArray(3); val oq = DoubleArray(3)
        var samples = 0
        for (y in top until top + crop) for (x in left until left + crop) {
            val p = y * n + x
            if (mask[p] <= 0.5f) continue
            val fy = (y.toLong() * 224 / n).toInt()
            val fx = (x.toLong() * 224 / n).toInt()
            val o = target[fy * 224 + fx]
            for (c in 0 until 3) {
                val nv = image[c * plane + p].toDouble() * 255.0
                val ov = ((o shr (16 - 8 * c)) and 255).toDouble()
                ns[c] += nv; nq[c] += nv * nv; os[c] += ov; oq[c] += ov * ov
            }
            samples++
        }
        val gain = DoubleArray(3) { 1.0 }
        for (c in 0 until 3) {
            val nM = ns[c] / samples; val oM = os[c] / samples
            val nSd = Math.sqrt(Math.max(0.0, nq[c] / samples - nM * nM))
            val oSd = Math.sqrt(Math.max(0.0, oq[c] / samples - oM * oM))
            // The OLD formula: one gain, spread-matched, no offset. This is what produced the
            // seam, so it is the thing the new code has to beat.
            if (nSd >= 2.0 && oSd >= 2.0 && nM > 1e-6) {
                gain[c] = ((oM * nSd) / (nM * oSd)).coerceIn(0.7, 1.4)
            }
        }
        val out = FloatArray(image.size)
        for (c in 0 until 3) for (i in 0 until plane) {
            out[c * plane + i] = (image[c * plane + i] * gain[c]).toFloat().coerceIn(0f, 1f)
        }
        return out
    }

    @Test
    fun localCorrectionBeatsOneGlobalGainOnARealLightingGradient() {
        val mask = ellipseMask()
        val target = gradientFrame(darkLeft = true)
        val image = texturedImage(0.5f)

        // Baseline: one gain for the whole face, as the previous implementation applied it.
        val global = referenceGlobal(image, target, mask)

        val localStats = V2ColorMatch.Stats()
        val local = V2ColorMatch.match(target, 224, 224, image, mask, localStats)

        val globalErr = seamError(global, target, mask)
        val localErr = seamError(local, target, mask)

        assertTrue("a gradient must be measurable at all", globalErr > 0.01)
        assertTrue(
            "local correction must reduce the seam, global=$globalErr local=$localErr",
            localErr < globalErr * 0.85,
        )
        assertTrue("the local path must report itself as used", localStats.local)
        assertTrue("cells must have contributed their own gain", localStats.cellsUsed >= 8)
    }

    @Test
    fun aGradientInTheOtherDirectionIsAlsoCorrected() {
        val mask = ellipseMask()
        val target = gradientFrame(darkLeft = false)
        val image = texturedImage(0.5f)
        val stats = V2ColorMatch.Stats()
        val corrected = V2ColorMatch.match(target, 224, 224, image, mask, stats)
        // Left side of this target is bright, right is dark. The corrected output must preserve
        // that direction rather than flattening it.
        fun meanAt(x0: Int, x1: Int): Double {
            var t = 0.0
            var c = 0
            for (y in 0 until n) for (x in x0 until x1) {
                val p = y * n + x
                if (mask[p] <= 0.5f) continue
                t += corrected[p]
                c++
            }
            return if (c == 0) 0.0 else t / c
        }
        // darkLeft = false means x=0 is bright and x=223 is dark.
        assertTrue(
            "the lighting direction must survive correction: left=${meanAt(40, 90)} right=${meanAt(140, 190)}",
            meanAt(40, 90) > meanAt(140, 190),
        )
    }

    @Test
    fun anAlreadyMatchingFaceIsLeftExactlyUntouched() {
        // Gain of 1 everywhere must return the caller's own array, byte for byte. This is the
        // property that makes the correction safe to leave on.
        val mask = ellipseMask()
        val w = 224
        val flat = IntArray(w * w) { 0xff808080.toInt() }
        val image = FloatArray(3 * plane) { 128f / 255f }
        val stats = V2ColorMatch.Stats()
        val out = V2ColorMatch.match(flat, w, w, image, mask, stats)
        assertSame("an exact match must not be rewritten", image, out)
    }

    @Test
    fun aSkippedCorrectionSaysWhy() {
        // An all-zero mask means there is nothing to measure. This used to return silently, so a
        // clip could switch correction on and off with no trace in the report.
        val dark = FloatArray(plane)
        val stats = V2ColorMatch.Stats()
        val image = texturedImage(0.5f)
        val out = V2ColorMatch.match(IntArray(224 * 224) { 0xff202020.toInt() }, 224, 224, image, dark, stats)
        assertSame(image, out)
        assertFalse("nothing was corrected", stats.usable)
        assertTrue("and the reason must be recorded", stats.skippedForSamples || stats.skippedForCoverage)
    }

    @Test
    fun aClampedGainIsReportedRatherThanSilentlyApplied() {
        // Source far darker than the target: the correction wants a gain outside 0.7..1.4 and has
        // to clamp. That clamp is why some clips still show a seam, and it must be visible.
        val mask = ellipseMask()
        // Both faces need spread for a gain to exist at all: the formula matches spread. A flat
        // target gives oldSd = 0 and the correction correctly declines to guess.
        val target = IntArray(224 * 224) { i ->
            val x = i % 224; val y = i / 224
            val v = (240 + Math.sin(x * 0.3) * 12 + Math.cos(y * 0.27) * 12).toInt().coerceIn(0, 255)
            (0xff shl 24) or (v shl 16) or (v shl 8) or v
        }
        val image = texturedImage(0.05f)
        val stats = V2ColorMatch.Stats()
        V2ColorMatch.match(target, 224, 224, image, mask, stats)
        assertTrue("a correction this large must report the clamp", stats.clamped || stats.cellsClamped > 0)
    }

    @Test
    fun theMaskIsRespectedAndNothingOutsideItIsAssumed() {
        // Only the interior window contributes statistics; a wild background must not leak in.
        val mask = ellipseMask()
        val target = IntArray(224 * 224) { 0xff808080.toInt() }
        // A single absurd pixel in the corner: it is outside the ellipse and outside the
        // interior window, so it must change nothing.
        target[0] = 0xffffffff.toInt()
        val image = FloatArray(3 * plane) { 128f / 255f }
        val stats = V2ColorMatch.Stats()
        val out = V2ColorMatch.match(target, 224, 224, image, mask, stats)
        assertSame("an outside pixel cannot affect the correction", image, out)
    }

    @Test
    fun invalidInputIsStillRejected() {
        val mask = ellipseMask()
        val image = texturedImage(0.5f)
        try {
            V2ColorMatch.match(IntArray(4), 224, 224, image, mask, null)
            throw AssertionError("mismatched frame size must be rejected")
        } catch (_: IllegalArgumentException) { /* expected */ }
        try {
            V2ColorMatch.match(IntArray(224 * 224), 224, 224, FloatArray(3), mask, null)
            throw AssertionError("wrong tensor length must be rejected")
        } catch (_: IllegalArgumentException) { /* expected */ }
    }
}
