package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CancellationException

class V2ProtectionStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val bytes = "synthetic test model".toByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun directory(): File = File(temporary.root, "model")
    private fun install(data: ByteArray = bytes, sha: String = hash, check: () -> Unit = {}) =
        V2ProtectionStore.import(directory(), { ByteArrayInputStream(data) }, bytes.size.toLong(), sha, check)
    @Test fun verifiedAtomicImportAndVerify() {
        install()
        val model = File(directory(), "xseg.onnx")
        assertArrayEquals(bytes, model.readBytes())
        V2ProtectionStore.verify(model, bytes.size.toLong(), hash) {}
        assertEquals(listOf("xseg.onnx"), directory().list()?.toList())
    }
    @Test fun wrongHashOrLengthDoesNotReplaceExistingModel() {
        install(); val before = File(directory(), "xseg.onnx").readBytes()
        try { install(sha = "0".repeat(64)); fail("bad hash accepted") } catch (_: IllegalStateException) {}
        try { install(bytes + 1); fail("bad length accepted") } catch (_: IllegalStateException) {}
        assertArrayEquals(before, File(directory(), "xseg.onnx").readBytes())
        assertEquals(listOf("xseg.onnx"), directory().list()?.toList())
    }
    @Test fun cancelledImportDoesNotReplaceExistingModel() {
        install(); val before = File(directory(), "xseg.onnx").readBytes()
        try { install(check = { throw CancellationException("cancelled") }); fail("cancellation ignored") }
        catch (_: CancellationException) {}
        assertArrayEquals(before, File(directory(), "xseg.onnx").readBytes())
        assertEquals(listOf("xseg.onnx"), directory().list()?.toList())
    }
    @Test fun providerCloseFailureOccursBeforeReplacingExistingModel() {
        install(); val before = File(directory(), "xseg.onnx").readBytes()
        try {
            V2ProtectionStore.import(directory(), { object : ByteArrayInputStream(bytes) {
                override fun close() { throw java.io.IOException("provider close failed") }
            } }, bytes.size.toLong(), hash) {}
            fail("failed close ignored")
        } catch (_: java.io.IOException) {}
        assertArrayEquals(before, File(directory(), "xseg.onnx").readBytes())
        assertEquals(listOf("xseg.onnx"), directory().list()?.toList())
    }
    @Test fun verificationDetectsTampering() {
        install(); val file = File(directory(), "xseg.onnx")
        file.writeBytes(ByteArray(bytes.size))
        try { V2ProtectionStore.verify(file, bytes.size.toLong(), hash) {}; fail("tampering accepted") }
        catch (_: IllegalStateException) {}
    }
}
