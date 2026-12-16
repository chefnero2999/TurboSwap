package com.neroturbo.swap.v2

import kotlin.math.max
import kotlin.math.roundToInt

/** Display-independent detector input sizing and conversion back to upright frame coordinates. */
internal object V2DetectorScale {
    /**
     * Ceiling for the frame handed to the detector when the "experimental small input" option
     * is on.
     *
     * 480 was the old value and it is the likeliest cause of V2 landmarks looking loose: a
     * 1080p frame is scaled to 480, so a face occupying 15% of the frame arrives at about
     * 72 square pixels of detail. ML Kit can still technically find it, but the five points
     * land imprecisely, and every later stage inherits that error while the swap model runs at
     * full quality -- cheap detection, poor result.
     *
     * 640 restores most of that detail at 1.8x the detector pixels, which is a small share of
     * total render time. Below this the model cost dominates; above it, detection starts to
     * dominate for no gain.
     */
    const val maxExperimentalSide = 640
    fun size(width: Int, height: Int, enabled: Boolean): Pair<Int, Int> {
        require(width > 0 && height > 0)
        val largest = max(width, height)
        if (!enabled || largest <= maxExperimentalSide) return width to height
        val factor = maxExperimentalSide.toDouble() / largest
        return (width * factor).roundToInt().coerceAtLeast(1) to
            (height * factor).roundToInt().coerceAtLeast(1)
    }
    fun x(value: Float, originalWidth: Int, detectorWidth: Int): Float = if (originalWidth == detectorWidth) value else value * (originalWidth.toFloat() / detectorWidth)
    fun y(value: Float, originalHeight: Int, detectorHeight: Int): Float = if (originalHeight == detectorHeight) value else value * (originalHeight.toFloat() / detectorHeight)
}
