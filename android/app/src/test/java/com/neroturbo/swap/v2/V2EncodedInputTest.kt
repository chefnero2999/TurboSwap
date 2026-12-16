package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class V2EncodedInputTest {
    @Test fun exactLimitAndDigestMatch() {
        val bytes = byteArrayOf(1,2,3,4,5)
        assertArrayEquals(bytes, V2EncodedInput.read(ByteArrayInputStream(bytes), 5))
        val hash = V2EncodedInput.digest(bytes)
        assertTrue(V2EncodedInput.matches(hash, bytes))
        assertFalse(V2EncodedInput.matches(hash, byteArrayOf(1,2,3,4,6)))
        assertFalse(V2EncodedInput.matches(hash, byteArrayOf(1,2,3,4,5,6)))
    }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedInput() { V2EncodedInput.read(ByteArrayInputStream(ByteArray(6)), 5) }
    @Test(expected = IllegalStateException::class)
    fun rejectsUnproductiveStream() {
        val zero = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int = 0
        }
        V2EncodedInput.read(zero, 5)
    }
}
