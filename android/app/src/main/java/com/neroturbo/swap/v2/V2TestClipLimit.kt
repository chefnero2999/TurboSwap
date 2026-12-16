package com.neroturbo.swap.v2

/** First frames are kept; time is relative to the first decoded timestamp, not container zero. */
internal class V2TestClipLimit(private val durationUs: Long?) {
    private var firstPtsUs: Long? = null
    fun shouldStopBefore(ptsUs: Long, writtenFrames: Int): Boolean {
        val first = firstPtsUs ?: ptsUs.also { firstPtsUs = it }
        val limit = durationUs ?: return false
        return writtenFrames >= 2 && ptsUs >= first && ptsUs - first >= limit
    }
}
