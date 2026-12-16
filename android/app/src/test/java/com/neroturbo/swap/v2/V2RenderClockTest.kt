package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2RenderClockTest {
    @Test fun ticksEvenWithoutFramesAndFreezesAtStop() {
        val clock = V2RenderClock()
        assertNull(clock.elapsed(100))
        clock.start(1000)
        assertEquals(0L, clock.elapsed(900))
        assertEquals(5200L, clock.elapsed(6200))
        assertEquals(6000L, clock.stop(7000))
        assertEquals(6000L, clock.elapsed(50000))
        assertEquals(6000L, clock.stop(60000))
        clock.start(80000)
        assertEquals(200L, clock.elapsed(80200))
        clock.clear()
        assertNull(clock.elapsed(90000))
    }
}
