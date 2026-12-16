package com.neroturbo.swap.engine

/**
 * Decides whether a video frame needs a full neural swap, or can reuse the cached patch.
 *
 * Extracted from the render loop so the thresholds are testable. The rules were inline
 * booleans, which made them invisible: a single OR term could force a neural pass on every
 * frame and nothing would fail.
 *
 * The expensive truth: the render loop already has optical-flow tracking and ROI detection,
 * but the *neural swap* (identity/mask/restore inference plus a GPU blend) is the costly part.
 * If it runs on every frame the whole pipeline is that cost times frame count, and every
 * tracking optimisation below it is irrelevant. That is exactly what the shipped default did.
 */
internal object VideoKeyframePolicy {

    /** Motion is measured relative to eye distance, so it is scale-independent. */
    const val MOTION_RATIO_DEFAULT = 0.08f
    const val EXPRESSION_DELTA_DEFAULT = 0.10f

    /**
     * Motion and expression thresholds, loosened by a "skip" level.
     *
     * `skipLevel` is how many frames of reuse the hardware guard and the user's keyframe
     * setting have already agreed to. Each extra level allows proportionally more head motion
     * before spending a neural pass, because a render that reuses patches has already accepted
     * slightly softer tracking.
     */
    fun motionThreshold(skipLevel: Int): Float {
        val extra = skipLevel.coerceIn(0, 19)
        // Never looser than 4x: past that, a turning head would visibly lag the swap.
        return (MOTION_RATIO_DEFAULT * (1f + 0.35f * extra)).coerceAtMost(MOTION_RATIO_DEFAULT * 4f)
    }

    fun expressionThreshold(skipLevel: Int): Float {
        val extra = skipLevel.coerceIn(0, 19)
        return (EXPRESSION_DELTA_DEFAULT * (1f + 0.30f * extra)).coerceAtMost(EXPRESSION_DELTA_DEFAULT * 4f)
    }

    /**
     * The whole decision in one place.
     *
     * Hard triggers that must always win, regardless of settings:
     *  - no cached patch yet: there is nothing to reuse
     *  - scene cut: the cached face belongs to a different shot
     *  - identity morph: the target changes continuously by design
     *  - a forced refresh (first frame, or a patch that failed to refresh earlier)
     */
    fun needsNeuralKeyframe(
        hasCachedPatch: Boolean,
        sceneCut: Boolean,
        isMorph: Boolean,
        refreshDue: Boolean,
        motionRatio: Float,
        expressionDelta: Float,
        skipLevel: Int = 0,
    ): Boolean {
        if (!hasCachedPatch) return true
        if (sceneCut) return true
        if (isMorph) return true
        if (refreshDue) return true
        // Compare against thresholds, not against each other: a motion-only decision would
        // let a still face with a large expression change drift.
        if (motionRatio > motionThreshold(skipLevel)) return true
        if (expressionDelta > expressionThreshold(skipLevel)) return true
        return false
    }
}
