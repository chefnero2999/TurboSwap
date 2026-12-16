package com.neroturbo.swap.v2

import java.nio.ByteBuffer

/** CPU conversion of Android YUV_420_888 planes to upright opaque ARGB. Caller owns output. */
internal object V2Yuv420PreChromaReference {
    data class Plane(val bytes: ByteBuffer, val rowStride: Int, val pixelStride: Int)
    enum class Matrix { BT601, BT709 }
    data class Result(val pixels: IntArray, val width: Int, val height: Int)

    fun convert(yPlane: Plane, uPlane: Plane, vPlane: Plane, imageWidth: Int, imageHeight: Int,
                left: Int, top: Int, right: Int, bottom: Int, rotation: Int,
                matrix: Matrix, fullRange: Boolean): Result {
        require(imageWidth > 0 && imageHeight > 0 && left >= 0 && top >= 0 && right <= imageWidth &&
            bottom <= imageHeight && left < right && top < bottom && rotation in listOf(0, 90, 180, 270))
        val w = right - left; val h = bottom - top
        require(w.toLong() * h <= 12_000_000) { "Oversized frame" }
        val planes = arrayOf(yPlane, uPlane, vPlane)
        for ((i, plane) in planes.withIndex()) {
            require(plane.rowStride > 0 && plane.pixelStride > 0)
            val maxX = if (i == 0) right - 1 else (right - 1) / 2
            val maxY = if (i == 0) bottom - 1 else (bottom - 1) / 2
            val last = plane.bytes.position().toLong() + maxY.toLong() * plane.rowStride + maxX.toLong() * plane.pixelStride
            require(last < plane.bytes.limit().toLong() && last >= plane.bytes.position().toLong()) { "Truncated YUV plane" }
            require(maxX.toLong() * plane.pixelStride < plane.rowStride.toLong()) { "Invalid YUV row stride" }
        }
        val outW = if (rotation == 90 || rotation == 270) h else w
        val outH = if (rotation == 90 || rotation == 270) w else h
        val out = IntArray(outW * outH)
        val yBase = yPlane.bytes.position(); val uBase = uPlane.bytes.position(); val vBase = vPlane.bytes.position()
        val (yv, rv, gu, gv, bu) = when {
            fullRange && matrix == Matrix.BT709 -> intArrayOf(256, 403, -48, -120, 475)
            fullRange -> intArrayOf(256, 359, -88, -183, 454)
            matrix == Matrix.BT709 -> intArrayOf(298, 459, -55, -136, 541)
            else -> intArrayOf(298, 409, -100, -208, 516)
        }
        // Bulk-copy only the needed bytes of each row. Android codec planes can be
        // direct or read-only buffers; duplicate preserves the caller's positions.
        // Reuse chroma rows shared by two luma rows. Pixel math is unchanged.
        val chromaLeft = left / 2
        val chromaWidth = (right - 1) / 2 - chromaLeft + 1
        val yRow = ByteArray((w - 1) * yPlane.pixelStride + 1)
        val uRow = ByteArray((chromaWidth - 1) * uPlane.pixelStride + 1)
        val vRow = ByteArray((chromaWidth - 1) * vPlane.pixelStride + 1)
        val yBuffer = yPlane.bytes.duplicate(); val uBuffer = uPlane.bytes.duplicate(); val vBuffer = vPlane.bytes.duplicate()
        fun readRow(buffer: ByteBuffer, base: Int, row: Int, rowStride: Int, x: Int, pixelStride: Int, dest: ByteArray) {
            buffer.position(base + row * rowStride + x * pixelStride)
            buffer.get(dest)
        }
        var lastChromaRow = -1
        try {
            for (sy in 0 until h) {
                val y = top + sy
                readRow(yBuffer, yBase, y, yPlane.rowStride, left, yPlane.pixelStride, yRow)
                val cy = y / 2
                if (cy != lastChromaRow) {
                    readRow(uBuffer, uBase, cy, uPlane.rowStride, chromaLeft, uPlane.pixelStride, uRow)
                    readRow(vBuffer, vBase, cy, vPlane.rowStride, chromaLeft, vPlane.pixelStride, vRow)
                    lastChromaRow = cy
                }
                for (sx in 0 until w) {
                    val cx = (left + sx) / 2 - chromaLeft
                    val yy = ((yRow[sx * yPlane.pixelStride].toInt() and 255) - if (fullRange) 0 else 16).coerceAtLeast(0)
                    val u = (uRow[cx * uPlane.pixelStride].toInt() and 255) - 128
                    val v = (vRow[cx * vPlane.pixelStride].toInt() and 255) - 128
                    val r = ((yv * yy + rv * v + 128) shr 8).coerceIn(0, 255)
                    val g = ((yv * yy + gu * u + gv * v + 128) shr 8).coerceIn(0, 255)
                    val b = ((yv * yy + bu * u + 128) shr 8).coerceIn(0, 255)
                    val index = when (rotation) {
                        90 -> sx * outW + (h - 1 - sy)
                        180 -> (h - 1 - sy) * outW + (w - 1 - sx)
                        270 -> (w - 1 - sx) * outW + sy
                        else -> sy * outW + sx
                    }
                    out[index] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            return Result(out, outW, outH)
        } catch (t: Throwable) {
            out.fill(0)
            throw t
        } finally {
            yRow.fill(0); uRow.fill(0); vRow.fill(0)
        }
    }
}
