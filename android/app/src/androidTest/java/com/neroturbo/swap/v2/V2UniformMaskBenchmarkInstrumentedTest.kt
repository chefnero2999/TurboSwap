package com.neroturbo.swap.v2

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic benchmark for later real ARM testing; no speed threshold or real media. */
@RunWith(AndroidJUnit4::class)
@LargeTest
class V2UniformMaskBenchmarkInstrumentedTest {
    @Test fun compareUniformAndMixedMaskTiming() {
        val n=224*224; val w=1376; val h=768
        val src=IntArray(w*h){0xff000000.toInt() or ((it*40123) and 0xffffff)}
        val rgb=FloatArray(3*n){(it%256)/255f}
        val matrix=doubleArrayOf(.5,-.1,-40.0,.1,.5,-60.0)
        for(kind in listOf("full","empty","mixed")) {
            val mask=FloatArray(n){i -> if(kind=="empty" || kind=="mixed" && i%13==0) 0f else 1f}
            assertArrayEquals(V2CompositeUniformDeviceReference.blend(src,w,h,matrix,rgb,mask),
                V2Composite.blend(src,w,h,matrix,rgb,mask))
            repeat(8) { V2CompositeUniformDeviceReference.blend(src,w,h,matrix,rgb,mask); V2Composite.blend(src,w,h,matrix,rgb,mask) }
            var oldNs=0L; var candidateNs=0L
            repeat(20) { i ->
                if(i%2==0) {
                    var t=System.nanoTime(); V2CompositeUniformDeviceReference.blend(src,w,h,matrix,rgb,mask); oldNs+=System.nanoTime()-t
                    t=System.nanoTime(); V2Composite.blend(src,w,h,matrix,rgb,mask); candidateNs+=System.nanoTime()-t
                } else {
                    var t=System.nanoTime(); V2Composite.blend(src,w,h,matrix,rgb,mask); candidateNs+=System.nanoTime()-t
                    t=System.nanoTime(); V2CompositeUniformDeviceReference.blend(src,w,h,matrix,rgb,mask); oldNs+=System.nanoTime()-t
                }
            }
            Log.i("V2SpeedBenchmark", "$kind: reference=${oldNs/20_000_000.0}ms candidate=${candidateNs/20_000_000.0}ms (20 paired synthetic iterations)")
        }
    }
}
