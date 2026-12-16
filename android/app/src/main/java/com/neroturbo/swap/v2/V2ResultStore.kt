package com.neroturbo.swap.v2

import java.util.concurrent.atomic.AtomicBoolean

/** Activity-scoped owner of one in-memory result; borrowed results are retired safely. */
internal class V2ResultStore : AutoCloseable {
    private class Entry(val result: V2JobResult, var leases: Int = 0, var retired: Boolean = false)
    private val lock = Any()
    private var current: Entry? = null
    private var closed = false

    internal class Lease internal constructor(val result: V2JobResult, private val release: () -> Unit) : AutoCloseable {
        private val released = AtomicBoolean(false)
        override fun close() { if (released.compareAndSet(false, true)) release() }
    }

    private fun retire(entry: Entry?) {
        if (entry == null || entry.retired) return
        entry.retired = true
        if (entry.leases == 0) entry.result.close()
    }

    /** Takes ownership on success and failure. isCurrent must not call back into this store. */
    fun publish(result: V2JobResult, isCurrent: (Long) -> Boolean): Boolean = synchronized(lock) {
        val valid = try { !closed && isCurrent(result.version) } catch (t: Throwable) { result.close(); throw t }
        if (!valid) { result.close(); return@synchronized false }
        retire(current)
        current = Entry(result)
        true
    }

    fun acquire(isCurrent: (Long) -> Boolean): Lease? = synchronized(lock) {
        val entry = current ?: return@synchronized null
        if (closed || !isCurrent(entry.result.version)) {
            current = null; retire(entry); return@synchronized null
        }
        entry.leases++
        Lease(entry.result) {
            synchronized(lock) {
                check(entry.leases > 0)
                entry.leases--
                if (entry.retired && entry.leases == 0) entry.result.close()
            }
        }
    }

    fun clear() = synchronized(lock) { val old = current; current = null; retire(old) }
    override fun close() = synchronized(lock) {
        if (!closed) { closed = true; val old = current; current = null; retire(old) }
    }
}
