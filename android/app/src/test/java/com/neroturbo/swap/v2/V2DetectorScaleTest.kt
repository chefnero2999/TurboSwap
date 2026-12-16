package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2DetectorScaleTest {
    @Test fun preservesDimensionsWhenDisabledOrAlreadySmall() {
        assertEquals(544 to 736, V2DetectorScale.size(544, 736, false))
        assertEquals(320 to 240, V2DetectorScale.size(320, 240, true))
        val x = 17.2345f
        assertEquals(java.lang.Float.floatToIntBits(x), java.lang.Float.floatToIntBits(V2DetectorScale.x(x, 544, 544)))
    }
    @Test fun mapsBothAxesBackAfterIndependentRounding() {
        val (w, h) = V2DetectorScale.size(544, 736, true)
        // Longest side is pinned to the ceiling; the other axis follows the aspect ratio.
        assertEquals(V2DetectorScale.maxExperimentalSide, h)
        assertEquals(473, w)  // 544 * 640 / 736, rounded
        assertEquals(544f, V2DetectorScale.x(w.toFloat(), 544, w), .001f)
        assertEquals(736f, V2DetectorScale.y(h.toFloat(), 736, h), .001f)
        assertEquals(272f, V2DetectorScale.x(w / 2f, 544, w), .001f)
        assertEquals(368f, V2DetectorScale.y(h / 2f, 736, h), .001f)
    }
    @Test fun portraitAndLandscapeAreBounded() {
        for ((w, h) in listOf(4000 to 3000, 3000 to 4000, 1920 to 1080, 1 to 10000)) {
            val (dw, dh) = V2DetectorScale.size(w, h, true)
            val cap = V2DetectorScale.maxExperimentalSide
            assertTrue(dw in 1..cap && dh in 1..cap)
            assertEquals(cap, maxOf(dw, dh))
        }
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsInvalidDimensions() { V2DetectorScale.size(0, 10, true) }
}
