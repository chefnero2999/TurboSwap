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
                    channel.invokeMethod("onProgress", mapOf("positionMs" to pos, "durationMs" to dur, "playing" to true))
                }
            } catch (_: Throwable) {}
            handler.postDelayed(this, 120L)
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
            mediaPlayerRef = mp
            mp.isLooping = loop && trimEndMs <= 0 && trimStartMs <= 0
            if (muted) mp.setVolume(0f, 0f) else mp.setVolume(1f, 1f)
            if (trimStartMs > 0) videoView.seekTo(trimStartMs)
            if (autoPlay) videoView.start()
            channel.invokeMethod("onPrepared", mapOf("durationMs" to mp.duration, "playing" to autoPlay))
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
                    try { videoView.seekTo(ms.coerceAtLeast(0)); result.success(true) }
                    catch (_: Throwable) { result.success(false) }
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

        handler.postDelayed(loopRunnable, 150L)
    }

    private fun loadSource(src: String) {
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
        channel.setMethodCallHandler(null)
        try { videoView.stopPlayback() } catch (_: Throwable) {}
        mediaPlayerRef = null
    }
}
