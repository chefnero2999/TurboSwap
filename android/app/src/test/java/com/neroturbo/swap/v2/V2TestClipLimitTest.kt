package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2TestClipLimitTest {
    @Test fun relativeLimitAndMinimumFrames() {
        val limit = V2TestClipLimit(5_000_000L)
        assertFalse(limit.shouldStopBefore(1_000_000L, 0))
        assertFalse(limit.shouldStopBefore(6_000_000L, 1))
        assertFalse(limit.shouldStopBefore(5_999_999L, 2))
        assertTrue(limit.shouldStopBefore(6_000_000L, 2))
    }
    @Test fun fullRenderNeverStops() {
        val limit = V2TestClipLimit(null)
        assertFalse(limit.shouldStopBefore(0, 0))
        assertFalse(limit.shouldStopBefore(Long.MAX_VALUE, 100))
    }
}
