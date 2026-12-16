package com.neroturbo.swap.v2

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Stream with exact-size and SHA-256 checks. Callers own and clean any partial file. */
internal object V2VerifiedCopy {
    fun copy(input: InputStream, output: OutputStream, expectedBytes: Long, expectedSha256: String,
             checkActive: () -> Unit, progress: (Long) -> Unit) {
        require(expectedBytes > 0 && expectedSha256.matches(Regex("[0-9a-f]{64}")))
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            checkActive()
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) continue
            total += n
            check(total <= expectedBytes) { "Unexpected V2 model size" }
            hash.update(buffer, 0, n)
            output.write(buffer, 0, n)
            progress(total)
        }
        checkActive()
        check(total == expectedBytes) { "Unexpected V2 model size" }
        val actual = hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        check(MessageDigest.isEqual(actual.toByteArray(Charsets.US_ASCII), expectedSha256.toByteArray(Charsets.US_ASCII))) {
            "V2 model integrity check failed"
        }
    }
}
