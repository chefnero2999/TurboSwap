package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2FaceTrackerTest {
    private fun face(x: Float, y: Float, size: Float) = V2FaceCandidate(x, y, x + size, y + size, FloatArray(10) { 1f })

    @Test fun locksLargestThenMaintainsContinuityInsteadOfSwitchingToLargerDistantFace() {
        val tracker = V2FaceTracker()
        val chosen = face(0f, 0f, 60f)
        assertSame(chosen, tracker.select(listOf(face(200f, 0f, 30f), chosen)))
        val moved = face(5f, 2f, 60f)
        assertSame(moved, tracker.select(listOf(face(200f, 0f, 120f), moved)))
    }
    @Test fun repeatedMissesPassThroughAndLoseTheLock() {
        // Ambiguity used to be folded into this path, which is what let two ambiguous reads
        // exhaust the miss budget and drop the tracker. It is now a separate counter, covered
        // by sustainedAmbiguityAloneEventuallyLosesTheLock below.
        val tracker = V2FaceTracker(maxMissing = 2)
        tracker.select(listOf(face(0f, 0f, 80f)))
        assertNull(tracker.select(emptyList()))
        assertNull(tracker.select(emptyList()))
        assertNull(tracker.select(emptyList()))
        assertTrue(tracker.isLost)
        assertNull(tracker.select(listOf(face(0f, 0f, 80f))))
    }
    @Test fun sustainedAmbiguityHoldsTheChosenFaceInsteadOfBlinking() {
        // Two near-tied candidates used to return null, and a null means "skip the swap and
        // encode the original frame" - so a scene sitting on the tie threshold alternated
        // swapped/unswapped and blinked. Ambiguous frames now stay on the previously chosen
        // face for as long as one is still plausible, however long the tie lasts.
        val tracker = V2FaceTracker(maxMissing = 2)
        tracker.select(listOf(face(1f, 0f, 80f), face(2f, 0f, 80f)))
        repeat(20) {
            assertNotNull(
                "an ambiguous frame must still return a face, not skip the swap",
                tracker.select(listOf(face(1f, 0f, 80f), face(2f, 0f, 80f))),
            )
        }
        assertFalse("ambiguity is not absence; it must not spend the miss budget", tracker.isLost)
        // Absence is still absence, so the lock still gives up on real misses.
        repeat(3) { tracker.select(emptyList()) }
        assertTrue("real misses must still lose the lock", tracker.isLost)
        assertNull(tracker.select(listOf(face(1f, 0f, 80f))))
    }
    @Test fun reacquiresCloseFaceBeforeMissingLimitButNotFarOrInvalidCandidate() {
        val tracker = V2FaceTracker(maxMissing = 3)
        tracker.select(listOf(face(10f, 10f, 50f)))
        assertNull(tracker.select(listOf(face(400f, 400f, 50f))))
        val invalid = V2FaceCandidate(Float.NaN, 0f, 10f, 10f, FloatArray(10))
        assertNull(tracker.select(listOf(invalid)))
        val next = face(14f, 10f, 50f)
        assertSame(next, tracker.select(listOf(next)))
        assertFalse(tracker.isLost)
    }
    @Test fun optedInReacquisitionRetriesButRejectsAmbiguousCandidates() {
        val tracker = V2FaceTracker(maxMissing = 1, allowReacquire = true)
        tracker.select(listOf(face(0f, 0f, 50f)))
        assertNull(tracker.select(emptyList()))
        assertNull(tracker.select(emptyList()))
        assertTrue(tracker.isLost)
        assertNull(tracker.select(listOf(face(0f, 0f, 50f), face(200f, 0f, 50f))))
        assertTrue(tracker.isLost)
        val returnFace = face(6f, 0f, 50f)
        assertSame(returnFace, tracker.select(listOf(returnFace)))
        assertFalse(tracker.isLost)
    }
    @Test fun noInitialFaceDoesNotSelectRandomPersonOrLoseLock() {
        val tracker = V2FaceTracker(maxMissing = 1)
        repeat(20) { assertNull(tracker.select(emptyList())) }
        assertFalse(tracker.isLost)
        val first = face(0f, 0f, 30f)
        assertSame(first, tracker.select(listOf(first)))
    }
}
