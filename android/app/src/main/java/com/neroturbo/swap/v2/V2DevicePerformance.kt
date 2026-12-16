package com.neroturbo.swap.v2

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock

/** Only this app process is sampled; external/native processes and GPU allocations may be missed. */
internal object V2DevicePerformance {
    fun create(context: Context): V2PerformanceSampler {
        val app = context.applicationContext
        return V2PerformanceSampler(SystemClock::elapsedRealtime, {
            val pss = try { Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss.toLong().takeIf { it > 0 } }
                catch (_: Exception) { null }
            val available = try {
                val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val info = ActivityManager.MemoryInfo(); manager.getMemoryInfo(info)
                info.availMem.takeIf { it >= 0 }?.div(1024L)
            } catch (_: Exception) { null }
            val thermal = try { (app.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus }
                catch (_: Exception) { null }
            V2PerformanceSampler.Sample(pss, available, thermal)
        })
    }
}
