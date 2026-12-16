package com.neroturbo.swap.v2

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Benchmark includes JNI, output allocation and rotation; synthetic data only. */
@RunWith(AndroidJUnit4::class)
@LargeTest
class V2NeonJniBenchmarkInstrumentedTest {
    @Test fun compareDirectPlanesAgainstKotlin() {
        System.loadLibrary("v2neon_test")
        val width=1376;val height=768
        fun buffer(n:Int,seed:Int):ByteBuffer {
            val b=ByteBuffer.allocateDirect(n)
            for(i in 0 until n)b.put((i*31+seed).toByte())
            b.rewind();return b
        }
        val y=V2Yuv420.Plane(buffer(width*height,17),width,1)
        val u=V2Yuv420.Plane(buffer(width*height/4,91),width/2,1)
        val v=V2Yuv420.Plane(buffer(width*height/4,63),width/2,1)
        for(rotation in listOf(0,90)) {
            fun old()=V2Yuv420.convert(y,u,v,width,height,0,0,width,height,rotation,V2Yuv420.Matrix.BT709,false).pixels
            fun native():IntArray {
                val out=IntArray(width*height)
                assertTrue(V2NeonJniResearch.convert(y.bytes,0,y.bytes.limit(),y.rowStride,y.pixelStride,
                    u.bytes,0,u.bytes.limit(),u.rowStride,u.pixelStride,v.bytes,0,v.bytes.limit(),v.rowStride,v.pixelStride,
                    width,height,0,0,width,height,rotation,1,0,out))
                return out
            }
            assertArrayEquals(old(),native())
            repeat(6){old();native()}
            var before=0L;var after=0L
            repeat(20){i ->
                if(i%2==0){var t=System.nanoTime();old();before+=System.nanoTime()-t;t=System.nanoTime();native();after+=System.nanoTime()-t}
                else{var t=System.nanoTime();native();after+=System.nanoTime()-t;t=System.nanoTime();old();before+=System.nanoTime()-t}
            }
            Log.i("V2SpeedBenchmark","YUV rot=$rotation reference=${before/20_000_000.0}ms native=${after/20_000_000.0}ms (20 paired synthetic iterations)")
        }
    }
}
