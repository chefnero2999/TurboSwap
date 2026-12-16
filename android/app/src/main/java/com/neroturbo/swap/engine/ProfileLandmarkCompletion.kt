package com.neroturbo.swap.engine

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Completes a five-point set when a turned face hides some of it.
 *
 * ## Why this exists
 *
 * At a profile or three-quarter angle, ML Kit usually returns only the landmarks on the visible
 * side: both eyes, or one eye plus the nose, and often neither mouth corner. Both render paths
 * demanded all five points and returned "no face" otherwise. So the strictest checks were not a
 * safety net — they were the reason a turned head stopped being swapped at all.
 *
 * ## What it does, and deliberately does not do
 *
 * It fits a similarity transform from the points that *are* present this frame to the last
 * complete set, and carries the missing ones forward through that transform. That is honest
 * geometry: it assumes the head moved rigidly, which is true between two adjacent video frames
 * and false across a cut. So it refuses rather than guesses when:
 *
 *  - fewer than three points are present (two points cannot separate rotation from scale)
 *  - the implied scale leaves 0.80..1.25
 *  - the implied rotation exceeds [MAX_ROTATION_DEG]
 *  - the fit residual is large relative to eye distance (the rigid assumption broke)
 *  - the face box jumped or resized implausibly
 *  - too much time passed, or too many fills have chained
 *
 * The last rule matters: without it, a face that turns away for two seconds comes back with
 * geometry extrapolated from a stale pose. The caller resets instead, which looks like the swap
 * briefly stopping — correct, and honest.
 *
 * ## What it is not
 *
 * Not face recognition, not identity tracking, and not a profile detector. It cannot recover a
 * face ML Kit never saw at all; it only fills gaps in one it did see. [Result.yawDeg] is an
 * estimate for reporting and for limiting, not a measurement.
 */
object ProfileLandmarkCompletion {

    /** Below three points the transform has more unknowns than constraints. */
    const val MIN_PRESENT = 3

    /** A turned head may stay partly visible for a while; this allows the fill to ride with it. */
    const val MAX_GAP_MS = 1500L

    /** Fills may chain, but not indefinitely: two keeps the error from compounding. */
    const val MAX_CHAINED_FILLS = 3

    const val MAX_ROTATION_DEG = 30.0
    const val MIN_SCALE = 0.80
    const val MAX_SCALE = 1.25

    /** Residual allowed, as a fraction of eye distance. */
    const val MAX_RESIDUAL = 0.16

    /** Box match thresholds. A turned head changes the box, so these are looser than a blink's. */
    const val MIN_BOX_IOU = 0.35
    const val BOX_AREA_RANGE_LOW = 0.55
    const val BOX_AREA_RANGE_HIGH = 1.80

    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val area: Float get() = max(0f, width) * max(0f, height)
        fun valid(): Boolean =
            listOf(left, top, right, bottom).all { it.isFinite() } && width > 1f && height > 1f
    }

    data class Result(
        /** Full five points, newly owned. */
        val points: FloatArray,
        /** Indices 0..4 that were invented rather than observed. */
        val completed: List<Int>,
        /** Rough yaw estimate in degrees, from the nose's offset from the eye midpoint. */
        val yawDeg: Float,
    )

    /** True when this point pair is missing rather than merely out of frame. */
    fun isMissing(points: FloatArray, index: Int): Boolean {
        val x = points[index * 2]
        val y = points[index * 2 + 1]
        return x.isNaN() || y.isNaN()
    }

    fun presentIndices(points: FloatArray): List<Int> =
        (0 until 5).filter { !isMissing(points, it) }

    /**
     * Builds a five-point array with NaN pairs for landmarks ML Kit could not supply.
     * Anything non-finite or outside the frame is treated as missing, not clamped: a clamped
     * point is a fabricated one.
     */
    fun partialFrom(
        eyeL: Pair<Float, Float>?,
        eyeR: Pair<Float, Float>?,
        nose: Pair<Float, Float>?,
        mouthL: Pair<Float, Float>?,
        mouthR: Pair<Float, Float>?,
        width: Int,
        height: Int,
    ): FloatArray {
        val out = FloatArray(10) { Float.NaN }
        fun put(i: Int, p: Pair<Float, Float>?) {
            if (p == null) return
            val (x, y) = p
            if (!x.isFinite() || !y.isFinite()) return
            if (x < 0f || y < 0f || x >= width || y >= height) return
            out[i * 2] = x
            out[i * 2 + 1] = y
        }
        put(0, eyeL); put(1, eyeR); put(2, nose); put(3, mouthL); put(4, mouthR)
        return out
    }

    /**
     * Nose-to-eye-midpoint offset, normalised by eye distance, expressed as a yaw estimate.
     *
     * At a pure profile the nose sits far to one side of the eye midpoint; facing forward it
     * sits almost between the eyes. This is a monotonic proxy, not a calibrated angle, which is
     * why it is reported and bounded rather than used as a measurement.
     */
    fun estimateYaw(points: FloatArray): Float {
        if (points.size != 10) return 0f
        if (isMissing(points, 0) || isMissing(points, 1) || isMissing(points, 2)) return 0f
        val eyeD = hypot((points[2] - points[0]).toDouble(), (points[3] - points[1]).toDouble())
        if (eyeD < 1.0) return 0f
        val midX = (points[0] + points[2]) / 2.0
        val offset = (points[4] - midX) / eyeD
        val yaw = atan2(offset * 2.2, 1.0) * 180.0 / Math.PI
        return yaw.toFloat().coerceIn(-80f, 80f)
    }

    private fun matches(old: Box, new: Box): Boolean {
        if (!old.valid() || !new.valid()) return false
        val ratio = new.area / old.area
        if (ratio < BOX_AREA_RANGE_LOW || ratio > BOX_AREA_RANGE_HIGH) return false
        val ix = max(0f, min(old.right, new.right) - max(old.left, new.left))
        val iy = max(0f, min(old.bottom, new.bottom) - max(old.top, new.top))
        val inter = ix * iy
        val iou = inter / (old.area + new.area - inter)
        val dx = ((new.left + new.right) - (old.left + old.right)) / 2f
        val dy = ((new.top + new.bottom) - (old.top + old.bottom)) / 2f
        val diag = hypot(old.width.toDouble(), old.height.toDouble()).toFloat()
        if (diag < 1f) return false
        return iou >= MIN_BOX_IOU && hypot(dx.toDouble(), dy.toDouble()) / diag <= 0.35
    }

    /**
     * Completes [partial] using [previousComplete] as the reference pose.
     *
     * Returns null whenever the result would be a guess rather than a rigid carry-forward. The
     * caller must treat null as "no face this frame" and reset its own tracking state.
     */
    fun complete(
        partial: FloatArray,
        previousComplete: FloatArray?,
        previousBox: Box?,
        currentBox: Box?,
        gapMs: Long,
        chainedFills: Int,
    ): Result? {
        if (partial.size != 10) return null
        if (previousComplete == null || previousComplete.size != 10) return null
        if (previousComplete.indices.any { !previousComplete[it].isFinite() }) return null
        if (gapMs < 0 || gapMs > MAX_GAP_MS) return null
        if (chainedFills >= MAX_CHAINED_FILLS) return null

        val present = presentIndices(partial)
        if (present.size < MIN_PRESENT) return null
        if (present.size == 5) return null  // nothing to do; caller should use the observation

        if (previousBox != null && currentBox != null && !matches(previousBox, currentBox)) return null

        val oldEye = hypot(
            (previousComplete[2] - previousComplete[0]).toDouble(),
            (previousComplete[3] - previousComplete[1]).toDouble(),
        )
        if (oldEye < 2.0) return null

        // Centroids of the shared points, in previous and current coordinates.
        var px = 0.0; var py = 0.0; var cx = 0.0; var cy = 0.0
        for (i in present) {
            px += previousComplete[i * 2]; py += previousComplete[i * 2 + 1]
            cx += partial[i * 2]; cy += partial[i * 2 + 1]
        }
        px /= present.size; py /= present.size; cx /= present.size; cy /= present.size

        var denom = 0.0; var dot = 0.0; var cross = 0.0
        for (i in present) {
            val x = previousComplete[i * 2] - px
            val y = previousComplete[i * 2 + 1] - py
            val u = partial[i * 2] - cx
            val v = partial[i * 2 + 1] - cy
            denom += x * x + y * y
            dot += x * u + y * v
            cross += x * v - y * u
        }
        if (denom <= 1e-8) return null
        val a = dot / denom
        val b = cross / denom
        val scale = hypot(a, b)
        if (scale < MIN_SCALE || scale > MAX_SCALE) return null
        if (a <= 0.0) return null  // a mirrored fit is a different face, not the same one turned
        val rotation = abs(atan2(b, a)) * 180.0 / Math.PI
        if (rotation > MAX_ROTATION_DEG) return null

        var error = 0.0
        for (i in present) {
            val x = previousComplete[i * 2] - px
            val y = previousComplete[i * 2 + 1] - py
            val gx = cx + a * x - b * y
            val gy = cy + b * x + a * y
            val dx = gx - partial[i * 2]
            val dy = gy - partial[i * 2 + 1]
            error += dx * dx + dy * dy
        }
        if (sqrt(error / present.size) / oldEye > MAX_RESIDUAL) return null

        val out = FloatArray(10)
        for (i in 0 until 5) {
            val x = previousComplete[i * 2] - px
            val y = previousComplete[i * 2 + 1] - py
            out[i * 2] = (cx + a * x - b * y).toFloat()
            out[i * 2 + 1] = (cy + b * x + a * y).toFloat()
        }
        // Observed points always win over the fit, even where the fit disagreed slightly.
        for (i in present) {
            out[i * 2] = partial[i * 2]
            out[i * 2 + 1] = partial[i * 2 + 1]
        }
        if (out.any { !it.isFinite() }) return null

        val filled = (0 until 5).filter { it !in present }
        return Result(points = out, completed = filled, yawDeg = estimateYaw(out))
    }
}
