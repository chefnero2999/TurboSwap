package com.neroturbo.swap.v2

/**
 * Turns a decoder inspection into a message a person can act on.
 *
 * Every rejection used to arrive as the same sentence — "Could not use this video. Try another
 * local video." — which is unfalsifiable: the user cannot tell a 4K file from a 10-second clip
 * from a protected sample, so the only rational response is to keep guessing at random files.
 * This names which check failed and, where there is a fix, says what it is.
 *
 * The checks mirror `V2VideoDecoder.selected()` exactly. They are duplicated rather than shared
 * because `selected()` throws bare strings for control flow and this needs the reason; the test
 * `V2VideoRejectTest` pins both to the same limits so they cannot drift apart silently.
 */
internal object V2VideoReject {

    /** Mirrors the pixel cap in `selected()`. 4000x3000 or 1920x2160 both clear it. */
    const val MAX_PIXELS = 12_000_000L

    data class Verdict(val ok: Boolean, val message: String? = null)

    /**
     * @param width  as reported by the container, before rotation
     * @param height as reported by the container, before rotation
     * @param rotation 0/90/180/270, anything else is refused by the decoder
     */
    fun inspect(
        width: Int,
        height: Int,
        rotation: Int,
        durationUs: Long,
        hasVideoTrack: Boolean,
        mime: String?
    ): Verdict {
        if (!hasVideoTrack) {
            return Verdict(
                false,
                "This file has no video track, so there is nothing to swap. Pick a video, not an " +
                    "audio file or an image."
            )
        }
        if (width <= 0 || height <= 0) {
            return Verdict(
                false,
                "This file does not say how big its picture is. It is probably damaged or only " +
                    "partly downloaded."
            )
        }
        val pixels = width.toLong() * height.toLong()
        if (pixels > MAX_PIXELS) {
            val mp = pixels / 1_000_000.0
            return Verdict(
                false,
                "This video is ${width}×${height} (${"%.1f".format(mp)} megapixels). The limit is " +
                    "12.0 megapixels — roughly 4K. Record at 1080p or 1440p, or trim and scale it " +
                    "down first."
            )
        }
        if (rotation !in listOf(0, 90, 180, 270)) {
            return Verdict(
                false,
                "This video reports a strange rotation ($rotation°). Re-save it in your gallery or " +
                    "another editor and it will usually import."
            )
        }
        if (durationUs < 0L) {
            return Verdict(
                false,
                "This video's length could not be read, so it cannot be rendered safely."
            )
        }
        if (mime == null) {
            return Verdict(
                false,
                "This video's codec is not named in a form the app accepts. Converting it to H.264 " +
                    "MP4 will fix that."
            )
        }
        return Verdict(true)
    }
}
