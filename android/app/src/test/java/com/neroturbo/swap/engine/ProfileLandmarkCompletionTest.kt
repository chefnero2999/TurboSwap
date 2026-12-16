package com.neroturbo.swap.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The completion engine is the one place that decides whether a turned face can be carried
 * forward. Every test here is about declining correctly: a wrong fill puts a swapped face in
 * the air, which is worse than leaving the frame unswapped.
 */
class ProfileLandmarkCompletionTest {

    private val box = ProfileLandmarkCompletion.Box(100f, 100f, 300f, 340f)

    /** A face looking straight at the camera: nose centred between the eyes. */
    private fun frontal() = floatArrayOf(
        100f, 200f,   // 0 left eye
        220f, 200f,   // 1 right eye
        160f, 240f,   // 2 nose
        120f, 300f,   // 3 left mouth
        200f, 300f,   // 4 right mouth
    )

    /** Same face, shifted right by 40 px and scaled 1.1x about its own centre. */
    private fun shiftedScaled(): FloatArray {
        val p = frontal()
        val out = FloatArray(10)
        val cx = 160f
        val cy = 240f
        for (i in 0 until 5) {
            out[i * 2] = cx + (p[i * 2] - cx) * 1.1f + 40f
            out[i * 2 + 1] = cy + (p[i * 2 + 1] - cy) * 1.1f
        }
        return out
    }

    private fun holed(source: FloatArray, vararg missing: Int): FloatArray {
        val out = source.copyOf()
        for (i in missing) {
            out[i * 2] = Float.NaN
            out[i * 2 + 1] = Float.NaN
        }
        return out
    }

    @Test
    fun `three observed points fill the two hidden ones`() {
        // A steep turn: the far mouth corner and far eye are not reported.
        val partial = holed(shiftedScaled(), 1, 4)
        assertEquals(3, ProfileLandmarkCompletion.presentIndices(partial).size)

        val result = ProfileLandmarkCompletion.complete(
            partial = partial,
            previousComplete = frontal(),
            previousBox = box,
            currentBox = ProfileLandmarkCompletion.Box(140f, 100f, 340f, 340f),
            gapMs = 66L,
            chainedFills = 0,
        )

        assertNotNull(result)
        val r = result!!
        assertEquals(listOf(1, 4), r.completed)
        // Observed points must survive untouched.
        assertEquals(partial[0], r.points[0], 0.01f)
        assertEquals(partial[4], r.points[4], 0.01f)
        // Filled points land close to where the rigid fit says they should be.
        val expected = shiftedScaled()
        assertTrue(
            "filled right eye drifted too far",
            kotlin.math.hypot(r.points[2] - expected[2], r.points[3] - expected[3]) < 6f,
        )
        assertTrue(
            "filled right mouth drifted too far",
            kotlin.math.hypot(r.points[8] - expected[8], r.points[9] - expected[9]) < 6f,
        )
        // Nothing invented should be left as NaN.
        assertTrue(r.points.all { it.isFinite() })
    }

    @Test
    fun `two observed points are not enough`() {
        val partial = holed(frontal(), 2, 3, 4)
        assertEquals(2, ProfileLandmarkCompletion.presentIndices(partial).size)
        val result = ProfileLandmarkCompletion.complete(
            partial = partial,
            previousComplete = frontal(),
            previousBox = box,
            currentBox = box,
            gapMs = 33L,
            chainedFills = 0,
        )
        assertNull("two points cannot pin a similarity transform", result)
    }

    @Test
    fun `a gap longer than the window is refused`() {
        val partial = holed(shiftedScaled(), 1, 4)
        val result = ProfileLandmarkCompletion.complete(
            partial = partial,
            previousComplete = frontal(),
            previousBox = box,
            currentBox = ProfileLandmarkCompletion.Box(140f, 100f, 340f, 340f),
            gapMs = ProfileLandmarkCompletion.MAX_GAP_MS + 1,
            chainedFills = 0,
        )
        assertNull("the pose reference is stale past the gap window", result)
    }

    @Test
    fun `the chain cap is enforced`() {
        val partial = holed(shiftedScaled(), 1, 4)
        val result = ProfileLandmarkCompletion.complete(
            partial = partial,
            previousComplete = frontal(),
            previousBox = box,
            currentBox = ProfileLandmarkCompletion.Box(140f, 100f, 340f, 340f),
            gapMs = 33L,
            chainedFills = ProfileLandmarkCompletion.MAX_CHAINED_FILLS,
        )
        assertNull("a fill may not be chained off another fill indefinitely", result)
    }

    @Test
    fun `a fit rotated beyond the limit is refused`() {
        // Rotate the observation 90 degrees about its centre: not the same head turned, so the
        // similarity fit is not allowed to explain it.
        val base = frontal()
        val rotated = FloatArray(10)
        val cx = 160f
        val cy = 240f
        for (i in 0 until 5) {
            val x = base[i * 2] - cx
            val y = base[i * 2 + 1] - cy
            rotated[i * 2] = cx - y
            rotated[i * 2 + 1] = cy + x
        }
        val result = ProfileLandmarkCompletion.complete(
            partial = holed(rotated, 1, 4),
            previousComplete = base,
            previousBox = box,
            currentBox = box,
            gapMs = 33L,
            chainedFills = 0,
        )
        assertNull("rotation past MAX_ROTATION_DEG must not be explained away", result)
    }

    @Test
    fun `a mirrored fit is refused`() {
        // Mirror the observation across x: the fit would need a negative scale.
        val base = frontal()
        val mirrored = FloatArray(10)
        for (i in 0 until 5) {
            mirrored[i * 2] = 320f - base[i * 2]
            mirrored[i * 2 + 1] = base[i * 2 + 1]
        }
        val result = ProfileLandmarkCompletion.complete(
            partial = holed(mirrored, 0, 3),
            previousComplete = base,
            previousBox = box,
            currentBox = box,
            gapMs = 33L,
            chainedFills = 0,
        )
        assertNull("a mirrored landmark set is a different face", result)
    }

    @Test
    fun `a box that jumped across the frame is refused`() {
        val partial = holed(shiftedScaled(), 1, 4)
        val result = ProfileLandmarkCompletion.complete(
            partial = partial,
            previousComplete = frontal(),
            previousBox = box,
            currentBox = ProfileLandmarkCompletion.Box(900f, 600f, 1100f, 840f),
            gapMs = 33L,
            chainedFills = 0,
        )
        assertNull("a distant box is a different face or a cut", result)
    }

    @Test
    fun `a complete observation is passed back to the caller`() {
        val result = ProfileLandmarkCompletion.complete(
            partial = frontal(),
            previousComplete = frontal(),
            previousBox = box,
            currentBox = box,
            gapMs = 33L,
            chainedFills = 0,
        )
        assertNull("nothing to complete; the caller should use what it observed", result)
    }

    @Test
    fun `yaw proxy grows as the nose leaves the eye midpoint`() {
        val centred = ProfileLandmarkCompletion.estimateYaw(frontal())
        val turned = floatArrayOf(
            100f, 200f,
            220f, 200f,
            205f, 240f,   // nose pushed toward the right eye
            120f, 300f,
            200f, 300f,
        )
        val yaw = ProfileLandmarkCompletion.estimateYaw(turned)
        assertTrue("nose offset must move the proxy off centre", kotlin.math.abs(centred) < 3f)
        assertTrue("a turned nose must read as a bigger angle", yaw > centred + 15f)
        assertTrue("the proxy is bounded", kotlin.math.abs(yaw) <= 80f)
    }

    @Test
    fun `yaw is zero when the eyes or nose are missing`() {
        assertEquals(0f, ProfileLandmarkCompletion.estimateYaw(holed(frontal(), 2)), 0.001f)
    }

    @Test
    fun `partialFrom keeps observations and never clamps`() {
        // 500x500 frame; the right mouth is reported off-frame and must stay missing.
        val p = ProfileLandmarkCompletion.partialFrom(
            eyeL = 100f to 200f,
            eyeR = 220f to 200f,
            nose = Float.NaN to 240f,
            mouthL = 120f to 300f,
            mouthR = 560f to 300f,
            width = 500,
            height = 500,
        )
        assertEquals(listOf(0, 1, 3), ProfileLandmarkCompletion.presentIndices(p))
        assertTrue(p[4].isNaN() && p[5].isNaN())
        // A non-finite nose must stay missing rather than be written as 0,0.
        assertTrue("a non-finite coordinate is missing, not zero", p[4].isNaN() && p[5].isNaN())
        // The observed left mouth is untouched.
        assertEquals(120f, p[6], 0.001f)
        assertEquals(300f, p[7], 0.001f)
    }
}
