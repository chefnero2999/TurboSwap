package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class V2ProtectionCompositeTest {
    private val n = 224 * 224
    private val original = IntArray(n) { 0xff234567.toInt() }
    private val image = FloatArray(3 * n) { if (it < n) .9f else .2f }
    private val swapMask = FloatArray(n) { 1f }
    private val matrix = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0)

    @Test fun zeroAndNullProtectionKeepExistingPixelsExactly() {
        val r = Random(19)
        val m = FloatArray(n) { r.nextFloat() }
        val mouth = floatArrayOf(20f,20f,80f,20f,50f,50f,35f,80f,65f,80f)
        for (gaps in listOf(false, true)) for (points in listOf(null, mouth)) {
            val baseline = V2Composite.blendExperimental(original,224,224,matrix,image,m,gaps,points)
            assertArrayEquals(baseline, V2Composite.blendWithProtection(original,224,224,matrix,image,m,gaps,points,null))
            assertArrayEquals(baseline, V2Composite.blendWithProtection(original,224,224,matrix,image,m,gaps,points,FloatArray(n)))
        }
    }

    @Test fun solidForegroundIsOriginalAndOtherFaceAreaStillSwaps() {
        val protected = FloatArray(n)
        for (y in 85..140) for (x in 80..135) protected[y * 224 + x] = 1f
        val result = V2Composite.blendWithProtection(original,224,224,matrix,image,swapMask,false,null,protected)
        assertEquals(original[112*224+112], result[112*224+112])
        assertNotEquals(original[112*224+160], result[112*224+160])
        assertEquals(1f, protected[112*224+112], 0f)
    }

    @Test fun softConfidenceProducesIntermediatePixels() {
        val full = V2Composite.blend(original,224,224,matrix,image,swapMask)
        val p = FloatArray(n) { .5f }
        val half = V2Composite.blendWithProtection(original,224,224,matrix,image,swapMask,false,null,p)
        val i = 112*224+112
        for (shift in listOf(16,8,0)) {
            val o = (original[i] ushr shift) and 255
            val s = (full[i] ushr shift) and 255
            val h = (half[i] ushr shift) and 255
            assertTrue(h in minOf(o,s)..maxOf(o,s))
        }
    }

    @Test fun optimizedSamplerMatchesPreWarpReference() {
        val random = Random(63081)
        val masks = listOf(FloatArray(n), FloatArray(n) { 1f }, FloatArray(n) { random.nextFloat() })
        val protection = listOf(null, FloatArray(n), FloatArray(n) { random.nextFloat() }, FloatArray(n) { 1f })
        val transforms = listOf(matrix, doubleArrayOf(.6,-.15,30.0,.15,.6,20.0),
            doubleArrayOf(1.0,0.0,10000.0,0.0,1.0,10000.0),
            doubleArrayOf(1.0,0.0,-.03125,0.0,1.0,-.03125))
        for (m in masks) for (p in protection) for (t in transforms) for (gaps in listOf(false,true)) {
            assertArrayEquals(V2CompositePreWarpReference.blendWithProtection(original,224,224,t,image,m,gaps,null,p),
                V2Composite.blendWithProtection(original,224,224,t,image,m,gaps,null,p))
        }
    }

    @Test fun invalidMasksFailInsteadOfCorruptingFrames() {
        for (p in listOf(FloatArray(1), FloatArray(n) { Float.NaN }, FloatArray(n) { 1.01f }, FloatArray(n) { -.01f })) {
            try {
                V2Composite.blendWithProtection(original,224,224,matrix,image,swapMask,false,null,p)
                fail("invalid protection accepted")
            } catch (_: IllegalArgumentException) { }
        }
    }
}
