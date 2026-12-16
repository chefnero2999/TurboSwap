package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2RegionMasksTest {
    @Test fun selectsOnlyTappedConnectedRegionAndProtectsForeground() {
        val width = 5; val height = 4
        val confidence = floatArrayOf(
            1f,1f,0f,1f,1f,
            1f,1f,0f,1f,1f,
            0f,1f,0f,0f,0f,
            1f,1f,0f,0f,1f
        )
        val protect = ByteArray(width * height).apply { this[6] = 1 }
        val inputCopy = confidence.copyOf()
        val result = V2RegionMasks.connectedAt(confidence, width, height, 0, 0, .5f, protect = protect)
        assertEquals(1, result[0].toInt()); assertEquals(1, result[1].toInt()); assertEquals(1, result[5].toInt())
        assertEquals(0, result[6].toInt()); assertEquals(0, result[3].toInt()); assertEquals(0, result[16].toInt())
        assertArrayEquals(inputCopy, confidence, 0f)
    }
    @Test fun subjectMaskKeepsSelectionInsideChosenPerson() {
        val confidence = FloatArray(12) { 1f }
        val subject = ByteArray(12) { if (it % 4 < 2) 1 else 0 }
        val result = V2RegionMasks.connectedAt(confidence, 4, 3, 0, 0, .5f, subject)
        assertEquals(6, result.count { it.toInt() == 1 })
        assertEquals(0, result[2].toInt())
    }
    @Test fun invalidOrProtectedSeedReturnsEmptyAndDiagonalDoesNotJoin() {
        val confidence = floatArrayOf(1f, 0f, 0f, 1f)
        assertEquals(1, V2RegionMasks.connectedAt(confidence, 2, 2, 0, 0, .5f).count { it.toInt() == 1 })
        val protect = byteArrayOf(1,0,0,0)
        assertTrue(V2RegionMasks.connectedAt(confidence, 2, 2, 0, 0, .5f, protect = protect).all { it.toInt() == 0 })
        assertTrue(V2RegionMasks.connectedAt(confidence, 2, 2, 1, 0, .5f).all { it.toInt() == 0 })
    }
    @Test fun rejectsInvalidInputs() {
        fun bad(block: () -> Unit) { try { block(); fail("invalid mask accepted") } catch (_: IllegalArgumentException) {} }
        bad { V2RegionMasks.connectedAt(floatArrayOf(Float.NaN), 1, 1, 0, 0, .5f) }
        bad { V2RegionMasks.connectedAt(floatArrayOf(1f), 1, 1, 0, 0, 1.1f) }
        bad { V2RegionMasks.connectedAt(floatArrayOf(1f), 1, 1, 0, 0, .5f, byteArrayOf(2)) }
        bad { V2RegionMasks.connectedAt(floatArrayOf(1f), 1, 1, -1, 0, .5f) }
        bad { V2RegionMasks.connectedAt(floatArrayOf(1f), 100000, 100000, 0, 0, .5f) }
    }
}
