package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2ImageLimitsTest {
    @Test fun mapsLandmarksBackToFullSize() {
        val points = floatArrayOf(10f,20f,30f,20f,20f,30f,15f,40f,25f,40f)
        val out = V2ImageLimits.originalPoints(points, 100, 200, 1000, 2000)
        assertArrayEquals(floatArrayOf(100f,200f,300f,200f,200f,300f,150f,400f,250f,400f), out, 0f)
    }
    @Test fun permitsPreviewRounding() {
        V2ImageLimits.originalPoints(floatArrayOf(10f,20f,30f,20f,20f,30f,15f,40f,25f,40f), 100, 201, 1000, 2000)
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsChangedOrientation() {
        V2ImageLimits.originalPoints(FloatArray(10), 100, 200, 2000, 1000)
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsOutOfBoundsLandmarks() {
        V2ImageLimits.originalPoints(floatArrayOf(100f,20f,30f,20f,20f,30f,15f,40f,25f,40f), 100, 200, 1000, 2000)
    }
    @Test fun boundsAllMultiSourcePixelsWithoutOverflow() {
        V2ImageLimits.checkAllPixels(listOf(3_000_000, 3_000_000, 6_000_000))
        for (bad in listOf(emptyList(), listOf(0L), listOf(6_000_000L, 6_000_001L), listOf(Long.MAX_VALUE, 1L))) {
            try { V2ImageLimits.checkAllPixels(bad); fail("invalid set accepted: $bad") }
            catch (_: IllegalArgumentException) {}
        }
    }
    @Test fun sequentialVideoSourcesUsePerPhotoBoundsNotCombinedBounds() {
        V2ImageLimits.checkSequentialVideoPixels(List(10) { 48_000_000L })
        for (bad in listOf(emptyList(), listOf(0L))) {
            try { V2ImageLimits.checkSequentialVideoPixels(bad); fail("invalid set accepted: $bad") }
            catch (_: IllegalArgumentException) { }
        }
        assertEquals(4000 to 3000, V2ImageLimits.boundedVideoSize(4000, 3000))
        val scaled = V2ImageLimits.boundedVideoSize(8000, 6000)
        assertEquals(4000 to 3000, scaled)
        assertTrue(scaled.first.toLong() * scaled.second <= 12_000_000L)
        assertTrue(V2ImageLimits.boundedVideoSize(1, Int.MAX_VALUE).let { it.first.toLong() * it.second <= 12_000_000L })
        try { V2ImageLimits.checkAllPixels(listOf(12_000_000L, 12_000_000L)); fail("still limit changed") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun honorsCombinedMemoryLimit() {
        V2ImageLimits.checkCombinedPixels(6_000_000, 6_000_000)
        try { V2ImageLimits.checkCombinedPixels(6_000_001, 6_000_000); fail("oversized accepted") }
        catch (_: IllegalArgumentException) {}
        try { V2ImageLimits.checkCombinedPixels(Long.MAX_VALUE, 1); fail("overflow accepted") }
        catch (_: IllegalArgumentException) {}
    }
}
