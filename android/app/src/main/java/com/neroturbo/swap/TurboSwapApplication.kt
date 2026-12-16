package com.neroturbo.swap

import android.app.Application
import android.content.Context
import android.system.Os

/** Set the documented ORT opt-out before any ContentProvider or ORT class initializes.
 * attachBaseContext runs separately in every app process.
 * The manifest also removes ORT's optional telemetry initializer. */
class TurboSwapApplication : Application() {
    override fun attachBaseContext(base: Context) {
        // Fail closed rather than silently initialize the runtime with telemetry enabled.
        Os.setenv("ORT_DISABLE_TELEMETRY", "1", true)
        super.attachBaseContext(base)
    }
}
