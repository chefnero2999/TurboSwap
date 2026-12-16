package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2DiagnosticPixelsTest {
    @Test fun rgbIsPlanarOpaqueAndClamped() {
        val rgb = floatArrayOf(1f, -.1f, .5f, 2f, 0f, .25f)
        val actual = V2DiagnosticPixels.rgb(rgb, 2, 1)
        assertEquals(0xffff7f00.toInt(), actual[0])
        assertEquals(0xff00ff3f.toInt(), actual[1])
    }
    @Test fun grayscaleMaskIsOpaqueAndClamped() {
        assertArrayEquals(intArrayOf(0xff000000.toInt(), 0xff7f7f7f.toInt(), 0xffffffff.toInt()),
            V2DiagnosticPixels.mask(floatArrayOf(-1f, .5f, 2f), 3, 1))
    }
    @Test fun invalidNumbersAndDimensionsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { V2DiagnosticPixels.rgb(floatArrayOf(Float.NaN,0f,0f),1,1) }
        assertThrows(IllegalArgumentException::class.java) { V2DiagnosticPixels.mask(floatArrayOf(Float.POSITIVE_INFINITY),1,1) }
        assertThrows(IllegalArgumentException::class.java) { V2DiagnosticPixels.rgb(floatArrayOf(1f),2,2) }
        assertThrows(IllegalArgumentException::class.java) { V2DiagnosticPixels.mask(floatArrayOf(),Int.MAX_VALUE,Int.MAX_VALUE) }
    }
}
