package com.neroturbo.swap.v2

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Android/ART parity, not a real-model or device performance benchmark. */
@RunWith(AndroidJUnit4::class)
class V2UniformMaskInstrumentedTest {
    @Test fun constantMasksExactlyMatchPreviousCompositor() {
        val n=224*224; val width=240; val height=190
        val src=IntArray(width*height){0xff000000.toInt() or ((it*40123) and 0xffffff)}
        val rgb=FloatArray(3*n){(it%256)/255f}
        val m=doubleArrayOf(.8,-.1,10.0,.1,.8,10.0)
        val mouth=floatArrayOf(20f,20f,80f,20f,50f,50f,35f,80f,65f,80f)
        for(mask in listOf(FloatArray(n), FloatArray(n){1f}, FloatArray(n){if(it%29==0) 0f else 1f})) {
            for(gaps in listOf(false,true)) for(points in listOf(null,mouth)) {
                assertArrayEquals(V2CompositeUniformDeviceReference.blendExperimental(src,width,height,m,rgb,mask,gaps,points),
                    V2Composite.blendExperimental(src,width,height,m,rgb,mask,gaps,points))
            }
        }
    }
}
