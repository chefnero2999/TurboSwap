package com.neroturbo.swap.v2

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.util.Random

/** Synthetic direct-plane test and device microbenchmark; not end-to-end video timing. */
@RunWith(AndroidJUnit4::class)
class V2Yuv420DeviceBenchmarkTest {
    @Test fun bitExactAndAlternatingDeviceTiming() {
        val width=1376; val height=768;val random=Random(362)
        fun buffer(size:Int):ByteBuffer {
            val bytes=ByteArray(size);random.nextBytes(bytes)
            return ByteBuffer.allocateDirect(size).put(bytes).apply { position(0) }.asReadOnlyBuffer()
        }
        val y=buffer(width*height);val u=buffer(width*height/2);val v=buffer(width*height/2)
        val p=V2Yuv420.Plane(y,width,1);val q=V2Yuv420.Plane(u,width,2);val r=V2Yuv420.Plane(v,width,2)
        val a=V2Yuv420PreChromaReference.Plane(y,width,1);val b=V2Yuv420PreChromaReference.Plane(u,width,2)
        val c=V2Yuv420PreChromaReference.Plane(v,width,2)
        // Odd crop checks subsampled chroma alignment. Every range/matrix/rotation is exact.
        for (rot in listOf(0,90,180,270)) for (matrix in V2Yuv420.Matrix.values()) for (full in listOf(false,true)) {
            val old=V2Yuv420PreChromaReference.convert(a,b,c,width,height,1,1,width-2,height-2,rot,
                V2Yuv420PreChromaReference.Matrix.valueOf(matrix.name),full)
            val current=V2Yuv420.convert(p,q,r,width,height,1,1,width-2,height-2,rot,matrix,full)
            assertArrayEquals("rotation=$rot matrix=$matrix full=$full",old.pixels,current.pixels)
        }
        fun old()=V2Yuv420PreChromaReference.convert(a,b,c,width,height,0,0,width,height,0,V2Yuv420PreChromaReference.Matrix.BT709,false).pixels
        fun current()=V2Yuv420.convert(p,q,r,width,height,0,0,width,height,0,V2Yuv420.Matrix.BT709,false).pixels
        repeat(4) { assertArrayEquals(old(),current()) }
        var aNs=0L;var bNs=0L;val pairs=12
        repeat(pairs) { index ->
            var start:Long
            if(index%2==0) {
                start=System.nanoTime();old();aNs+=System.nanoTime()-start
                start=System.nanoTime();current();bNs+=System.nanoTime()-start
            } else {
                start=System.nanoTime();current();bNs+=System.nanoTime()-start
                start=System.nanoTime();old();aNs+=System.nanoTime()-start
            }
        }
        Log.i("V2YuvBenchmark", "synthetic 1376x768: $pairs alternating pairs; previous=${aNs/1e6/pairs}ms candidate=${bNs/1e6/pairs}ms; not end-to-end")
    }
}
