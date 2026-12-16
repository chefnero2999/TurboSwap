package com.neroturbo.swap.v2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class V2GeometryTest {
    @Test fun affineRoundTrip() {
        val points = floatArrayOf(424f,400f,606f,400f,513f,510f,460f,612f,562f,612f)
        val matrices = V2Alignment.affine(points)
        val f = matrices[0]; val i = matrices[1]
        for (p in points.indices step 2) {
            val x = points[p].toDouble(); val y = points[p + 1].toDouble()
            val u = f[0] * x + f[1] * y + f[2]
            val v = f[3] * x + f[4] * y + f[5]
            assertEquals(x, i[0] * u + i[1] * v + i[2], 1e-8)
            assertEquals(y, i[3] * u + i[4] * v + i[5], 1e-8)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectDegenerateLandmarks() { V2Alignment.affine(FloatArray(10)) }

    @Test(expected = IllegalArgumentException::class)
    fun rejectNanLandmarks() {
        V2Alignment.affine(floatArrayOf(Float.NaN,1f,2f,3f,4f,5f,6f,7f,8f,9f))
    }

    @Test fun zeroMaskPreservesPixels() {
        val pixels = intArrayOf(0xff123456.toInt(), 0xffabcdef.toInt(), 0xffaabbcc.toInt(), 0xff442211.toInt())
        val result = V2Composite.blend(pixels, 2, 2, doubleArrayOf(1.0,0.0,0.0,0.0,1.0,0.0), FloatArray(3*224*224), FloatArray(224*224))
        assertArrayEquals(pixels, result)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectBadMask() {
        val mask=FloatArray(224*224); mask[0]=Float.NaN
        V2Composite.blend(intArrayOf(0xff000000.toInt()), 1, 1, doubleArrayOf(1.0,0.0,0.0,0.0,1.0,0.0), FloatArray(3*224*224), mask)
    }
}
