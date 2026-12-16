package com.neroturbo.swap.v2

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class V2Yuv420Test {
    private fun plane(vararg b: Int, row: Int, pixel: Int = 1) = V2Yuv420.Plane(ByteBuffer.wrap(ByteArray(b.size) { b[it].toByte() }), row, pixel)
    private fun grey(y: Int): Int {
        val v = ((298 * (y - 16) + 128) shr 8).coerceIn(0, 255)
        return (0xff shl 24) or (v shl 16) or (v shl 8) or v
    }
    @Test fun cropStridesAndAllRotations() {
        val y = plane(16, 32, 64, 7, 128, 160, 235, 7, row = 4)
        val u = plane(128, 77, 128, 77, row = 4, pixel = 2)
        val v = plane(128, 22, 128, 22, row = 4, pixel = 2)
        fun convert(deg: Int) = V2Yuv420.convert(y, u, v, 3, 2, 1, 0, 3, 2, deg, V2Yuv420.Matrix.BT601, false)
        assertArrayEquals(intArrayOf(grey(32), grey(64), grey(160), grey(235)), convert(0).pixels)
        assertArrayEquals(intArrayOf(grey(160), grey(32), grey(235), grey(64)), convert(90).pixels)
        assertArrayEquals(intArrayOf(grey(235), grey(160), grey(64), grey(32)), convert(180).pixels)
        assertArrayEquals(intArrayOf(grey(64), grey(235), grey(32), grey(160)), convert(270).pixels)
    }
    @Test fun handlesPositionAndFullRange() {
        val y = plane(90, 0, 255, row = 2).also { it.bytes.position(1) }
        val u = plane(128, row = 1); val v = plane(128, row = 1)
        val out = V2Yuv420.convert(y, u, v, 2, 1, 0, 0, 2, 1, 0, V2Yuv420.Matrix.BT709, true)
        assertArrayEquals(intArrayOf(0xff000000.toInt(), 0xffffffff.toInt()), out.pixels)
    }
    @Test fun rejectsTruncatedOrInvalidPlanes() {
        val y = plane(16, row = 2); val u = plane(128, row = 1); val v = plane(128, row = 1)
        try { V2Yuv420.convert(y, u, v, 2, 2, 0, 0, 2, 2, 0, V2Yuv420.Matrix.BT601, false); fail("truncated plane accepted") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun matrixSelectionProducesDistinctColors() {
        val y = plane(100, row = 1); val u = plane(50, row = 1); val v = plane(200, row = 1)
        val a = V2Yuv420.convert(y, u, v, 1, 1, 0, 0, 1, 1, 0, V2Yuv420.Matrix.BT601, false)
        val b = V2Yuv420.convert(y, u, v, 1, 1, 0, 0, 1, 1, 0, V2Yuv420.Matrix.BT709, false)
        assertNotEquals(a.pixels[0], b.pixels[0])
    }

    // Independent original per-pixel conversion, retained to catch any changes in output.
    private fun reference(y: V2Yuv420.Plane, u: V2Yuv420.Plane, v: V2Yuv420.Plane,
                          left: Int, top: Int, right: Int, bottom: Int, rotation: Int,
                          matrix: V2Yuv420.Matrix, full: Boolean): IntArray {
        val w = right - left; val h = bottom - top; val ow = if (rotation == 90 || rotation == 270) h else w
        val coefficients = when {
            full && matrix == V2Yuv420.Matrix.BT709 -> intArrayOf(256, 403, -48, -120, 475)
            full -> intArrayOf(256, 359, -88, -183, 454)
            matrix == V2Yuv420.Matrix.BT709 -> intArrayOf(298, 459, -55, -136, 541)
            else -> intArrayOf(298, 409, -100, -208, 516)
        }
        fun sample(p: V2Yuv420.Plane, x: Int, row: Int) = p.bytes.get(p.bytes.position() + row * p.rowStride + x * p.pixelStride).toInt() and 255
        val result = IntArray(w * h)
        for (sy in 0 until h) for (sx in 0 until w) {
            val x = left + sx; val row = top + sy
            val yy = (sample(y, x, row) - if (full) 0 else 16).coerceAtLeast(0)
            val uv = sample(u, x / 2, row / 2) - 128; val vv = sample(v, x / 2, row / 2) - 128
            val r = ((coefficients[0] * yy + coefficients[1] * vv + 128) shr 8).coerceIn(0, 255)
            val g = ((coefficients[0] * yy + coefficients[2] * uv + coefficients[3] * vv + 128) shr 8).coerceIn(0, 255)
            val b = ((coefficients[0] * yy + coefficients[4] * uv + 128) shr 8).coerceIn(0, 255)
            val at = when (rotation) {
                90 -> sx * ow + h - 1 - sy
                180 -> (h - 1 - sy) * ow + w - 1 - sx
                270 -> (w - 1 - sx) * ow + sy
                else -> sy * ow + sx
            }
            result[at] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
        }
        return result
    }

    @Test fun randomizedBitExactForCropsStridesBuffersColorAndRotation() {
        val random = java.util.Random(521793)
        repeat(180) { case ->
            val width = 1 + random.nextInt(31); val height = 1 + random.nextInt(25)
            fun randomPlane(w: Int, h: Int): V2Yuv420.Plane {
                val pixel = 1 + random.nextInt(3); val row = w * pixel + random.nextInt(5)
                val prefix = random.nextInt(5); val data = ByteArray(prefix + row * h + 3)
                random.nextBytes(data)
                val buffer = if (random.nextBoolean()) ByteBuffer.allocateDirect(data.size).put(data) else ByteBuffer.wrap(data)
                buffer.position(prefix); buffer.limit(prefix + row * h)
                return V2Yuv420.Plane(if (random.nextBoolean()) buffer.asReadOnlyBuffer() else buffer, row, pixel)
            }
            val y = randomPlane(width, height); val u = randomPlane((width + 1) / 2, (height + 1) / 2)
            val v = randomPlane((width + 1) / 2, (height + 1) / 2)
            val left = random.nextInt(width); val top = random.nextInt(height)
            val right = left + 1 + random.nextInt(width - left); val bottom = top + 1 + random.nextInt(height - top)
            val positions = listOf(y.bytes.position(), u.bytes.position(), v.bytes.position())
            for (rotation in listOf(0, 90, 180, 270)) for (matrix in V2Yuv420.Matrix.values()) for (full in listOf(false, true)) {
                val actual = V2Yuv420.convert(y, u, v, width, height, left, top, right, bottom, rotation, matrix, full)
                assertArrayEquals("case=$case rotation=$rotation matrix=$matrix full=$full", reference(y, u, v, left, top, right, bottom, rotation, matrix, full), actual.pixels)
                val old = V2Yuv420PreChromaReference.convert(
                    V2Yuv420PreChromaReference.Plane(y.bytes, y.rowStride, y.pixelStride),
                    V2Yuv420PreChromaReference.Plane(u.bytes, u.rowStride, u.pixelStride),
                    V2Yuv420PreChromaReference.Plane(v.bytes, v.rowStride, v.pixelStride),
                    width, height, left, top, right, bottom, rotation,
                    V2Yuv420PreChromaReference.Matrix.valueOf(matrix.name), full)
                assertArrayEquals("previous row-bulk parity case=$case rotation=$rotation matrix=$matrix full=$full", old.pixels, actual.pixels)
                assertEquals(if (rotation == 90 || rotation == 270) bottom - top else right - left, actual.width)
                assertEquals(if (rotation == 90 || rotation == 270) right - left else bottom - top, actual.height)
                assertEquals(positions, listOf(y.bytes.position(), u.bytes.position(), v.bytes.position()))
            }
        }
    }
}
