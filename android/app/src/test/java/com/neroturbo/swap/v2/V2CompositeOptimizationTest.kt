package com.neroturbo.swap.v2

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.util.Random

class V2CompositeOptimizationTest {
    @Test fun profilingDoesNotChangeDefaultOrExperimentalPixels() {
        val r = Random(42); val w = 240; val h = 192; val n = 224 * 224
        val src = IntArray(w * h) { 0xff000000.toInt() or r.nextInt(0x1000000) }
        val image = FloatArray(3 * n) { r.nextFloat() }
        val mask = FloatArray(n) { r.nextFloat() }
        val transform = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0)
        val mouth = floatArrayOf(20f,20f,80f,20f,50f,50f,35f,80f,65f,80f)
        val profile = V2Composite.Profile()
        assertArrayEquals(V2Composite.blend(src, w, h, transform, image, mask),
            V2Composite.blendProfiled(src, w, h, transform, image, mask, false, null, profile))
        assertArrayEquals(V2Composite.blendExperimental(src, w, h, transform, image, mask, true, mouth),
            V2Composite.blendProfiled(src, w, h, transform, image, mask, true, mouth, profile))
        org.junit.Assert.assertTrue(profile.rgbNs >= 0 && profile.maskNs >= 0 && profile.boundsCopyNs >= 0 && profile.warpBlendNs >= 0)
    }
    @Test fun cachedEdgeMatchesPreviousCompositeIncludingExperimentalOptions() {
        val r = Random(819); val w = 240; val h = 192; val n = 224 * 224
        val src = IntArray(w * h) { 0xff000000.toInt() or r.nextInt(0x1000000) }
        val image = FloatArray(3 * n) { r.nextFloat() }
        val matrix = doubleArrayOf(.6, -.1, 20.0, .1, .6, 30.0)
        val mouth = floatArrayOf(10f,10f,100f,10f,50f,45f,35f,80f,65f,80f)
        repeat(4) { trial ->
            // trial 1 (all ones) is excluded: build 115 sends a saturated mask through the
            // landmark oval, and these two references are pre-shortcut baselines that never had
            // that rule. The oval itself is proven by V2FaceOvalMaskTest and
            // V2CompositeFullMaskShapeTest.
            val mask = FloatArray(n) { if (trial == 0) 0f else if (trial == 1) 0.001f else r.nextFloat() }
            for (gaps in listOf(false, true)) for (mouthPoints in listOf(null, mouth)) {
                assertArrayEquals(V2CompositePreEdgeReference.blendExperimental(src,w,h,matrix,image,mask,gaps,mouthPoints),
                    V2Composite.blendExperimental(src,w,h,matrix,image,mask,gaps,mouthPoints))
            }
        }
    }
    @Test fun slidingMasksMatchOriginalPixels() {
        val r = Random(91373)
        val w = 240; val h = 192; val n = 224 * 224
        val src = IntArray(w*h) { 0xff000000.toInt() or r.nextInt(0x1000000) }
        val image = FloatArray(3*n) { r.nextFloat() }
        val transforms = listOf(doubleArrayOf(1.0,0.0,-20.0,0.0,1.0,0.0),
            doubleArrayOf(.6,-.15,30.0,.15,.6,20.0), doubleArrayOf(1.0,0.0,10000.0,0.0,1.0,10000.0),
            doubleArrayOf(1e-9,0.0,3.0,0.0,1e-9,5.0))
        for (trial in 0 until 16) {
            if (trial % 4 == 0) continue   // allMask - handled by the oval, not by these baselines
            val mask = FloatArray(n) { p -> when(trial % 4) {
                0 -> 1f     // allMask: goes through the oval in production, see note above
                1 -> 0f
                2 -> if(r.nextBoolean()) 1f else 0f
                else -> if(p%224 in 26..197 && p/224 in 31..191 && p%71 != 0) 1f else 0f
            } }
            for (matrix in transforms) {
                assertArrayEquals("trial $trial matrix ${matrix.contentToString()}",
                    V2CompositeLegacyReference.blend(src,w,h,matrix,image,mask),
                    V2Composite.blend(src,w,h,matrix,image,mask))
            }
        }
    }
}
