package com.neroturbo.swap.v2

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Experimental One-Euro low-pass filter for five-point landmarks. Geometry guards
 * reset on large changes, but cannot reliably detect a different person. Uses video
 * timestamps and resets on missing faces, long gaps or broken geometry. Smoothing
 * can lag movement or introduce artifacts; the caller owns/clears returned arrays.
 */
internal class V2LandmarkSmoother(
    private val minCutoffHz: Double = 1.0,
    private val beta: Double = 0.01,
    private val derivativeCutoffHz: Double = 1.0,
    private val maxGapUs: Long = 500_000L,
) {
    init {
        require(minCutoffHz.isFinite() && minCutoffHz > 0 && beta.isFinite() && beta >= 0 &&
            derivativeCutoffHz.isFinite() && derivativeCutoffHz > 0 && maxGapUs > 0)
    }
    private var previousTimeUs: Long? = null
    private val raw = DoubleArray(10)
    private val filtered = DoubleArray(10)
    private val derivative = DoubleArray(10)
    fun reset() {
        previousTimeUs = null; raw.fill(0.0); filtered.fill(0.0); derivative.fill(0.0)
    }
    private fun alpha(cutoff: Double, dt: Double): Double {
        val x = 2.0 * PI * cutoff * dt
        return x / (x + 1.0)
    }
    /** Sudden jumps/scale changes must not be blended across faces or cuts. This
     * geometry gate cannot detect impostors in the same position. */
    private fun isDiscontinuous(points: FloatArray): Boolean {
        val previousEye = hypot(raw[2] - raw[0], raw[3] - raw[1])
        val currentEye = hypot((points[2] - points[0]).toDouble(), (points[3] - points[1]).toDouble())
        if (previousEye < 2.0 || currentEye < 2.0) return true
        val ratio = currentEye / previousEye
        if (ratio < .65 || ratio > 1.5) return true
        var squared = 0.0
        for (i in points.indices) {
            val delta = points[i].toDouble() - raw[i]
            squared += delta * delta
        }
        return sqrt(squared / 5.0) / previousEye > .65
    }
    fun filter(points: FloatArray, ptsUs: Long): FloatArray {
        require(points.size == 10 && points.all { it.isFinite() } && ptsUs >= 0)
        V2Alignment.affine(points) // Reject broken inputs before altering state.
        val oldTime = previousTimeUs
        if (oldTime == null || ptsUs <= oldTime || ptsUs - oldTime > maxGapUs || isDiscontinuous(points)) {
            reset()
            for (i in points.indices) { raw[i] = points[i].toDouble(); filtered[i] = raw[i] }
            previousTimeUs = ptsUs
            return points.copyOf()
        }
        val dt = (ptsUs - oldTime) / 1_000_000.0
        val derivativeAlpha = alpha(derivativeCutoffHz, dt)
        val output = FloatArray(10)
        for (i in points.indices) {
            val value = points[i].toDouble()
            val change = (value - raw[i]) / dt
            derivative[i] += derivativeAlpha * (change - derivative[i])
            val cutoff = minCutoffHz + beta * abs(derivative[i])
            filtered[i] += alpha(cutoff, dt) * (value - filtered[i])
            raw[i] = value
            output[i] = filtered[i].toFloat()
        }
        previousTimeUs = ptsUs
        try { V2Alignment.affine(output) }
        catch (_: IllegalArgumentException) {
            output.fill(0f); reset(); return filter(points, ptsUs)
        }
        return output
    }
}
