package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2FrameDiagnosticsTest {
    @Test fun snapshotUsesCopiesAndClearsThemOnClose() {
        val n=224; val original=intArrayOf(0xffabcdef.toInt()); val output=intArrayOf(0xff123456.toInt())
        val points=FloatArray(10){it.toFloat()}; val transform=doubleArrayOf(1.0,0.0,0.0,0.0,1.0,0.0)
        val aligned=FloatArray(3*n*n){.2f}; val model=FloatArray(3*n*n){.7f}
        val mask=FloatArray(n*n){.8f}; val alpha=FloatArray(n*n){.5f}; val protection=FloatArray(n*n){.3f}
        val s=V2FrameDiagnostics.capture(1,1,12345,original,points,transform,aligned,model,mask,alpha,protection,output,true,false,false)
        assertEquals(12345L,s.presentationTimeUs); assertEquals(.7f,s.modelImageRgb[0],0f)
        original[0]=0; model[0]=0f
        assertNotEquals(0,s.originalArgb[0]); assertEquals(.7f,s.modelImageRgb[0],0f)
        s.close(); s.close()
        assertEquals(0,s.compositeArgb[0]); assertEquals(0f,s.modelImageRgb[0],0f)
        assertEquals(0f,s.protection!![0],0f); assertEquals(0.0,s.forward[0],0.0)
        assertEquals(.5f,alpha[0],0f) // caller buffers were never altered
    }
    @Test fun captureRejectsOversizeAndWrongShapes() {
        assertThrows(IllegalArgumentException::class.java) { V2FrameDiagnostics.validateFrameSize(4096,4096) }
        assertThrows(IllegalArgumentException::class.java) { V2FrameDiagnostics.validateFrameSize(Int.MAX_VALUE,Int.MAX_VALUE) }
        assertThrows(IllegalArgumentException::class.java) {
            V2FrameDiagnostics.capture(1,1,0,intArrayOf(1),FloatArray(10),DoubleArray(6),FloatArray(0),FloatArray(0),FloatArray(0),FloatArray(0),null,intArrayOf(1),false,false,false)
        }
    }
    @Test fun optionalProcessedAlphaDoesNotChangeComposite() {
        val n=224; val original=IntArray(n*n){0xff112233.toInt()}
        val model=FloatArray(3*n*n){.8f}; val mask=FloatArray(n*n){1f}
        val matrix=doubleArrayOf(1.0,0.0,0.0,0.0,1.0,0.0)
        val normal=V2Composite.blend(original,n,n,matrix,model,mask)
        val profile=V2Composite.Profile(); profile.captureAlpha=true
        val diagnostic=V2Composite.blendProfiledWithProtection(original,n,n,matrix,model,mask,false,null,profile,null)
        assertArrayEquals(normal,diagnostic); assertEquals(n*n,profile.diagnosticAlpha.size)
        assertTrue(profile.diagnosticAlpha[112*n+112]>0f)
        assertEquals(0f,profile.diagnosticAlpha[0],0f)
    }
}
