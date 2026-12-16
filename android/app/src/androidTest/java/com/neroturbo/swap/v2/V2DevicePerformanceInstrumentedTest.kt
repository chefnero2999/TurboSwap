package com.neroturbo.swap.v2

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Runs only when Android instrumentation is explicitly executed; no separate probe app. */
@RunWith(AndroidJUnit4::class)
class V2DevicePerformanceInstrumentedTest {
    @Test fun snapshotIsAggregateAndOnlyContainsKnownMetrics() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sampler = V2DevicePerformance.create(context)
        sampler.sample(force = true)
        val result = sampler.summary()
        assertTrue(result.keys.all { it in setOf("samples", "failures", "maxProcessPssKiB", "minSystemAvailableKiB", "maxThermalStatus") })
        assertTrue(result.values.all { it >= 0 })
        assertEquals(1L, (result["samples"] ?: 0L) + (result["failures"] ?: 0L))
        result["maxThermalStatus"]?.let { assertTrue(it in 0..6) }
    }
}
