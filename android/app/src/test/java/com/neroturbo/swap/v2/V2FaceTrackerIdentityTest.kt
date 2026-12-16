package com.neroturbo.swap.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hard lock on V2: the picked person is matched by ArcFace identity, not by position. */
class V2FaceTrackerIdentityTest {

    /** A face centred at (cx, cy), eye distance 100 px, frame 1000 px wide. */
    private fun face(cx: Float, cy: Float): V2FaceCandidate {
        val pts = floatArrayOf(
            cx - 50f, cy - 20f,
            cx + 50f, cy - 20f,
            cx, cy + 20f,
            cx - 30f, cy + 60f,
            cx + 30f, cy + 60f,
        )
        return V2FaceCandidate(cx - 80f, cy - 80f, cx + 80f, cy + 110f, pts)
    }

    private val picked = floatArrayOf(1f, 0f, 0f, 0f)
    private val stranger = floatArrayOf(0f, 1f, 0f, 0f)
    private val pickedLater = floatArrayOf(0.94f, 0.34f, 0f, 0f)
    private val seedUnits = floatArrayOf(0.25f, 0.4f, 0.35f, 0.4f, 0.3f, 0.46f, 0.27f, 0.52f, 0.33f, 0.52f)

    @Test
    fun identityPicksThePickedPersonEvenWhenAnotherFaceIsNearerTheSeed() {
        val t = V2FaceTracker(seedEmbedding = picked, seedWidthUnits = seedUnits)
        val strangerAtSeed = face(300f, 400f)
        val pickedFarAway = face(800f, 400f)
        val hit = t.select(listOf(strangerAtSeed, pickedFarAway), 1000f, listOf(stranger, picked))
        assertEquals(pickedFarAway, hit)
        assertTrue(t.lastSimilarity > 0.99)
    }

    @Test
    fun strangerWhereThePickedPersonStoodIsNeverSwapped() {
        // The reported failure: the picked person has left; someone else stands in their place.
        val t = V2FaceTracker(seedEmbedding = picked, seedWidthUnits = seedUnits)
        assertNotNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(picked)))
        repeat(300) { frame ->
            assertNull("frame $frame", t.select(listOf(face(300f, 400f)), 1000f, listOf(stranger)))
        }
        assertTrue(t.lastSimilarity.isNaN())
        assertEquals(300L, t.identityMisses)
    }

    @Test
    fun lockResumesWhenThePickedPersonComesBackAtAnotherPosition() {
        val t = V2FaceTracker(seedEmbedding = picked)
        assertNotNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(picked)))
        assertNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(stranger)))
        val back = face(700f, 200f)
        assertEquals(back, t.select(listOf(face(300f, 400f), back), 1000f, listOf(stranger, pickedLater)))
    }

    @Test
    fun noEmbeddingsMeansNoSwap() {
        val t = V2FaceTracker(seedEmbedding = picked)
        assertNull(t.select(listOf(face(300f, 400f)), 1000f, null))
        assertNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(null)))
    }

    @Test
    fun belowThresholdIsNotTheLockedPerson() {
        val t = V2FaceTracker(seedEmbedding = picked)
        val weak = floatArrayOf(0.2f, 0.98f, 0f, 0f)
        assertNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(weak)))
    }

    @Test
    fun withoutAnEmbeddingTheTrackerKeepsTheGeometryRules() {
        val t = V2FaceTracker(seedWidthUnits = seedUnits)
        assertEquals(false, t.hasIdentity)
        assertNotNull(t.select(listOf(face(300f, 400f), face(800f, 400f)), 1000f))
    }

    // ---- gallery of looks (turns and lighting) ----

    /** A look 37 degrees from the picked person: cosine 0.80 with them, learnable. */
    private val profile = floatArrayOf(0.8f, 0.6f, 0f, 0f)
    /** Turned further: 0.34 to the picked face (below IDENTITY_MIN), 0.84 to the profile look. */
    private val turned = floatArrayOf(0.342f, 0.9397f, 0f, 0f)

    @Test
    fun turnedFaceMatchesThroughALearnedLook() {
        val t = V2FaceTracker(seedEmbedding = picked)
        assertNotNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(profile)))
        assertEquals(2, t.lookCount)
        val turnedFace = face(600f, 300f)
        assertEquals(turnedFace, t.select(listOf(turnedFace), 1000f, listOf(turned)))
    }

    @Test
    fun strangerResemblingOnlyALearnedLookIsRejected() {
        val t = V2FaceTracker(seedEmbedding = picked)
        assertNotNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(profile)))
        // Matches the learned profile at 0.8, but the picked person at 0.0.
        assertNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(stranger)))
    }

    @Test
    fun weakMatchDoesNotTeachANewLook() {
        val t = V2FaceTracker(seedEmbedding = picked)
        val weakButMatching = floatArrayOf(0.4f, 0.9165f, 0f, 0f)
        assertNotNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(weakButMatching)))
        assertEquals(1, t.lookCount)
    }

    @Test
    fun galleryIsBoundedAndKeepsThePickedFace() {
        val origin = FloatArray(16).also { it[0] = 1f }
        val t = V2FaceTracker(seedEmbedding = origin)
        for (k in 1..14) {
            val look = FloatArray(16).also { it[0] = 0.7f; it[k] = 0.714f }
            assertNotNull("look $k", t.select(listOf(face(300f, 400f)), 1000f, listOf(look)))
        }
        assertEquals(V2FaceTracker.MAX_LOOKS, t.lookCount)
        assertNotNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(origin)))
    }

    @Test
    fun everyPickedFaceIsLockedAndAStrangerIsNot() {
        val second = floatArrayOf(0f, 0f, 1f, 0f)
        val t = V2FaceTracker(seedEmbeddings = listOf(picked, second), seedWidthUnits = seedUnits)
        val secondFace = face(800f, 400f)
        assertEquals(secondFace, t.select(listOf(face(300f, 400f), secondFace), 1000f, listOf(stranger, second)))
        assertNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(stranger)))
        assertEquals(2, t.lookCount)
    }

    @Test
    fun countsFramesWhereArcFaceProducedNoEmbedding() {
        val t = V2FaceTracker(seedEmbeddings = listOf(picked))
        assertNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(null)))
        assertNull(t.select(listOf(face(300f, 400f)), 1000f, null))
        assertEquals(2L, t.noEmbeddingFrames)
        assertEquals(-1.0, t.bestIdentitySimilarity, 1e-9)
    }

    @Test
    fun recordsTheClosestLockedFaceEvenWhenBelowThreshold() {
        val t = V2FaceTracker(seedEmbeddings = listOf(picked))
        val weak = floatArrayOf(0.2f, 0.98f, 0f, 0f)
        assertNull(t.select(listOf(face(300f, 400f)), 1000f, listOf(weak)))
        assertEquals(0.2, t.bestIdentitySimilarity, 1e-6)
        assertEquals(0L, t.noEmbeddingFrames)
    }
}
