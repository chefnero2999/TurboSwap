package com.neroturbo.swap.v2

/**
 * Bounded aggregate sampling for an actual V2 job. Samples are snapshots, not a
 * true peak, reservation or GPU-memory measurement. Clock is monotonic ms.
 * No paths, media, per-frame history, device IDs or network traffic are stored.
 */
internal class V2PerformanceSampler(
    private val nowMs: () -> Long,
    private val collect: () -> Sample,
    private val intervalMs: Long = 2_000,
) {
    init { require(intervalMs > 0) }
    data class Sample(val processPssKiB: Long?, val systemAvailableKiB: Long?, val thermalStatus: Int?)
    private var lastAttempt: Long? = null
    private var count = 0L
    private var failed = 0L
    private var maxPss: Long? = null
    private var minAvailable: Long? = null
    private var maxThermal: Int? = null

    @Synchronized fun sample(force: Boolean = false) {
        val now = try { nowMs() } catch (_: Exception) { failed++; return }
        if (now < 0) { failed++; return }
        val last = lastAttempt
        if (!force && last != null && now >= last && now - last < intervalMs) return
        lastAttempt = now
        val sample = try { collect() } catch (_: Exception) { failed++; return }
        val pss = sample.processPssKiB?.takeIf { it > 0 }
        val available = sample.systemAvailableKiB?.takeIf { it >= 0 }
        val thermal = sample.thermalStatus?.takeIf { it in 0..6 }
        if (pss == null && available == null && thermal == null) { failed++; return }
        count++
        if (pss != null) maxPss = maxOf(maxPss ?: pss, pss)
        if (available != null) minAvailable = minOf(minAvailable ?: available, available)
        if (thermal != null) maxThermal = maxOf(maxThermal ?: thermal, thermal)
    }
    @Synchronized fun summary(): Map<String, Long> = buildMap {
        put("samples", count); put("failures", failed)
        maxPss?.let { put("maxProcessPssKiB", it) }
        minAvailable?.let { put("minSystemAvailableKiB", it) }
        maxThermal?.let { put("maxThermalStatus", it.toLong()) }
    }
}
