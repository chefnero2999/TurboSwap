package com.neroturbo.swap.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Frames were disappearing mid-clip. The cause: an ambiguous read (two candidates scoring
 * nearly equally) incremented the same counter as a genuine miss, so eight visible-but-unclear
 * frames declared the face lost - and with reacquisition off every following frame was skipped.
 */
class V2TrackerAmbiguityTest {

    private fun face(l: Float, t: Float, r: Float, b: Float) =
        V2FaceCandidate(l, t, r, b, FloatArray(10) { (l + r) / 2f })

    @Test fun ambiguityDoesNotCountTowardLosingTheLock() {
        val tracker = V2FaceTracker(maxMissing = 2, allowReacquire = false)
        assertNotNull(tracker.select(listOf(face(10f, 10f, 110f, 110f))))  // acquire
        repeat(6) {
            // Two equally plausible candidates: unclear, not absent.
            tracker.select(listOf(face(12f, 12f, 112f, 112f), face(15f, 15f, 115f, 115f)))
        }
        assertFalse("ambiguous reads must not declare the face lost", tracker.isLost)
        assertEquals(6L, tracker.ambiguousFrames)
    }

    @Test fun genuineMissesStillLoseTheLock() {
        val tracker = V2FaceTracker(maxMissing = 2, allowReacquire = false)
        assertNotNull(tracker.select(listOf(face(10f, 10f, 110f, 110f))))
        repeat(4) { tracker.select(emptyList()) }
        assertTrue("a repeatedly empty detector must lose the lock", tracker.isLost)
    }

    @Test fun aLostLockWithReacquireOffKeepsReturningNothing() {
        val tracker = V2FaceTracker(maxMissing = 1, allowReacquire = false)
        tracker.select(listOf(face(10f, 10f, 110f, 110f)))
        repeat(3) { tracker.select(emptyList()) }
        assertTrue(tracker.isLost)
        assertNull(tracker.select(listOf(face(10f, 10f, 110f, 110f))))
    }
}
