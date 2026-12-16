package com.neroturbo.swap.v2

/** Converts stage tensors to opaque display pixels; no model or media I/O. */
internal object V2DiagnosticPixels {
    private fun channel(value: Float): Int {
        require(value.isFinite()) { "Invalid diagnostic pixel" }
        return (value.coerceIn(0f, 1f) * 255f).toInt()
    }
    fun rgb(tensor: FloatArray, width: Int, height: Int): IntArray {
        require(width > 0 && height > 0 && width.toLong() * height <= 4_194_304)
        val n = width * height
        require(tensor.size == n * 3)
        return IntArray(n) { i ->
            (0xff shl 24) or (channel(tensor[i]) shl 16) or
                (channel(tensor[n+i]) shl 8) or channel(tensor[2*n+i])
        }
    }
    fun mask(tensor: FloatArray, width: Int, height: Int): IntArray {
        require(width > 0 && height > 0 && width.toLong() * height <= 4_194_304)
        val n = width * height
        require(tensor.size == n)
        return IntArray(n) { i ->
            val v = channel(tensor[i]); (0xff shl 24) or (v shl 16) or (v shl 8) or v
        }
    }
}
