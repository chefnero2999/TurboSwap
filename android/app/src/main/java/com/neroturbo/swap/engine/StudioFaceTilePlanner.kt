package com.neroturbo.swap.engine

/** Bounded, overlapping retry crops for still-image target analysis, not video. */
internal object StudioFaceTilePlanner {
    data class Tile(val left: Int, val top: Int, val width: Int, val height: Int)
    fun tiles(width: Int, height: Int): List<Tile> {
        if (width < 256 || height < 256) return emptyList()
        val w = (width * 0.65).toInt().coerceIn(128, width)
        val h = (height * 0.65).toInt().coerceIn(128, height)
        return listOf(Tile(0, 0, w, h), Tile(width - w, 0, w, h),
            Tile(0, height - h, w, h), Tile(width - w, height - h, w, h))
    }
    fun sameFace(a: FloatArray, b: FloatArray): Boolean {
        if (a.size != 4 || b.size != 4 || !a.all { it.isFinite() } || !b.all { it.isFinite() }) return false
        val intersection = (minOf(a[2], b[2]) - maxOf(a[0], b[0])).coerceAtLeast(0f) *
            (minOf(a[3], b[3]) - maxOf(a[1], b[1])).coerceAtLeast(0f)
        val aa = (a[2] - a[0]).coerceAtLeast(0f) * (a[3] - a[1]).coerceAtLeast(0f)
        val ab = (b[2] - b[0]).coerceAtLeast(0f) * (b[3] - b[1]).coerceAtLeast(0f)
        val union = aa + ab - intersection
        return union > 0 && intersection / union >= 0.45f
    }
}
