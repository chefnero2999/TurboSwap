package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2OcclusionPreparationTest {
    private val pixels = 224 * 224
    @Test fun rgbChwBecomesBgrHwcWithoutChangingSolidColors() {
        val rgb = FloatArray(3*pixels)
        for (i in 0 until pixels) { rgb[i]=1f; rgb[pixels+i]=128f/255f; rgb[2*pixels+i]=32f/255f }
        val out = V2OcclusionPreparation.fromRgbNchw(rgb)
        assertEquals(256*256*3, out.size)
        for (p in listOf(0, 10*256+20, 255*256+255)) {
            assertEquals(32f/255f,out[p*3],0f)
            assertEquals(128f/255f,out[p*3+1],0f)
            assertEquals(1f,out[p*3+2],0f)
        }
        assertEquals(1f, rgb[0], 0f)
    }
    @Test fun protectionPolarityThresholdAndResizeAreExplicit() {
        val raw = FloatArray(256*256) { .05f }
        val protected = V2OcclusionPreparation.rawToProtection(raw)
        assertEquals(pixels, protected.size)
        assertTrue(protected.all { it==1f })
        val face = V2OcclusionPreparation.rawToProtection(FloatArray(256*256) { 1f })
        assertTrue(face.all { it==0f })
        val soft = V2OcclusionPreparation.rawToProtection(FloatArray(256*256) { .5f })
        assertTrue(soft.all { kotlin.math.abs(it-.5f) < 1e-6f })
    }
    @Test fun optimizedResizeHasExactReferenceParityAcrossPatterns() {
        val random = java.util.Random(37)
        repeat(8) { trial ->
            val input = FloatArray(3*pixels) {
                when (trial) { 0 -> 0f; 1 -> 1f; 2 -> random.nextFloat(); else -> random.nextInt(256)/255f }
            }
            assertArrayEquals(V2OcclusionPreparationReference.fromRgbNchw(input),
                V2OcclusionPreparation.fromRgbNchw(input), 0f)
        }
    }
    @Test fun rejectsBadInputAndNonFiniteOutput() {
        for (bad in listOf(FloatArray(1), FloatArray(3*pixels) { Float.NaN }, FloatArray(3*pixels) { 1.1f })) {
            try { V2OcclusionPreparation.fromRgbNchw(bad); fail("invalid input accepted") }
            catch (_: IllegalArgumentException) { }
        }
        try { V2OcclusionPreparation.rawToProtection(FloatArray(256*256) { Float.NaN }); fail("NaN accepted") }
        catch (_: IllegalArgumentException) { }
    }
}
