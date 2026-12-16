package com.neroturbo.swap.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Geometry-only synthetic regression; not proof of real mouth quality or tracking. */
class V2MouthBlendExperimentTest {
    @Test fun optionalMouthBlendPreservesCenterButNotWholeFace() {
        val n = 224; val base = 0xff112233.toInt()
        val original = IntArray(n*n) { base }
        val image = FloatArray(3*n*n); java.util.Arrays.fill(image, 0, n*n, 1f)
        val mask = FloatArray(n*n) { 1f }
        val m = doubleArrayOf(1.0,0.0,0.0,0.0,1.0,0.0)
        val pts = floatArrayOf(80f,60f,140f,60f,110f,90f,85f,120f,135f,120f)
        val out = V2Composite.blendExperimental(original,n,n,m,image,mask,false,pts)
        assertEquals(base,out[120*n+110]); assertNotEquals(base,out[70*n+110])
        assertNotEquals(base,V2Composite.blend(original,n,n,m,image,mask)[120*n+110])
    }
}

/** Only proves the wider geometric selection on artificial pixels. */
class V2WideMouthExperimentTest {
    @Test fun wideRegionRetainsMoreOriginalButDoesNotAlterTheWholeFace() {
        val n=224; val base=0xff112233.toInt(); val original=IntArray(n*n){base}
        val image=FloatArray(3*n*n); java.util.Arrays.fill(image,0,n*n,1f)
        val mask=FloatArray(n*n){1f}; val m=doubleArrayOf(1.0,0.0,0.0,0.0,1.0,0.0)
        val pts=floatArrayOf(80f,60f,140f,60f,110f,90f,85f,120f,135f,120f)
        val normal=V2Composite.blendExperimental(original,n,n,m,image,mask,false,pts)
        val wide=V2Composite.blendProfiledWideMouth(original,n,n,m,image,mask,false,pts,null,null)
        assertNotEquals(base,normal[120*n+145])
        assertEquals(base,wide[120*n+145])
        assertNotEquals(base,wide[70*n+110])
    }
}
