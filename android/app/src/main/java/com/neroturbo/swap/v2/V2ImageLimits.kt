package com.neroturbo.swap.v2

import kotlin.math.abs

/** Explicit bounds and orientation-safe preview-to-original coordinate mapping. */
internal object V2ImageLimits {
    const val maxEncodedBytes = 24 * 1024 * 1024
    const val maxCombinedPixels = 12_000_000L

    fun checkCombinedPixels(source: Long, target: Long) {
        require(source > 0 && target > 0 && source <= maxCombinedPixels && target <= maxCombinedPixels &&
            source <= maxCombinedPixels - target) {
            "V2 photos exceed the full-resolution memory limit"
        }
    }

    /** Bounds the sum before any original-resolution multi-source decode/allocation. */
    fun checkAllPixels(images: List<Long>) {
        require(images.isNotEmpty()) { "V2 needs at least one image" }
        var total = 0L
        for (pixels in images) {
            require(pixels > 0 && pixels <= maxCombinedPixels - total) { "V2 photos exceed the full-resolution memory limit" }
            total += pixels
        }
    }

    /** Originals may be large; bound the decoded bitmap instead, preserving aspect ratio. */
    fun boundedVideoSize(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0) { "Invalid V2 photo dimensions" }
        val pixels = width.toLong() * height
        if (pixels <= maxCombinedPixels) return width to height
        val scale = kotlin.math.sqrt(maxCombinedPixels.toDouble() / pixels.toDouble())
        val w = kotlin.math.floor(width * scale).toInt().coerceIn(1, maxCombinedPixels.toInt())
        val h = kotlin.math.floor(height * scale).toInt().coerceIn(1, maxCombinedPixels.toInt())
        require(w.toLong() * h <= maxCombinedPixels) { "V2 photo dimensions are unsupported" }
        return w to h
    }

    fun checkSequentialVideoPixels(images: List<Long>) {
        require(images.isNotEmpty() && images.all { it > 0 }) { "Choose at least one valid V2 source photo" }
    }

    fun originalPoints(points: FloatArray, previewWidth: Int, previewHeight: Int,
                       fullWidth: Int, fullHeight: Int): FloatArray {
        require(points.size == 10 && previewWidth > 0 && previewHeight > 0 && fullWidth > 0 && fullHeight > 0)
        // Allow at most about one pixel's discrepancy due to preview rounding.
        val cross = abs(fullWidth.toLong() * previewHeight - fullHeight.toLong() * previewWidth)
        require(cross <= 2L * maxOf(fullWidth, fullHeight)) { "Image orientation or dimensions changed" }
        val out = FloatArray(10)
        for (i in points.indices) {
            val dimension = if (i % 2 == 0) previewWidth else previewHeight
            require(points[i].isFinite() && points[i] >= 0f && points[i] < dimension) { "Invalid V2 landmark" }
            out[i] = points[i] * (if (i % 2 == 0) fullWidth.toDouble() / previewWidth else fullHeight.toDouble() / previewHeight).toFloat()
        }
        return out
    }
}
