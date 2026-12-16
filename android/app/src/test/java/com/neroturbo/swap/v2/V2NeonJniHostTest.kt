package com.neroturbo.swap.v2

import java.nio.ByteBuffer
import java.util.Random
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Runs a host JNI bridge against the real Kotlin reference. Not ARM or Android testing. */
class V2NeonJniHostTest {
    @Test fun directBuffersMatchKotlinAndRejectInvalidCalls() {
        val path=System.getenv("V2_NEON_HOST_LIBRARY")
        assumeTrue("Host JNI research library not configured", !path.isNullOrBlank())
        System.load(path!!)
        val random=Random(88035)
        repeat(160) { case ->
            val width=1+random.nextInt(37);val height=1+random.nextInt(29)
            fun plane(w:Int,h:Int):V2Yuv420.Plane {
                val pixel=1+random.nextInt(3);val row=w*pixel+random.nextInt(4);val prefix=random.nextInt(6)
                val bytes=ByteArray(prefix+row*h+3);random.nextBytes(bytes)
                val buf=ByteBuffer.allocateDirect(bytes.size).put(bytes)
                buf.position(prefix);buf.limit(prefix+row*h)
                return V2Yuv420.Plane(if(random.nextBoolean())buf.asReadOnlyBuffer() else buf,row,pixel)
            }
            val y=plane(width,height);val u=plane((width+1)/2,(height+1)/2);val v=plane((width+1)/2,(height+1)/2)
            val left=random.nextInt(width);val top=random.nextInt(height)
            val right=left+1+random.nextInt(width-left);val bottom=top+1+random.nextInt(height-top)
            val positions=listOf(y.bytes.position(),u.bytes.position(),v.bytes.position())
            for(rotation in listOf(0,90,180,270))for(matrix in V2Yuv420.Matrix.values())for(full in listOf(false,true)) {
                val expected=V2Yuv420.convert(y,u,v,width,height,left,top,right,bottom,rotation,matrix,full).pixels
                val actual=IntArray(expected.size)
                assertTrue(V2NeonJniResearch.convert(y.bytes,y.bytes.position(),y.bytes.limit(),y.rowStride,y.pixelStride,
                    u.bytes,u.bytes.position(),u.bytes.limit(),u.rowStride,u.pixelStride,
                    v.bytes,v.bytes.position(),v.bytes.limit(),v.rowStride,v.pixelStride,
                    width,height,left,top,right,bottom,rotation,if(matrix==V2Yuv420.Matrix.BT709)1 else 0,if(full)1 else 0,actual))
                assertArrayEquals("case=$case rot=$rotation matrix=$matrix full=$full",expected,actual)
                assertEquals(positions,listOf(y.bytes.position(),u.bytes.position(),v.bytes.position()))
            }
            val output=IntArray((right-left)*(bottom-top)){0x12345678}
            assertFalse(V2NeonJniResearch.convert(y.bytes,y.bytes.position(),y.bytes.position(),y.rowStride,y.pixelStride,
                u.bytes,u.bytes.position(),u.bytes.limit(),u.rowStride,u.pixelStride,
                v.bytes,v.bytes.position(),v.bytes.limit(),v.rowStride,v.pixelStride,
                width,height,left,top,right,bottom,0,0,0,output))
            assertTrue(output.all { it==0x12345678 })
            val heap=ByteBuffer.allocate(width*height)
            assertFalse(V2NeonJniResearch.convert(heap,0,heap.limit(),width,1,
                u.bytes,u.bytes.position(),u.bytes.limit(),u.rowStride,u.pixelStride,
                v.bytes,v.bytes.position(),v.bytes.limit(),v.rowStride,v.pixelStride,
                width,height,left,top,right,bottom,0,0,0,output))
            assertTrue(output.all { it==0x12345678 })
            fun checkInvalid(rotation:Int, matrix:Int, full:Int, ylimit:Int, yrow:Int, destination:IntArray):Boolean =
                V2NeonJniResearch.convert(y.bytes,y.bytes.position(),ylimit,yrow,y.pixelStride,
                    u.bytes,u.bytes.position(),u.bytes.limit(),u.rowStride,u.pixelStride,
                    v.bytes,v.bytes.position(),v.bytes.limit(),v.rowStride,v.pixelStride,
                    width,height,left,top,right,bottom,rotation,matrix,full,destination)
            assertFalse(checkInvalid(45,0,0,y.bytes.limit(),y.rowStride,output))
            assertFalse(checkInvalid(0,2,0,y.bytes.limit(),y.rowStride,output))
            assertFalse(checkInvalid(0,0,2,y.bytes.limit(),y.rowStride,output))
            assertFalse(checkInvalid(0,0,0,y.bytes.capacity()+1,y.rowStride,output))
            assertFalse(checkInvalid(0,0,0,y.bytes.limit(),0,output))
            assertFalse(checkInvalid(0,0,0,y.bytes.limit(),y.rowStride,IntArray(output.size-1)))
            assertTrue(output.all { it==0x12345678 })
        }
    }
}
