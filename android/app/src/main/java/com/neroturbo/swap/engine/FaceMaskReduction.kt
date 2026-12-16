package com.neroturbo.swap.engine

/**
 * Collapse 19 planar 512px class logits to a 256px face-keep mask.
 * The byte scratch stores only 0/1 instead of a full float per pixel;
 * class selection and 2x2 averaging match the previous implementation.
 */
internal fun reduceFaceClassLogits2x(logits: FloatArray, width: Int, height: Int, output: FloatArray) {
    require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0)
    val plane = width * height
    require(logits.size == 19 * plane)
    val keep = ByteArray(plane)
    for (p in 0 until plane) {
        var bestClass = 0
        var bestValue = logits[p]
        for (c in 1 until 19) {
            val value = logits[c * plane + p]
            if (value > bestValue) {
                bestValue = value
                bestClass = c
            }
        }
        keep[p] = when (bestClass) {
            1, 2, 3, 4, 5, 10, 11, 12, 13 -> 1
            else -> 0
        }
    }
    val outWidth = width / 2
    require(output.size == outWidth * (height / 2))
    for (y in 0 until height / 2) {
        for (x in 0 until outWidth) {
            val p = 2 * y * width + 2 * x
            output[y * outWidth + x] = 0.25f * (
                keep[p].toInt() + keep[p + 1].toInt() +
                    keep[p + width].toInt() + keep[p + width + 1].toInt()
                )
        }
    }
}

/**
 * Bilinear resample of a square mask to the fixed 256x256 occlusion grid.
 *
 * XSeg can be run at 128 or 256. Downstream code only ever reads a 256x256 buffer, so the
 * conversion belongs here rather than being duplicated at the call site. At 256 in / 256 out
 * this is a straight copy and is skipped by the identity check.
 */
internal fun resampleMaskSquare(src: FloatArray, srcSize: Int, dst: FloatArray) {
    require(srcSize > 0)
    require(src.size == srcSize * srcSize)
    val dstSize = 256
    require(dst.size == dstSize * dstSize)
    if (srcSize == dstSize) {
        System.arraycopy(src, 0, dst, 0, dst.size)
        return
    }
    val scale = (srcSize - 1).toFloat() / (dstSize - 1).toFloat()
    for (y in 0 until dstSize) {
        val sy = y * scale
        val y0 = sy.toInt().coerceIn(0, srcSize - 1)
        val y1 = (y0 + 1).coerceAtMost(srcSize - 1)
        val fy = sy - y0
        for (x in 0 until dstSize) {
            val sx = x * scale
            val x0 = sx.toInt().coerceIn(0, srcSize - 1)
            val x1 = (x0 + 1).coerceAtMost(srcSize - 1)
            val fx = sx - x0
            val top = src[y0 * srcSize + x0] * (1 - fx) + src[y0 * srcSize + x1] * fx
            val bottom = src[y1 * srcSize + x0] * (1 - fx) + src[y1 * srcSize + x1] * fx
            dst[y * dstSize + x] = top * (1 - fy) + bottom * fy
        }
    }
}
