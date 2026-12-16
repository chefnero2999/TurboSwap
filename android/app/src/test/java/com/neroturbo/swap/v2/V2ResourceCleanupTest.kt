package com.neroturbo.swap.v2

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class V2ResourceCleanupTest {
    private suspend inline fun <reified T : Throwable> expect(crossinline block: suspend () -> Unit): T {
        try { block() } catch (t: Throwable) {
            if (t is T) return t
            throw AssertionError("Wrong exception", t)
        }
        throw AssertionError("Expected exception")
    }
    @Test fun closesAllInOrderIncludingAfterErrors() = runBlocking {
        val order = mutableListOf<Int>()
        val first = IllegalStateException("processor")
        val second = IllegalArgumentException("detector")
        val thrown = expect<IllegalStateException> {
            V2ResourceCleanup.closeAll(null,
                { order.add(1); throw first },
                { order.add(2); throw second },
                { order.add(3) })
        }
        assertSame(first, thrown)
        assertEquals(listOf(1, 2, 3), order)
        assertArrayEquals(arrayOf(second), thrown.suppressed)
    }
    @Test fun preservesPrimaryFailureAndAttachesCleanupFailures() = runBlocking {
        val primary = IllegalStateException("render")
        val first = IllegalStateException("processor close")
        val second = IllegalStateException("encoder close")
        var closed = 0
        V2ResourceCleanup.closeAll(primary, { closed++; throw first },
            { closed++ }, { closed++; throw second })
        assertEquals(3, closed)
        assertArrayEquals(arrayOf(first, second), primary.suppressed)
    }
    @Test fun handlesDuplicateThrowableWithoutSelfSuppression() = runBlocking {
        val same = IllegalStateException("same")
        var lastClosed = false
        V2ResourceCleanup.closeAll(same, { throw same }, { lastClosed = true })
        assertTrue(lastClosed)
        assertTrue(same.suppressed.isEmpty())
    }
    @Test fun emptyAndSuccessfulCleanupDoNotThrow() = runBlocking {
        V2ResourceCleanup.closeAll(null)
        var count = 0
        V2ResourceCleanup.closeAll(null, {}, { count++ }, { count++ })
        assertEquals(2, count)
    }
}
