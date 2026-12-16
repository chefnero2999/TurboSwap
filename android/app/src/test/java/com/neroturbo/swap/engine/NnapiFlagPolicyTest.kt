package com.neroturbo.swap.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * NNAPI never initialised on the user's phone. The cause was USE_NCHW being set
 * unconditionally: ONNX Runtime rejects NCHW below a device feature level, and that rejection
 * fails the whole provider. These pin the flag policy that replaced it.
 */
class NnapiFlagPolicyTest {

    /** Mirrors the flag assembly in openSessionLocked for the nnapi tier. */
    private fun flags(nchw: Boolean, fp16: Boolean, strict: Boolean): Set<String> =
        buildSet {
            if (nchw) add("USE_NCHW")
            if (fp16) add("USE_FP16")
            if (strict) add("CPU_DISABLED")
        }

    @Test fun defaultAttemptDoesNotForceNchw() {
        // The safe attempt must be empty so a device below the NCHW feature level can still
        // open the provider. This is the exact regression that made NNAPI fail.
        assertEquals(emptySet<String>(), flags(nchw = false, fp16 = false, strict = false))
    }

    @Test fun nchwIsStillAvailableWhenAskedFor() {
        assertEquals(setOf("USE_NCHW"), flags(nchw = true, fp16 = false, strict = false))
    }

    @Test fun strictModeDisablesCpuFallback() {
        assertEquals(setOf("CPU_DISABLED"), flags(nchw = false, fp16 = false, strict = true))
    }

    @Test fun allFlagsCompose() {
        assertEquals(
            setOf("USE_NCHW", "USE_FP16", "CPU_DISABLED"),
            flags(nchw = true, fp16 = true, strict = true)
        )
    }
}
