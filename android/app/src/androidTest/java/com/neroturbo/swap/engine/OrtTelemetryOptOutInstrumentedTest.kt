package com.neroturbo.swap.engine

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.system.Os
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Manifest and startup checks only; a network trace on a real device is still needed. */
@RunWith(AndroidJUnit4::class)
class OrtTelemetryOptOutInstrumentedTest {
    @Test fun applicationSetsOptOutAndRemovesInitializer() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("1", Os.getenv("ORT_DISABLE_TELEMETRY"))
        try {
            @Suppress("DEPRECATION")
            context.packageManager.getProviderInfo(ComponentName(context.packageName, "ai.onnxruntime.TelemetryInitializer"), 0)
            fail("ORT telemetry initializer is registered")
        } catch (_: PackageManager.NameNotFoundException) { }
    }
}
