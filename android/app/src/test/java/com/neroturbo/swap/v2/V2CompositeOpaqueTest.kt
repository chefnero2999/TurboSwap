package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class V2CompositeOpaqueTest {
    @Test fun opaqueFastPathMatchesReferenceWithMasksAndProtection() {
        val r=Random(662);val n=224*224;val w=300;val h=220
        val src=IntArray(w*h){r.nextInt()};val rgb=FloatArray(3*n){r.nextFloat()}
        val transforms=listOf(doubleArrayOf(.75,-.15,12.0,.15,.75,6.0),
            doubleArrayOf(1.0,0.0,-1.5,0.0,1.0,-.25), doubleArrayOf(.4,0.0,30.0,0.0,.4,10.0))
        val mouth=floatArrayOf(20f,20f,80f,20f,50f,50f,35f,80f,65f,80f)
        val masks=listOf(FloatArray(n),FloatArray(n){1f},FloatArray(n){if(it%67==0) 0f else 1f},
            FloatArray(n){if(it%224 in 40..160 && it/224 in 35..180) 1f else 0f})
        val protects=listOf(null,FloatArray(n){if(it%37==0) 1f else 0f},FloatArray(n){r.nextFloat()})
        for(mask in masks) for(transform in transforms) for(gaps in listOf(false,true))
            for(points in listOf(null,mouth)) for(protection in protects) {
                assertArrayEquals(V2CompositeOpaqueReference.blendProfiledWithProtection(src,w,h,transform,rgb,mask,gaps,points,null,protection),
                    V2Composite.blendProfiledWithProtection(src,w,h,transform,rgb,mask,gaps,points,null,protection))
                if(points!=null) assertArrayEquals(V2CompositeOpaqueReference.blendProfiledWideMouth(src,w,h,transform,rgb,mask,gaps,points,null,protection),
                    V2Composite.blendProfiledWideMouth(src,w,h,transform,rgb,mask,gaps,points,null,protection))
            }
    }
}
