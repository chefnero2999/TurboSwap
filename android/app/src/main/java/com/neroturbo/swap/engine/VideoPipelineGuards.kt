package com.neroturbo.swap.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** Keep EGL creation, drawing and release on one thread, including across suspension. */
internal suspend fun <T> withVideoEncoderThread(block: suspend CoroutineScope.() -> T): T {
    val dispatcher = Executors.newSingleThreadExecutor { task ->
        Thread(task, "TurboSwap-VideoEncoder")
    }.asCoroutineDispatcher()
    try {
        return withContext(dispatcher, block)
    } finally {
        dispatcher.close()
    }
}

/** Limits intermediate progress events; terminal events are sent separately. */
internal class VideoProgressThrottle(private val intervalNs: Long = 150_000_000L) {
    private var lastEmitNs: Long? = null

    fun shouldEmit(nowNs: Long): Boolean {
        val last = lastEmitNs
        if (last == null || nowNs - last >= intervalNs) {
            lastEmitNs = nowNs
            return true
        }
        return false
    }
}

internal class VideoDecodeException(cause: Throwable) :
    RuntimeException("Video decoding failed: ${cause.message ?: cause.javaClass.simpleName}", cause)

/** Preserve normal close for completion/cancellation, but surface decode failures. */
internal fun <T> closeDecodedFrames(
    queue: SendChannel<T>,
    failure: Exception?,
    userCancelled: Boolean
) {
    if (failure != null && !userCancelled) {
        queue.close(VideoDecodeException(failure))
    } else {
        queue.close()
    }
}

/** Limit 1 is a quality setting: refresh on each frame unless a device guard raises the limit. */
internal fun videoRefreshDue(requestedLimit: Int, effectiveLimit: Int, reusedFrames: Int): Boolean =
    (requestedLimit == 1 && effectiveLimit <= 1) || reusedFrames >= effectiveLimit

/** Strict detection avoids projecting stale geometry after even a single missed detection. */
internal fun videoMayHoldTrack(requestedLimit: Int, missedFrames: Int): Boolean =
    requestedLimit != 1 && missedFrames <= 3

/**
 * Minimum number of frames the last known face must be held through a detection miss.
 *
 * [videoMayHoldTrack] answers "may we reuse the previous landmarks", which is false when the
 * user has turned tracking off or asked for per-frame detection. That is the right answer for
 * *steady state* and the wrong answer for a *single* rejected frame: with per-frame detection,
 * one bad read encoded one untouched frame, so a scene sitting near a threshold alternated
 * swapped / unswapped / swapped. On a fast pan that is the wash of flicker; on a static shot it
 * is the sub-second blink.
 *
 * A held frame is never a fabricated face - it is the pose that was just detected, for at most
 * [HOLD_FLOOR] frames. Losing a face still ends the hold immediately afterwards.
 */
internal const val HOLD_FLOOR = 1

internal fun videoMayHoldFrame(
    requestedLimit: Int,
    missedFrames: Int,
    havePreviousPose: Boolean,
): Boolean {
    if (!havePreviousPose) return false
    if (missedFrames <= HOLD_FLOOR) return true
    return videoMayHoldTrack(requestedLimit, missedFrames)
}
