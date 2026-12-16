package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2ResultStoreTest {
    private fun result(version: Long) = V2JobResult(version, intArrayOf(0xff123456.toInt()), 1, 1, 0.0, 0.0, 0.0, 0.0, 0.0)

    @Test fun replacedResultWaitsForLeaseAndThenClears() {
        val store = V2ResultStore()
        val first = result(1)
        assertTrue(store.publish(first) { true })
        val lease = store.acquire { true }!!
        val second = result(2)
        assertTrue(store.publish(second) { true })
        assertNotEquals(0, first.pixels[0])
        lease.close(); lease.close()
        assertEquals(0, first.pixels[0])
        store.close()
        assertEquals(0, second.pixels[0])
    }

    @Test fun staleOrClosedResultsAreClearedAndCannotBeAcquired() {
        val store = V2ResultStore()
        val stale = result(1)
        assertFalse(store.publish(stale) { false })
        assertEquals(0, stale.pixels[0])
        val live = result(2)
        assertTrue(store.publish(live) { true })
        assertNull(store.acquire { false })
        assertEquals(0, live.pixels[0])
        store.close()
        val after = result(3)
        assertFalse(store.publish(after) { true })
        assertEquals(0, after.pixels[0])
    }

    @Test fun clearRetiresBorrowedResultWithoutMutatingUntilRelease() {
        val store = V2ResultStore()
        val photo = result(1)
        store.publish(photo) { true }
        val lease = store.acquire { true }!!
        store.clear()
        assertNull(store.acquire { true })
        assertNotEquals(0, photo.pixels[0])
        lease.close()
        assertEquals(0, photo.pixels[0])
    }
}
