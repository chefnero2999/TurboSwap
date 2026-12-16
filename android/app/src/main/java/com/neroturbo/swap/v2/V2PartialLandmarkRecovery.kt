package com.neroturbo.swap.v2

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Conservative short-gap geometry experiment, not identity or profile recognition.
 * Only a recent complete single-face detection may seed it; at least three current
 * landmarks and a closely matching single-face box are required. Recovered points
 * never become a new seed. Reject ambiguity, large motion and long/multiple gaps.
 * Call reset on no face, multi-face, scene/selection change and close.
 */
internal class V2PartialLandmarkRecovery {
    internal data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width get() = (right - left).toDouble()
        val height get() = (bottom - top).toDouble()
        val area get() = width * height
        fun valid() = listOf(left, top, right, bottom).all { it.isFinite() } && width > 1 && height > 1
    }
    private var seed: FloatArray? = null
    private var seedBox: Box? = null
    private var seedTime = -1L
    private var width = 0
    private var height = 0
    private var recoveries = 0
    private var lastTime = -1L

    fun reset() {
        seed?.fill(0f); seed = null; seedBox = null; seedTime = -1L; lastTime = -1L
        width = 0; height = 0; recoveries = 0
    }
    fun seed(points: FloatArray, box: Box, width: Int, height: Int, ptsUs: Long) {
        reset()
        require(width > 0 && height > 0 && ptsUs >= 0 && box.valid() && validPoints(points, width, height))
        V2Alignment.affine(points)
        seed = points.copyOf(); seedBox = box; seedTime = ptsUs; lastTime = ptsUs
        this.width = width; this.height = height
    }
    private fun validPoints(points: FloatArray, w: Int, h: Int): Boolean = points.size == 10 && points.indices.all {
        points[it].isFinite() && points[it] >= 0f && points[it] < if (it % 2 == 0) w else h
    }
    private fun matches(a: Box, b: Box): Boolean {
        if (!a.valid() || !b.valid()) return false
        val ratio = b.area / a.area
        if (ratio !in .65..1.50) return false
        val x = max(0.0, min(a.right.toDouble(), b.right.toDouble()) - max(a.left.toDouble(), b.left.toDouble()))
        val y = max(0.0, min(a.bottom.toDouble(), b.bottom.toDouble()) - max(a.top.toDouble(), b.top.toDouble()))
        val intersection = x * y
        val iou = intersection / (a.area + b.area - intersection)
        val cx = ((b.left + b.right) - (a.left + a.right)) / 2.0
        val cy = ((b.top + b.bottom) - (a.top + a.bottom)) / 2.0
        return iou >= .50 && hypot(cx, cy) / hypot(a.width, a.height) <= .20
    }
    /** Missing landmarks must be NaN pairs. Returns newly owned points or null. */
    fun recover(partial: FloatArray, box: Box, width: Int, height: Int, ptsUs: Long): FloatArray? {
        fun reject(): FloatArray? { reset(); return null }
        val old = seed ?: return null
        val oldBox = seedBox ?: return reject()
        if (partial.size != 10 || width != this.width || height != this.height || ptsUs <= lastTime ||
            ptsUs - seedTime > 160_000 || recoveries >= 2 || !matches(oldBox, box)) return reject()
        val present = mutableListOf<Int>()
        for (i in 0 until 5) {
            val x = partial[2*i]; val y = partial[2*i+1]
            if (x.isNaN() && y.isNaN()) continue
            if (!x.isFinite() || !y.isFinite() || x < 0 || y < 0 || x >= width || y >= height) return reject()
            present.add(i)
        }
        if (present.size < 3 || present.size == 5) return reject()
        val eye = hypot((old[2]-old[0]).toDouble(), (old[3]-old[1]).toDouble())
        if (eye < 2) return reject()
        var triangle = 0.0
        for (i in present.indices) for (j in i+1 until present.size) for (k in j+1 until present.size) {
            val p = present[i]*2; val q = present[j]*2; val r = present[k]*2
            val area2 = abs((old[q]-old[p]).toDouble()*(old[r+1]-old[p+1]) -
                (old[q+1]-old[p+1]).toDouble()*(old[r]-old[p]))
            triangle = max(triangle, area2)
        }
        if (triangle / (eye * eye) < .05) return reject()
        var x0 = 0.0; var y0 = 0.0; var x1 = 0.0; var y1 = 0.0
        for (i in present) { x0 += old[2*i]; y0 += old[2*i+1]; x1 += partial[2*i]; y1 += partial[2*i+1] }
        x0 /= present.size; y0 /= present.size; x1 /= present.size; y1 /= present.size
        var denominator = 0.0; var dot = 0.0; var cross = 0.0
        for (i in present) {
            val x = old[2*i] - x0; val y = old[2*i+1] - y0
            val u = partial[2*i] - x1; val v = partial[2*i+1] - y1
            denominator += x*x + y*y; dot += x*u + y*v; cross += x*v - y*u
        }
        if (denominator <= 1e-8) return reject()
        val a = dot / denominator; val b = cross / denominator
        val scale = hypot(a, b)
        if (scale !in .80..1.25 || a <= 0 || abs(b / a) > .4664) return reject() // about 25 degrees
        var error = 0.0
        for (i in present) {
            val x = old[2*i] - x0; val y = old[2*i+1] - y0
            val dx = x1 + a*x - b*y - partial[2*i]
            val dy = y1 + b*x + a*y - partial[2*i+1]
            error += dx*dx + dy*dy
        }
        if (sqrt(error / present.size) / eye > .12) return reject()
        val recovered = FloatArray(10)
        for (i in 0 until 5) {
            val x = old[2*i] - x0; val y = old[2*i+1] - y0
            recovered[2*i] = (x1 + a*x - b*y).toFloat()
            recovered[2*i+1] = (y1 + b*x + a*y).toFloat()
        }
        for (i in present) { recovered[2*i] = partial[2*i]; recovered[2*i+1] = partial[2*i+1] }
        if (!validPoints(recovered, width, height)) { recovered.fill(0f); return reject() }
        try { V2Alignment.affine(recovered) }
        catch (_: IllegalArgumentException) { recovered.fill(0f); return reject() }
        recoveries++; lastTime = ptsUs
        return recovered
    }
}
