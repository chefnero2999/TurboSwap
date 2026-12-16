package com.neroturbo.swap

import android.content.Context
import android.graphics.Color
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.VideoView
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory
import java.io.File

class InlineVideoViewFactory(
    private val messenger: BinaryMessenger
) : PlatformViewFactory(StandardMessageCodec.INSTANCE) {

    override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
        val params = (args as? Map<*, *>) ?: emptyMap<Any?, Any?>()
        return InlineVideoPlatformView(context, messenger, viewId, params)
    }
}

class InlineVideoPlatformView(
    context: Context,
    messenger: BinaryMessenger,
    viewId: Int,
    params: Map<*, *>
) : PlatformView {

    private val container = FrameLayout(context).apply {
        setBackgroundColor(Color.BLACK)
    }
    private val videoView = VideoView(context)
    private val channel = MethodChannel(messenger, "turboswap/video_player_$viewId")
    private val handler = Handler(Looper.getMainLooper())

    private var trimStartMs = (params["trimStartMs"] as? Number)?.toInt() ?: 0
    private var trimEndMs = (params["trimEndMs"] as? Number)?.toInt() ?: 0
    private var loop = (params["loop"] as? Boolean) ?: true
    private var muted = (params["muted"] as? Boolean) ?: false
    private var autoPlay = (params["autoPlay"] as? Boolean) ?: true
    private var mediaPlayerRef: MediaPlayer? = null
    private var disposed = false
    private var isPrepared = false
    private var playbackError = false
    // Only V2 opts into completion-aware seeks; other views keep their old behavior.
    private val coordinatedSeek = (params["coordinatedSeek"] as? Boolean) ?: false
    private var pendingSeek: MethodChannel.Result? = null
    private var seekTimeout: Runnable? = null
    private var seekUncertain = false

    private fun finishPendingSeek(success: Boolean) {
        seekTimeout?.let(handler::removeCallbacks)
        seekTimeout = null
        val pending = pendingSeek
        pendingSeek = null
        pending?.success(success)
    }

    /**
     * Position reporting, driven by the platform's own frame clock.
     *
     * This used to be `handler.postDelayed(this, 120L)`: a fixed 120 ms timer, unrelated to
     * when a frame was actually presented. On a 30 fps clip (33 ms/frame) that samples the
     * position roughly every fourth frame, and because the timer and the frame clock drift
     * against each other, consecutive reports are sometimes 60 ms apart and sometimes 180 ms.
     * A scrubber fed from that stutters even though playback is perfect.
     *
     * `postOnAnimation` runs on the display frame callback instead, so a new position is read
     * every frame the screen draws. Nothing about decoding changed — only when we ask where
     * playback has got to.
     */
    private val loopRunnable = object : Runnable {
        override fun run() {
            if (disposed) return
            try {
                if (videoView.isPlaying) {
                    val pos = videoView.currentPosition
                    val dur = videoView.duration
                    val effEnd = if (trimEndMs > trimStartMs + 200) trimEndMs else dur
                    if (effEnd > 0 && pos >= effEnd - 40) {
                        if (loop) {
                            videoView.seekTo(trimStartMs.coerceAtLeast(0))
                        } else {
                            videoView.pause()
                        }
                    }
                    channel.invokeMethod("onProgress", mapOf("positionMs" to pos, "durationMs" to dur, "playing" to videoView.isPlaying))
                }
            } catch (_: Throwable) {}
            // Frame-paced while a surface is attached; falls back to the old timer when it is
            // not, because postOnAnimation on an unattached view never fires and the scrubber
            // would freeze rather than stutter.
            if (videoView.isAttachedToWindow) videoView.postOnAnimation(this)
            else handler.postDelayed(this, 120L)
        }
    }

    init {
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        )
        container.addView(videoView, lp)

        videoView.setOnPreparedListener { mp ->
            isPrepared = true
            playbackError = false
            mediaPlayerRef = mp
            if (coordinatedSeek) mp.setOnSeekCompleteListener {
                if (mediaPlayerRef === mp) {
                    seekUncertain = false
                    finishPendingSeek(true)
                }
            }
            mp.isLooping = loop && trimEndMs <= 0 && trimStartMs <= 0
            if (muted) mp.setVolume(0f, 0f) else mp.setVolume(1f, 1f)
            if (trimStartMs > 0) videoView.seekTo(trimStartMs)
            if (autoPlay) videoView.start()
            channel.invokeMethod("onPrepared", mapOf("durationMs" to mp.duration, "playing" to autoPlay))
        }

        // Tap to pause/resume. Every player in the app had buttons only, so watching a clip
        // meant reaching for a control row that is easy to miss while the video is playing.
        videoView.setOnClickListener {
            try {
                if (videoView.isPlaying) videoView.pause() else videoView.start()
                channel.invokeMethod("onProgress", mapOf(
                    "positionMs" to videoView.currentPosition,
                    "durationMs" to videoView.duration,
                    "playing" to videoView.isPlaying))
            } catch (_: Throwable) {}
        }

        videoView.setOnErrorListener { _, _, _ ->
            isPrepared = false
            playbackError = true
            finishPendingSeek(false)
            channel.invokeMethod("onError", null)
            true
        }

        videoView.setOnCompletionListener {
            if (loop) {
                videoView.seekTo(trimStartMs.coerceAtLeast(0))
                videoView.start()
            } else {
                channel.invokeMethod("onProgress", mapOf("positionMs" to videoView.duration, "durationMs" to videoView.duration, "playing" to false))
            }
        }

        val source = params["source"]?.toString() ?: ""
        if (source.isNotBlank()) {
            loadSource(source)
        }

        channel.setMethodCallHandler { call, result ->
            when (call.method) {
                "state" -> {
                    val duration = if (isPrepared) try { videoView.duration } catch (_: RuntimeException) { 0 } else 0
                    val playing = if (isPrepared) try { videoView.isPlaying } catch (_: RuntimeException) { false } else false
                    result.success(mapOf("prepared" to isPrepared, "error" to playbackError, "durationMs" to duration, "playing" to playing))
                }
                "play" -> {
                    try {
                        if (trimEndMs > trimStartMs && videoView.currentPosition >= trimEndMs - 80) {
                            videoView.seekTo(trimStartMs)
                        }
                        videoView.start()
                        result.success(true)
                    } catch (_: Throwable) { result.success(false) }
                }
                "pause" -> {
                    try { videoView.pause(); result.success(true) }
                    catch (_: Throwable) { result.success(false) }
                }
                "seekTo" -> {
                    val ms = (call.argument<Number>("ms") ?: 0).toInt()
                    if (pendingSeek != null || seekUncertain) result.success(false)
                    else try { videoView.seekTo(ms.coerceAtLeast(0)); result.success(true) }
                    catch (_: Throwable) { result.success(false) }
                }
                "seekAndWait" -> {
                    val player = mediaPlayerRef
                    if (!coordinatedSeek || !isPrepared || player == null || pendingSeek != null || seekUncertain) {
                        result.success(false)
                    } else {
                        val ms = (call.argument<Number>("ms") ?: 0).toLong().coerceAtLeast(0)
                        pendingSeek = result
                        val timeout = Runnable { seekUncertain = true; finishPendingSeek(false) }
                        seekTimeout = timeout
                        handler.postDelayed(timeout, 5000L)
                        try { player.seekTo(ms, MediaPlayer.SEEK_CLOSEST) }
                        catch (_: RuntimeException) { finishPendingSeek(false) }
                    }
                }
                "setLoopRange" -> {
                    trimStartMs = (call.argument<Number>("startMs") ?: 0).toInt()
                    trimEndMs = (call.argument<Number>("endMs") ?: 0).toInt()
                    result.success(true)
                }
                "setMuted" -> {
                    muted = call.argument<Boolean>("muted") ?: false
                    try {
                        val v = if (muted) 0f else 1f
                        mediaPlayerRef?.setVolume(v, v)
                    } catch (_: Throwable) {}
                    result.success(true)
                }
                "setSource" -> {
                    val src = call.argument<String>("source") ?: ""
                    if (src.isNotBlank()) loadSource(src)
                    result.success(true)
                }
                else -> result.notImplemented()
            }
        }

        // Kick the frame-paced reporter off; it re-posts itself.
        if (videoView.isAttachedToWindow) videoView.postOnAnimation(loopRunnable)
        else handler.postDelayed(loopRunnable, 150L)
    }

    private fun loadSource(src: String) {
        finishPendingSeek(false)
        mediaPlayerRef = null
        seekUncertain = false
        isPrepared = false
        playbackError = false
        try {
            if (src.startsWith("content://") || src.startsWith("file://")) {
                videoView.setVideoURI(Uri.parse(src))
            } else {
                videoView.setVideoURI(Uri.fromFile(File(src)))
            }
        } catch (_: Throwable) {}
    }

    override fun getView(): View = container

    override fun dispose() {
        disposed = true
        handler.removeCallbacks(loopRunnable)
        try { videoView.removeCallbacks(loopRunnable) } catch (_: Throwable) {}
        finishPendingSeek(false)
        channel.setMethodCallHandler(null)
        try { videoView.stopPlayback() } catch (_: Throwable) {}
        mediaPlayerRef = null
    }
}
