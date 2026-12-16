package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CancellationException

class V2VerifiedCopyTest {
    private val text = "abc".toByteArray()
    private val sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    @Test fun validBytesPassAndProgressIsReported() {
        val dest = ByteArrayOutputStream(); var progress = 0L
        V2VerifiedCopy.copy(ByteArrayInputStream(text), dest, 3, sha, {}, { progress = it })
        assertArrayEquals(text, dest.toByteArray()); assertEquals(3L, progress)
    }
    @Test fun shortAndOversizeAreRejected() {
        for (size in listOf(2L, 4L)) {
            try { V2VerifiedCopy.copy(ByteArrayInputStream(text), ByteArrayOutputStream(), size, sha, {}, {}); fail("accepted size $size") }
            catch (_: IllegalStateException) {}
        }
    }
    @Test fun badHashIsRejected() {
        try { V2VerifiedCopy.copy(ByteArrayInputStream(text), ByteArrayOutputStream(), 3, "0".repeat(64), {}, {}); fail("accepted wrong hash") }
        catch (_: IllegalStateException) {}
    }
    @Test fun cancellationPropagates() {
        try { V2VerifiedCopy.copy(ByteArrayInputStream(text), ByteArrayOutputStream(), 3, sha, { throw CancellationException() }, {}); fail("ignored cancel") }
        catch (_: CancellationException) {}
    }
}
