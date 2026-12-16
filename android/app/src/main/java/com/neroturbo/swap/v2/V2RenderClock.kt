package com.neroturbo.swap.v2

/** Monotonic wall time from render request until rendering stops; Gallery save excluded. */
internal class V2RenderClock {
    private var start: Long? = null
    private var stopped: Long? = null
    @Synchronized fun start(nowMs: Long) { start = nowMs; stopped = null }
    @Synchronized fun clear() { start = null; stopped = null }
    @Synchronized fun elapsed(nowMs: Long): Long? = stopped ?: start?.let { (nowMs - it).coerceAtLeast(0) }
    @Synchronized fun stop(nowMs: Long): Long? {
        val value = elapsed(nowMs)
        if (value != null) stopped = value
        return value
    }
}
