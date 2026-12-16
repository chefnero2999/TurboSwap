package com.neroturbo.swap.v2

/**
 * Close every acquired resource in order, even if an earlier close fails. Preserve
 * the original render failure as primary; otherwise throw the first cleanup failure
 * and attach subsequent distinct failures. Invoke under NonCancellable when cleanup
 * includes suspending operations. This cannot guarantee a resource actually closes.
 */
internal object V2ResourceCleanup {
    suspend fun closeAll(primary: Throwable?, vararg close: suspend () -> Unit) {
        var failure = primary
        for (action in close) {
            try {
                action()
            } catch (t: Throwable) {
                if (failure == null) failure = t
                else if (failure !== t) failure.addSuppressed(t)
            }
        }
        if (primary == null && failure != null) throw failure
    }
}
