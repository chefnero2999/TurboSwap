package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class V2ModelArchiveTest {
    private fun sha(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> files.forEach { (name, bytes) -> z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() } }
        return out.toByteArray()
    }
    @Test fun realRecoveryArchiveWhenProvided() {
        val path = System.getenv("V2_TEST_ARCHIVE") ?: return
        val d = Files.createTempDirectory("v2-real-archive").toFile()
        val entries = listOf(
            V2ArchiveEntry("identity.onnx", 209143662L, "b4e1a537bbad9122689482109079ca76d2c39335d51969eba265958de8d32743"),
            V2ArchiveEntry("predictor.onnx", 82880451L, "7a871f1adeff7077a0cf28dee25cdf64d5b58f4142fa9d4e78ebda3de56344c8"),
            V2ArchiveEntry("dynamic_swap.onnx", 376021L, "26f5e8ca4ac00e2419c9409e394553e3cde5e1906e43e9b65e31f212ae0627ce"))
        try {
            java.io.File(path).inputStream().use { V2ModelArchive.install(it, d, entries, {}, {}) }
            for (e in entries) assertEquals(e.size, d.resolve(e.name).length())
        } finally { d.deleteRecursively() }
    }
    @Test fun verifiesInstallsAndExportsArchive() {
        val d = Files.createTempDirectory("v2archive").toFile()
        try {
            val a = "identity".toByteArray(); val b = "predictor".toByteArray(); val c = "swap".toByteArray()
            val specs = listOf(V2ArchiveEntry("identity.onnx", a.size.toLong(), sha(a)), V2ArchiveEntry("predictor.onnx", b.size.toLong(), sha(b)), V2ArchiveEntry("dynamic_swap.onnx", c.size.toLong(), sha(c)))
            val bytes = zip("identity.onnx" to a, "predictor.onnx" to b, "dynamic_swap.onnx" to c)
            V2ModelArchive.install(ByteArrayInputStream(bytes), d, specs, {}, {})
            assertArrayEquals(a, d.resolve("identity.onnx").readBytes())
            val out = ByteArrayOutputStream(); V2ModelArchive.export(out, specs, d) {}
            val copy = d.resolve("copy"); V2ModelArchive.install(ByteArrayInputStream(out.toByteArray()), copy, specs, {}, {})
            assertArrayEquals(c, copy.resolve("dynamic_swap.onnx").readBytes())
        } finally { d.deleteRecursively() }
    }
    @Test fun rejectsWrongMissingAndUnsafeEntriesWithoutReplacingExistingFiles() {
        val d = Files.createTempDirectory("v2archive").toFile()
        try {
            val a = "expected".toByteArray(); val b = "second".toByteArray()
            val specs = listOf(V2ArchiveEntry("a.onnx", a.size.toLong(), sha(a)), V2ArchiveEntry("b.onnx", b.size.toLong(), sha(b)))
            d.resolve("a.onnx").writeText("old")
            for (bad in listOf(zip("a.onnx" to a), zip("a.onnx" to "bad".toByteArray(), "b.onnx" to b), zip("a.onnx" to a, "../evil" to b))) {
                try { V2ModelArchive.install(ByteArrayInputStream(bad), d, specs, {}, {}); fail("must reject") } catch (_: IllegalStateException) { }
                assertEquals("old", d.resolve("a.onnx").readText())
                assertFalse(d.resolve("evil").exists())
                assertFalse(d.listFiles()!!.any { it.name.endsWith(".partial") })
            }
        } finally { d.deleteRecursively() }
    }
}
