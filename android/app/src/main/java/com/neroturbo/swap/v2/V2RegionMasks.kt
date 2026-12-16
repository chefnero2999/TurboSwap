package com.neroturbo.swap.v2

/**
 * Model-independent mask post-processing only. Does NOT detect people, clothing or hands.
 * A future local model must supply probabilities and any subject/protection masks.
 */
internal object V2RegionMasks {
    const val maxPixels = 4_000_000

    /**
     * Extract the 4-connected eligible component at a tap. `confidence` is per-pixel
     * class probability. `subject` optionally limits the selected person and `protect`
     * excludes foreground/hand regions (1=include/protect respectively). Result bytes
     * are 0 or 1. No storage, model inference, or mutation of input buffers occurs.
     */
    fun connectedAt(confidence: FloatArray, width: Int, height: Int, tapX: Int, tapY: Int,
                    threshold: Float, subject: ByteArray? = null, protect: ByteArray? = null): ByteArray {
        require(width > 0 && height > 0 && width.toLong() * height <= maxPixels) { "Invalid region dimensions" }
        val n = width * height
        require(confidence.size == n && (subject == null || subject.size == n) && (protect == null || protect.size == n))
        require(tapX in 0 until width && tapY in 0 until height && threshold.isFinite() && threshold in 0f..1f)
        require(confidence.all { it.isFinite() && it in 0f..1f }) { "Invalid region confidence" }
        require(subject == null || subject.all { it.toInt() == 0 || it.toInt() == 1 }) { "Invalid subject mask" }
        require(protect == null || protect.all { it.toInt() == 0 || it.toInt() == 1 }) { "Invalid protection mask" }
        val result = ByteArray(n)
        fun eligible(i: Int): Boolean = result[i].toInt() == 0 && confidence[i] >= threshold &&
            (subject == null || subject[i].toInt() == 1) && (protect == null || protect[i].toInt() == 0)
        val seed = tapY * width + tapX
        if (!eligible(seed)) return result
        val queue = IntArray(n)
        var head = 0; var tail = 0
        fun enqueue(i: Int) {
            if (eligible(i)) { result[i] = 1; queue[tail++] = i }
        }
        try {
            enqueue(seed)
            while (head < tail) {
                val i = queue[head++]; val x = i % width; val y = i / width
                if (x > 0) enqueue(i - 1)
                if (x + 1 < width) enqueue(i + 1)
                if (y > 0) enqueue(i - width)
                if (y + 1 < height) enqueue(i + width)
            }
            return result
        } finally { queue.fill(0) }
    }
}
