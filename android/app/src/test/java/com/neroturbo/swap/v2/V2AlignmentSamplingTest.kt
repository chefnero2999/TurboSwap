package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.cos
import kotlin.math.sin

class V2AlignmentSamplingTest {
    private fun exact(a: FloatArray, b: FloatArray) {
        assertEquals(a.size,b.size)
        for(i in a.indices) assertEquals("float $i", a[i].toRawBits(), b[i].toRawBits())
    }
    @Test fun cropSamplingMatchesReferenceForSourcesTargetsEdgesAndTransforms() {
        val random=Random(417); val w=211; val h=173
        val base=floatArrayOf(55f,60f,135f,62f,97f,95f,65f,133f,125f,132f)
        repeat(40) { case ->
            val pixels=IntArray(w*h){random.nextInt()}
            val scale=if(case==0) .03 else .15+random.nextDouble()*2.5
            val angle=random.nextDouble()*1.5-.75; val c=cos(angle)*scale; val s=sin(angle)*scale
            val dx=if(case%4==0) -220.0 else random.nextDouble()*210-100
            val dy=if(case%5==0) -170.0 else random.nextDouble()*170-80
            val points=FloatArray(10)
            for(i in 0 until 5) {
                points[2*i]=(base[2*i]*c-base[2*i+1]*s+dx).toFloat()
                points[2*i+1]=(base[2*i]*s+base[2*i+1]*c+dy).toFloat()
            }
            val old=V2AlignmentSamplingReference.prepare(pixels,w,h,points); val now=V2Alignment.prepare(pixels,w,h,points)
            exact(old.targetRgbNchw,now.targetRgbNchw); exact(old.sourceRgbNchw,now.sourceRgbNchw)
            assertArrayEquals(old.forward,now.forward,0.0); assertArrayEquals(old.inverse,now.inverse,0.0)
            val oldTarget=V2AlignmentSamplingReference.prepareTarget(pixels,w,h,points); val newTarget=V2Alignment.prepareTarget(pixels,w,h,points)
            exact(oldTarget.targetRgbNchw,newTarget.targetRgbNchw); assertEquals(0,newTarget.sourceRgbNchw.size)
        }
    }
    @Test fun badInputsStillRejectBeforeSampling() {
        val pts=floatArrayOf(1f,1f,2f,1f,1.5f,2f,1f,3f,2f,3f)
        assertThrows(IllegalArgumentException::class.java) { V2Alignment.prepare(IntArray(0),10,10,pts) }
        assertThrows(IllegalArgumentException::class.java) { V2Alignment.prepare(IntArray(100),10,10,FloatArray(10)) }
        pts[0]=Float.NaN
        assertThrows(IllegalArgumentException::class.java) { V2Alignment.prepare(IntArray(100),10,10,pts) }
    }
}
