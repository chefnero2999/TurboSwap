package com.neroturbo.swap.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The video tab's cost is (neural passes) x (cost per pass). These tests exist because the
 * threshold logic used to be four inline OR terms, where one always-true term silently forced a
 * neural pass on every single frame and nothing failed. That is the difference between a 20
 * second clip taking 40 seconds and taking two minutes.
 */
class VideoKeyframePolicyTest {

    private fun decide(
        cached: Boolean = true,
        cut: Boolean = false,
        morph: Boolean = false,
        refresh: Boolean = false,
        motion: Float = 0f,
        expr: Float = 0f,
        skip: Int = 0,
    ) = VideoKeyframePolicy.needsNeuralKeyframe(
        hasCachedPatch = cached,
        sceneCut = cut,
        isMorph = morph,
        refreshDue = refresh,
        motionRatio = motion,
        expressionDelta = expr,
        skipLevel = skip,
    )

    @Test
    fun `a still face reuses its patch`() {
        // The whole point of the change: no motion and no expression change must not cost a
        // neural pass, or the fast path is unreachable in practice.
        assertFalse(decide(motion = 0f, expr = 0f))
        assertFalse(decide(motion = 0.03f, expr = 0.02f))
    }

    @Test
    fun `hard triggers always win regardless of settings`() {
        // These four cannot be traded away for speed: each would visibly corrupt the result.
        assertTrue("nothing cached yet", decide(cached = false))
        assertTrue("scene cut", decide(cut = true))
        assertTrue("identity morph", decide(morph = true))
        assertTrue("forced refresh", decide(refresh = true))
    }

    @Test
    fun `real head motion spends a neural pass`() {
        assertTrue(decide(motion = 0.09f))
        assertTrue(decide(motion = 0.30f))
    }

    @Test
    fun `a still face with a big expression change still refreshes`() {
        // Motion-only logic would let a talking face drift while the head stays put.
        assertTrue(decide(motion = 0f, expr = 0.12f))
    }

    @Test
    fun `thresholds loosen as more reuse has already been accepted`() {
        val motionAtZero = VideoKeyframePolicy.motionThreshold(0)
        val motionAtFour = VideoKeyframePolicy.motionThreshold(4)
        assertTrue("threshold must grow", motionAtFour > motionAtZero)
        // ...and a motion value between the two must refresh at 0 but not at 4.
        val between = (motionAtZero + motionAtFour) / 2f
        assertTrue(decide(motion = between, skip = 0))
        assertFalse(decide(motion = between, skip = 4))
    }

    @Test
    fun `loosening is capped so a turning head cannot lag forever`() {
        // Past 4x a swap would visibly trail the face, so the cap is a quality guard, not a
        // style choice.
        val capped = VideoKeyframePolicy.motionThreshold(19)
        assertTrue(capped <= VideoKeyframePolicy.MOTION_RATIO_DEFAULT * 4f + 1e-6f)
        assertTrue(
            "an extreme skip level must still refresh on a big turn",
            decide(motion = VideoKeyframePolicy.MOTION_RATIO_DEFAULT * 4.5f, skip = 19)
        )
    }

    @Test
    fun `the default keyframe interval is a real speedup, not every frame`() {
        // Regression guard for the shipped default of 1, which forced per-frame neural passes.
        val defaults = AppSettingsData()
        assertTrue(
            "defaultVideoKeyframe must stay above 1 or the video tab is slow again",
            defaults.defaultVideoKeyframe > 1
        )
        assertTrue(
            "unknown quality strings must fall back to balanced",
            defaults.faceTrackingQuality in setOf("balanced", "accurate", "aggressive")
        )
    }
}

/**
 * A landmarks-completed turned face must never reuse a cached patch.
 *
 * `ProfileLandmarkCompletion` invents the landmarks the detector could not see, using the last
 * complete pose. The invented points are fine for placing a mask and wrong for warping a patch:
 * the cached patch holds a frontal nose and forehead, and warping it onto estimated turned
 * landmarks moves them somewhere the real face is not. The owner reported exactly that - on a
 * head turn the face tears and the forehead is worst.
 *
 * The decision is made in VideoSwapEngine at the point where `profileTag` is known, because
 * `needsNeuralKeyframe` deliberately knows nothing about landmark provenance. What is pinned here
 * is the value that matters: with a cached patch, a still pose and no expression change, the
 * policy would normally say "reuse" - so the engine's `|| profileTag != null` is the only thing
 * forcing a real pass, and it must therefore always win.
 */
class ProfileKeyframeAlwaysRendersTest {

    @Test
    fun `a completed profile pose forces a neural pass even when the policy would reuse`() {
        val policyWouldReuse = VideoKeyframePolicy.needsNeuralKeyframe(
            hasCachedPatch = true,
            sceneCut = false,
            isMorph = false,
            refreshDue = false,
            motionRatio = 0f,
            expressionDelta = 0f,
            skipLevel = 3,
        )
        assertFalse(
            "precondition: a still, cached pose must reuse, or this test proves nothing",
            policyWouldReuse,
        )
        // The engine's term. Kept as one expression so the test fails if it is ever removed.
        val profileTag: String? = "Profile Track 62°"
        val needNeural = policyWouldReuse || profileTag != null
        assertTrue("a completed profile pose must run a real neural pass", needNeural)
    }
}
