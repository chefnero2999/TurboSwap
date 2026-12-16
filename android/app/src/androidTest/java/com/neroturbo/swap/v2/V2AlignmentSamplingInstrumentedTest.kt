package com.neroturbo.swap.v2

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic ART parity only; no real media or phone performance assertion. */
@RunWith(AndroidJUnit4::class)
class V2AlignmentSamplingInstrumentedTest {
    @Test fun exactAlignedInputForEdgesAndRotation() {
        val w=211; val h=173; val src=IntArray(w*h){0xff000000.toInt() or ((it*40123) and 0xffffff)}
        val cases=listOf(floatArrayOf(55f,60f,135f,62f,97f,95f,65f,133f,125f,132f),
            floatArrayOf(-30f,-10f,70f,4f,20f,40f,-15f,80f,55f,83f),
            floatArrayOf(80f,10f,155f,45f,100f,80f,50f,115f,115f,140f))
        for(p in cases) {
            val a=V2AlignmentSamplingDeviceReference.prepare(src,w,h,p)
            val b=V2Alignment.prepare(src,w,h,p)
            assertArrayEquals(a.sourceRgbNchw,b.sourceRgbNchw,0f)
            assertArrayEquals(a.targetRgbNchw,b.targetRgbNchw,0f)
            assertArrayEquals(a.forward,b.forward,0.0)
        }
    }
}
