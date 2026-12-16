package com.neroturbo.swap.v2

import java.nio.ByteBuffer
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** Synthetic host-only benchmark; deliberately makes no speed assertion. */
class V2Yuv420ChromaBenchmarkTest {
    @Test fun compareRowBulkAndChromaReuse() {
        val random = Random(214783)
        for ((width, height) in listOf(1376 to 768, 544 to 736)) {
            val chromaWidth=(width+1)/2; val chromaHeight=(height+1)/2
            fun plane(row: Int, rows: Int): ByteBuffer {
                val bytes=ByteArray(row*rows);random.nextBytes(bytes)
                return ByteBuffer.allocateDirect(bytes.size).put(bytes).apply { position(0) }.asReadOnlyBuffer()
            }
            val y=plane(width,height);val u=plane(chromaWidth*2,chromaHeight);val v=plane(chromaWidth*2,chromaHeight)
            val yp=V2Yuv420.Plane(y,width,1);val up=V2Yuv420.Plane(u,chromaWidth*2,2);val vp=V2Yuv420.Plane(v,chromaWidth*2,2)
            val ry=V2Yuv420PreChromaReference.Plane(y,width,1)
            val ru=V2Yuv420PreChromaReference.Plane(u,chromaWidth*2,2)
            val rv=V2Yuv420PreChromaReference.Plane(v,chromaWidth*2,2)
            for (rotation in listOf(0,90)) {
                fun reference()=V2Yuv420PreChromaReference.convert(ry,ru,rv,width,height,0,0,width,height,rotation,V2Yuv420PreChromaReference.Matrix.BT709,false).pixels
                fun current()=V2Yuv420.convert(yp,up,vp,width,height,0,0,width,height,rotation,V2Yuv420.Matrix.BT709,false).pixels
                repeat(4) { assertArrayEquals(reference(),current()) }
                var oldNs=0L;var newNs=0L;val pairs=20
                repeat(pairs) { i ->
                    var t:Long
                    if(i%2==0) {
                        t=System.nanoTime();reference();oldNs+=System.nanoTime()-t
                        t=System.nanoTime();current();newNs+=System.nanoTime()-t
                    } else {
                        t=System.nanoTime();current();newNs+=System.nanoTime()-t
                        t=System.nanoTime();reference();oldNs+=System.nanoTime()-t
                    }
                }
                println("YUV host-only $width x $height rotation=$rotation $pairs alternating pairs: previous=%.3f ms candidate=%.3f ms".format(oldNs/1e6/pairs,newNs/1e6/pairs))
            }
        }
        println("Host microbenchmark only; not device, decode, or end-to-end video performance.")
    }
}
