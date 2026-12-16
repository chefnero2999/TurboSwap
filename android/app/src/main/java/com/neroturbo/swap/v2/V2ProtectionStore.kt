package com.neroturbo.swap.v2

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Private copy and integrity boundary. Does not load ONNX or validate model rights. */
internal object V2ProtectionStore {
    fun import(directory: File, openInput: () -> InputStream, bytes: Long, sha: String, checkActive: () -> Unit) {
        require(directory.isDirectory || directory.mkdirs()) { "Unable to create model directory" }
        val tmp = File.createTempFile("import-", ".partial", directory)
        try {
            // Complete and close both provider and local streams before commit.
            openInput().use { input ->
                tmp.outputStream().use { out -> V2VerifiedCopy.copy(input, out, bytes, sha, checkActive) {} }
            }
            checkActive()
            Files.move(tmp.toPath(), File(directory, "xseg.onnx").toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally { tmp.delete() }
    }
    fun verify(model: File, bytes: Long, sha: String, checkActive: () -> Unit) {
        check(model.isFile && model.length() == bytes) { "Protection model is missing" }
        model.inputStream().use { input ->
            V2VerifiedCopy.copy(input, object : OutputStream() {
                override fun write(b: Int) = Unit
                override fun write(b: ByteArray, off: Int, len: Int) = Unit
            }, bytes, sha, checkActive) {}
        }
    }
}
