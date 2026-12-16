package com.neroturbo.swap.v2

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic paired benchmark for later ARM/ART testing, no performance threshold. */
@RunWith(AndroidJUnit4::class)
@LargeTest
class V2SamplingSpeedInstrumentedTest {
    @Test fun compareAlignmentSampling() {
        val w=1376;val h=768;val src=IntArray(w*h){0xff000000.toInt() or ((it*40123) and 0xffffff)}
        val p=floatArrayOf(320f,220f,520f,220f,420f,300f,350f,370f,490f,370f)
        assertArrayEquals(V2AlignmentSamplingDeviceReference.prepareTarget(src,w,h,p).targetRgbNchw,
            V2Alignment.prepareTarget(src,w,h,p).targetRgbNchw,0f)
        repeat(10) { V2AlignmentSamplingDeviceReference.prepareTarget(src,w,h,p);V2Alignment.prepareTarget(src,w,h,p) }
        var before=0L;var after=0L
        repeat(30) { i ->
            if(i%2==0) {
                var t=System.nanoTime();V2AlignmentSamplingDeviceReference.prepareTarget(src,w,h,p);before+=System.nanoTime()-t
                t=System.nanoTime();V2Alignment.prepareTarget(src,w,h,p);after+=System.nanoTime()-t
            } else {
                var t=System.nanoTime();V2Alignment.prepareTarget(src,w,h,p);after+=System.nanoTime()-t
                t=System.nanoTime();V2AlignmentSamplingDeviceReference.prepareTarget(src,w,h,p);before+=System.nanoTime()-t
            }
        }
        Log.i("V2SpeedBenchmark","aligned crop: reference=${before/30_000_000.0}ms candidate=${after/30_000_000.0}ms (30 paired synthetic iterations)")
    }
    @Test fun compareOpaqueBlend() {
        val w=1376;val h=768;val n=224*224
        val src=IntArray(w*h){0xff000000.toInt() or ((it*40123) and 0xffffff)}
        val rgb=FloatArray(3*n){(it%256)/255f};val mask=FloatArray(n){if(it%13==0) 0f else 1f}
        val m=doubleArrayOf(.5,-.1,-40.0,.1,.5,-60.0)
        assertArrayEquals(V2CompositeOpaqueDeviceReference.blend(src,w,h,m,rgb,mask),V2Composite.blend(src,w,h,m,rgb,mask))
        repeat(8) {V2CompositeOpaqueDeviceReference.blend(src,w,h,m,rgb,mask);V2Composite.blend(src,w,h,m,rgb,mask)}
        var before=0L;var after=0L
        repeat(20) { i ->
            if(i%2==0) {
                var t=System.nanoTime();V2CompositeOpaqueDeviceReference.blend(src,w,h,m,rgb,mask);before+=System.nanoTime()-t
                t=System.nanoTime();V2Composite.blend(src,w,h,m,rgb,mask);after+=System.nanoTime()-t
            } else {
                var t=System.nanoTime();V2Composite.blend(src,w,h,m,rgb,mask);after+=System.nanoTime()-t
                t=System.nanoTime();V2CompositeOpaqueDeviceReference.blend(src,w,h,m,rgb,mask);before+=System.nanoTime()-t
            }
        }
        Log.i("V2SpeedBenchmark","opaque blend: reference=${before/20_000_000.0}ms candidate=${after/20_000_000.0}ms (20 paired synthetic iterations)")
    }
}
