package com.neroturbo.swap.v2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

/** The source-only tensor is unused for target frames; image data must not change. */
class V2AlignmentTargetOptimizationTest {
    @Test fun targetOnlyAlignmentMatchesFullPreparation() {
        val r=Random(8201); val w=192; val h=180
        val landmarks=floatArrayOf(55f,60f,135f,62f,97f,95f,65f,133f,125f,132f)
        repeat(8) {
            val pixels=IntArray(w*h) { 0xff000000.toInt() or r.nextInt(0x1000000) }
            val full=V2Alignment.prepare(pixels,w,h,landmarks)
            val target=V2Alignment.prepareTarget(pixels,w,h,landmarks)
            assertArrayEquals(full.targetRgbNchw,target.targetRgbNchw,0f)
            assertArrayEquals(full.forward,target.forward,0.0)
            assertArrayEquals(full.inverse,target.inverse,0.0)
            assertEquals(0,target.sourceRgbNchw.size)
        }
    }
}
