package com.neroturbo.swap.v2

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** The picked-face mode of V2FaceTracker. Coordinates are pixels of a 1000 px wide frame. */
class V2FaceTrackerSeedTest {
    private val frameW = 1000f

    /** A face centred at (cx, cy) with eye distance [eye] pixels. */
    private fun face(cx: Float, cy: Float, eye: Float): V2FaceCandidate {
        val h = eye / 2f
        val pts = floatArrayOf(
            cx - h, cy - eye * 0.2f,
            cx + h, cy - eye * 0.2f,
            cx, cy + eye * 0.2f,
            cx - eye * 0.3f, cy + eye * 0.6f,
            cx + eye * 0.3f, cy + eye * 0.6f,
        )
        return V2FaceCandidate(cx - eye * 0.6f, cy - eye * 0.8f, cx + eye * 0.6f, cy + eye * 0.8f, pts)
    }

    /** The picked face above, in frame-width units: centre (0.3, 0.4), eye distance 0.1. */
    private val seed = floatArrayOf(0.25f, 0.38f, 0.35f, 0.38f, 0.30f, 0.42f, 0.27f, 0.46f, 0.33f, 0.46f)

    @Test
    fun picksTheChosenFaceNotTheLargest() {
        val t = V2FaceTracker(maxMissing = 8, allowReacquire = true, seedWidthUnits = seed)
        val big = face(700f, 400f, 180f)
        val picked = face(300f, 400f, 100f)
        assertSame(picked, t.select(listOf(big, picked), frameW))
    }

    @Test
    fun waitsWhilePickedFaceIsAbsentThenLocks() {
        val t = V2FaceTracker(maxMissing = 8, allowReacquire = true, seedWidthUnits = seed)
        val big = face(700f, 400f, 180f)
        val picked = face(300f, 400f, 100f)
        // Only the other person is in view: nothing is swapped and nobody else is locked.
        assertNull(t.select(listOf(big), frameW))
        assertSame(picked, t.select(listOf(big, picked), frameW))
    }

    @Test
    fun reacquiresThePickedFaceAfterALoss() {
        val t = V2FaceTracker(maxMissing = 2, allowReacquire = true, seedWidthUnits = seed)
        val other = face(700f, 400f, 180f)
        val picked = face(300f, 400f, 100f)
        assertSame(picked, t.select(listOf(picked), frameW))
        repeat(3) { assertNull(t.select(listOf(other), frameW)) } // more than maxMissing: lost
        assertSame(picked, t.select(listOf(picked, other), frameW))
    }

    @Test
    fun withoutAPickTheLargestFaceIsStillChosen() {
        val t = V2FaceTracker()
        val small = face(300f, 400f, 100f)
        val big = face(700f, 400f, 180f)
        assertSame(big, t.select(listOf(small, big), frameW))
    }
}
