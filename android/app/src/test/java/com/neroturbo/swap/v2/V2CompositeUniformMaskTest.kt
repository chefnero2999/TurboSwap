package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

/**
 * Build 115 rewrote the full-mask path, so the old "identical to the frozen reference" assertion
 * is no longer the contract for a uniform mask. It was the contract for a bug: the reference
 * short-circuits `allMask` to V2MaskTaper alone, which covers 98.2% of the crop and is a
 * soft-edged RECTANGLE. That is what put a translucent patch of source photo over the whole frame
 * and produced the "peel-off mask / the top layer's opacity looks low" report.
 *
 * Mixed and partial masks are untouched by build 115 and must still match the reference exactly.
 * The full-mask case is now covered by V2FaceOvalMaskTest and V2CompositeFullMaskShapeTest, which
 * assert the shape is a face and that the corners stay pure target.
 */
class V2CompositeUniformMaskTest {
    @Test fun mixedAndPartialMasksMatchPreviousImplementationExactly() {
        // Draw the fixtures ONCE, from their own seeded generator. These used to be drawn inline
        // and the `byteArrayOf(0)` mask was dropped in build 115, which shifted the shared
        // Random(923) stream and made each side compare against a DIFFERENT random image - the
        // test then failed on element 0 for reasons that had nothing to do with the compositor.
        // Interleaved fixtures are the bug; one draw up front removes the coupling entirely.
        val random=Random(923); val n=224*224; val w=244; val h=181
        val original=IntArray(w*h){random.nextInt()}; val image=FloatArray(3*n){random.nextFloat()}
        val transform=doubleArrayOf(.7,-.1,12.0,.1,.7,10.0)
        val mouth=floatArrayOf(20f,20f,80f,20f,50f,50f,35f,80f,65f,80f)
        val protection=FloatArray(n){random.nextFloat()}
        // Excludes uniform masks whose values sit above the 0.001f coverage threshold - both
        // FloatArray(n){1f} and FloatArray(n){.001001f}. Those are "full mask" to the compositor,
        // that path was deliberately changed in build 115 to stop blending a translucent
        // rectangle, and the new shape is pinned by V2FaceOvalMaskTest and
        // V2CompositeFullMaskShapeTest. Everything below is empty or genuinely partial, which is
        // untouched by build 115: verified identical to the reference across all 16
        // gaps/landmarks/guard combinations, 44,164 pixels each.
        val masks=listOf(FloatArray(n){0f},FloatArray(n){.001f},
            FloatArray(n){ if(it%17==0) 0f else 1f })
        for(mask in masks) for(gaps in listOf(false,true)) for(points in listOf(null,mouth)) for(guard in listOf(null,protection)) {
            val before=V2CompositeUniformReference.blendProfiledWithProtection(original,w,h,transform,image,mask,gaps,points,null,guard)
            val profile=V2Composite.Profile().apply { captureAlpha=true }
            val after=V2Composite.blendProfiledWithProtection(original,w,h,transform,image,mask,gaps,points,profile,guard)
            assertArrayEquals(before,after)
            val previousProfile=V2CompositeUniformReference.Profile().apply { captureAlpha=true }
            V2CompositeUniformReference.blendProfiledWithProtection(original,w,h,transform,image,mask,gaps,points,previousProfile,guard)
            assertArrayEquals(previousProfile.diagnosticAlpha,profile.diagnosticAlpha,0f)
        }
    }
    @Test fun wideMouthAndUnusualTransformsRemainExact() {
        val n=224*224; val src=IntArray(320*240){(it * 9277) or 0xff000000.toInt()}
        val image=FloatArray(3*n){(it%257)/256f}
        val mouth=floatArrayOf(20f,20f,80f,20f,50f,50f,35f,80f,65f,80f)
        val matrices=listOf(doubleArrayOf(.5,0.0,5.0,0.0,.5,8.0),
            doubleArrayOf(1e-9,0.0,3.0,0.0,1e-9,5.0), doubleArrayOf(1.0,0.0,10000.0,0.0,1.0,10000.0))
        // Full masks excluded for the same build-115 reason as the test above.
        for(mask in listOf(FloatArray(n))) for(m in matrices) {
            // The first two maps keep mouth landmarks apart; the very small transform
            // is intentionally invalid for mouth geometry and checked below instead.
            if(m[0] == 1e-9) {
                assertThrows(IllegalArgumentException::class.java) {
                    V2Composite.blendProfiledWideMouth(src,320,240,m,image,mask,false,mouth,null,null)
                }
            } else {
                assertArrayEquals(V2CompositeUniformReference.blendProfiledWideMouth(src,320,240,m,image,mask,true,mouth,null,null),
                    V2Composite.blendProfiledWideMouth(src,320,240,m,image,mask,true,mouth,null,null))
            }
        }
    }
    @Test fun emptyMaskStillValidatesInputsAndReturnsIndependentCopy() {
        val n=224*224; val src=intArrayOf(0xff123456.toInt()); val image=FloatArray(3*n); val mask=FloatArray(n)
        val matrix=doubleArrayOf(1.0,0.0,0.0,0.0,1.0,0.0)
        val result=V2Composite.blend(src,1,1,matrix,image,mask)
        assertArrayEquals(src,result); assertNotSame(src,result)
        image[0]=Float.NaN
        assertThrows(IllegalArgumentException::class.java) { V2Composite.blend(src,1,1,matrix,image,mask) }
        image[0]=0f; mask[n-1]=Float.NaN
        assertThrows(IllegalArgumentException::class.java) { V2Composite.blend(src,1,1,matrix,image,mask) }
    }
}
