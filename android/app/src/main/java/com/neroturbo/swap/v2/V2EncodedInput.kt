package com.neroturbo.swap.v2

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest

/** Bounded memory-only read; caller owns and should clear the returned array. */
internal object V2EncodedInput {
    fun read(input: InputStream, maxBytes: Int = V2ImageLimits.maxEncodedBytes): ByteArray {
        require(maxBytes > 0)
        return ByteArrayOutputStream().use { output ->
            val chunk = ByteArray(32 * 1024)
            var count: Int
            var total = 0L
            try {
                while (input.read(chunk).also { count = it } != -1) {
                    check(count > 0) { "V2 photo stream made no progress" }
                    total += count
                    require(total <= maxBytes) { "V2 photo exceeds the input limit" }
                    output.write(chunk, 0, count)
                }
                output.toByteArray()
            } finally { chunk.fill(0) }
        }
    }
    fun digest(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
    fun matches(expected: ByteArray, current: ByteArray): Boolean {
        val actual = digest(current)
        return try { MessageDigest.isEqual(expected, actual) } finally { actual.fill(0) }
    }
}
