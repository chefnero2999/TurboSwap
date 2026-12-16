package com.neroturbo.swap.v2

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic exact-pixel Android/ART parity, not a phone speed measurement. */
@RunWith(AndroidJUnit4::class)
class V2CompositeOpaqueInstrumentedTest {
    @Test fun exactOpaqueAndPartlyTransparentPixels() {
        val n=224*224;val w=300;val h=220
        val src=IntArray(w*h){0xff000000.toInt() or ((it*41491) and 0xffffff)}
        val rgb=FloatArray(3*n){(it%256)/255f};val transform=doubleArrayOf(.75,-.15,12.0,.15,.75,6.0)
        val protection=FloatArray(n){if(it%37==0) 1f else 0f}
        for(mask in listOf(FloatArray(n){1f},FloatArray(n){if(it%67==0) 0f else 1f})) {
            assertArrayEquals(V2CompositeOpaqueDeviceReference.blendProfiledWithProtection(src,w,h,transform,rgb,mask,true,null,null,protection),
                V2Composite.blendProfiledWithProtection(src,w,h,transform,rgb,mask,true,null,null,protection))
        }
    }
}
