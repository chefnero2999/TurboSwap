package com.neroturbo.swap.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

data class VideoInspectInfo(
    val uri: Uri,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val durationMs: Long,
    val fps: Float,
    val hasAudio: Boolean,
    val thumbPath: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "ready" to true,
        "width" to width,
        "height" to height,
        "rotation" to rotation,
        "durationMs" to durationMs,
        "fps" to fps.toDouble(),
        "hasAudio" to hasAudio,
        "thumbPath" to thumbPath
    )
}

data class VideoSwapOptions(
    val mode: String = "adaptive_neural", // "adaptive_neural" | "turbo_3d"
    val keyframeInterval: Int = 3,        // 1..6
    val maxResolution: Int = 720,         // 720 | 1080 | 1920
    val fpsCap: Int = 24,                 // 0=original | 24 | 15
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,             // 0 = full duration
    val keepOcclusion: Boolean = false,
    val hdRestore256: Boolean = false,
    val livePreview: Boolean = true,
    val showMetrics: Boolean = true,
    val faceRecMetric: Boolean = false,
    val keepPartialOnCancel: Boolean = true,
    val identityBlend: Float = 1.0f,
    val skinMatch: Float = 0.94f,
    val relight: Float = 0.85f,
    val feather: Float = 0.78f,
    val antiMosaic: Float = 0.65f
)

private class TemporalKpsSmoother {
    private var prev: FloatArray? = null

    fun reset() {
        prev = null
    }

    fun smooth(raw: FloatArray): FloatArray {
        val p = prev
        if (p == null || p.size != raw.size) {
            val copy = raw.copyOf()
            prev = copy
            return copy
        }
        val eyeDist = max(8f, hypot((raw[2] - raw[0]).toDouble(), (raw[3] - raw[1]).toDouble()).toFloat())
        val out = FloatArray(raw.size)
        for (i in raw.indices) {
            val delta = abs(raw[i] - p[i]) / eyeDist
            val alpha = (0.36f + (delta * 8.0f)).coerceIn(0.36f, 0.88f)
            out[i] = p[i] + alpha * (raw[i] - p[i])
        }
        prev = out
        return out
    }
}

private class TemporalAnchors103Smoother {
    private var prev: FloatArray? = null

    fun reset() {
        prev = null
    }

    fun smooth(raw103x3: FloatArray): FloatArray {
        val p = prev
        if (p == null || p.size != raw103x3.size) {
            val copy = raw103x3.copyOf()
            prev = copy
            return copy
        }
        // Estimate eye span from anchor 0 and 18 (outer eye corners)
        val eyeDist = max(
            8f,
            hypot((raw103x3[18 * 3] - raw103x3[0]).toDouble(), (raw103x3[18 * 3 + 1] - raw103x3[1]).toDouble()).toFloat()
        )
        val out = FloatArray(raw103x3.size)
        for (i in 0 until 103) {
            val ix = i * 3
            val iy = i * 3 + 1
            val iw = i * 3 + 2
            val w = raw103x3[iw]
            if (w <= 0.01f) {
                out[ix] = p[ix]
                out[iy] = p[iy]
                out[iw] = p[iw] * 0.8f
            } else {
                val dx = abs(raw103x3[ix] - p[ix]) / eyeDist
                val dy = abs(raw103x3[iy] - p[iy]) / eyeDist
                val d = max(dx, dy)
                val alpha = (0.34f + d * 7.5f).coerceIn(0.34f, 0.86f)
                out[ix] = p[ix] + alpha * (raw103x3[ix] - p[ix])
                out[iy] = p[iy] + alpha * (raw103x3[iy] - p[iy])
                out[iw] = w
            }
        }
        prev = out
        return out
    }
}

private class VideoEglEncoderSurface(
    private val inputSurface: Surface,
    private val width: Int,
    private val height: Int
) {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var texId = 0
    private var posLoc = 0
    private var uvLoc = 0
    private var texLoc = 0
    private var texInitialized = false

    private val quadVerts: FloatBuffer = ByteBuffer
        .allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(
                floatArrayOf(
                    -1f, -1f, 0f, 1f,
                    1f, -1f, 1f, 1f,
                    -1f, 1f, 0f, 0f,
                    1f, 1f, 1f, 0f
                )
            )
            position(0)
        }

    init {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val vers = IntArray(2)
        if (!EGL14.eglInitialize(display, vers, 0, vers, 1)) {
            throw RuntimeException("eglInitialize failed")
        }
        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            0x3142, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, attribList, 0, configs, 0, 1, numConfigs, 0) || configs[0] == null) {
            throw RuntimeException("eglChooseConfig failed")
        }
        context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
        )
        surface = EGL14.eglCreateWindowSurface(
            display, configs[0], inputSurface, intArrayOf(EGL14.EGL_NONE), 0
        )
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
            throw RuntimeException("eglMakeCurrent failed")
        }

        val vsSrc = """
            attribute vec2 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                vUv = aUv;
            }
        """.trimIndent()
        val fsSrc = """
            precision mediump float;
            varying vec2 vUv;
            uniform sampler2D uTex;
            void main() {
                gl_FragColor = texture2D(uTex, vUv);
            }
        """.trimIndent()

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)

        posLoc = GLES20.glGetAttribLocation(program, "aPos")
        uvLoc = GLES20.glGetAttribLocation(program, "aUv")
        texLoc = GLES20.glGetUniformLocation(program, "uTex")

        val texArr = IntArray(1)
        GLES20.glGenTextures(1, texArr, 0)
        texId = texArr[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun compileShader(type: Int, src: String): Int {
        val sh = GLES20.glCreateShader(type)
        GLES20.glShaderSource(sh, src)
        GLES20.glCompileShader(sh)
        return sh
    }

    fun drawBitmap(bmp: Bitmap, ptsUs: Long) {
        EGL14.eglMakeCurrent(display, surface, surface, context)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        if (!texInitialized) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            texInitialized = true
        } else {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bmp)
        }
        GLES20.glUniform1i(texLoc, 0)

        quadVerts.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, quadVerts)

        quadVerts.position(2)
        GLES20.glEnableVertexAttribArray(uvLoc)
        GLES20.glVertexAttribPointer(uvLoc, 2, GLES20.GL_FLOAT, false, 16, quadVerts)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        EGLExt.eglPresentationTimeANDROID(display, surface, ptsUs * 1000L)
        EGL14.eglSwapBuffers(display, surface)
    }

    fun release() {
        if (display !== EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (texId != 0) GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
            if (program != 0) GLES20.glDeleteProgram(program)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(display)
        }
        display = EGL14.EGL_NO_DISPLAY
        context = EGL14.EGL_NO_CONTEXT
        surface = EGL14.EGL_NO_SURFACE
    }
}

object VideoSwapEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeJob: Job? = null

    @Volatile var eventSink: ((Map<String, Any?>) -> Unit)? = null
    @Volatile var currentVideo: VideoInspectInfo? = null
    @Volatile var lastOutputFile: File? = null
    @Volatile var lastVaultItemId: String? = null

    // Multi-source support directly on Video tab (falls back to Studio Sources if empty)
    val videoSources: MutableList<SourceSlot> = mutableListOf()
    private var seqCounter = 0L

    // Runtime live toggles (adjustable even while rendering!)
    @Volatile var livePreviewEnabled: Boolean = true
    @Volatile var showMetricsEnabled: Boolean = true
    @Volatile var faceRecMetricEnabled: Boolean = false
    @Volatile private var cancelRequested: Boolean = false

    private val cachedPatchRgb: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(3 * 256 * 256 * 4).order(ByteOrder.nativeOrder())
    }
    private val cachedPatchMask: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(256 * 256 * 4).order(ByteOrder.nativeOrder())
    }
    private val cachedOccMask: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(256 * 256 * 4).order(ByteOrder.nativeOrder())
    }

    private fun copyBuffer(src: ByteBuffer, dst: ByteBuffer, bytes: Int) {
        val dup = src.duplicate()
        dup.position(0)
        dup.limit(bytes)
        dst.clear()
        dst.put(dup)
        dst.rewind()
    }

    suspend fun addVideoSourcesFromUris(
        context: Context,
        uris: List<Uri>,
        replaceExisting: Boolean
    ): Map<String, Any?> = withContext(Dispatchers.Default) {
        val maxSide = AppSettings.load(context).previewMaxSide
        val dir = File(context.cacheDir, "previews").apply { mkdirs() }
        if (replaceExisting) {
            videoSources.clear()
        }
        var added = 0
        for (uri in uris) {
            val bmp = SwapController.decodeBitmap(context, uri, maxSide)
            val lm = HybridLandmarkBridge.detectAnchors(bmp, 0)
            val id = "vsrc_${++seqCounter}_${System.currentTimeMillis()}"
            val thumbFile = File(dir, "$id.jpg")
            FileOutputStream(thumbFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            videoSources.add(
                SourceSlot(
                    id = id,
                    uri = uri,
                    previewPath = thumbFile.absolutePath,
                    bitmap = bmp,
                    lmResult = lm,
                    selectedFaceIdx = 0
                )
            )
            added++
        }
        getStatusSnapshot() + mapOf("ok" to (added > 0), "added" to added)
    }

    fun removeVideoSource(id: String): Map<String, Any?> {
        videoSources.removeAll { it.id == id }
        return getStatusSnapshot()
    }

    fun clearVideoSources(): Map<String, Any?> {
        videoSources.clear()
        return getStatusSnapshot()
    }

    suspend fun inspectVideo(context: Context, uri: Uri): Map<String, Any?> =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            var rawW = 0
            var rawH = 0
            var rot = 0
            var durationMs = 0L
            var fps = 30f
            var hasAudio = false
            val thumbFile = File(
                File(context.cacheDir, "previews").apply { mkdirs() },
                "vid_thumb_${System.currentTimeMillis()}.jpg"
            )
            try {
                retriever.setDataSource(context, uri)
                rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val frameBmp = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (frameBmp != null) {
                    if (rawW == 0 || rawH == 0) {
                        rawW = frameBmp.width
                        rawH = frameBmp.height
                    }
                    FileOutputStream(thumbFile).use { out ->
                        frameBmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                    }
                }
            } finally {
                try { retriever.release() } catch (_: Throwable) {}
            }

            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, uri, null)
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                    if (mime.startsWith("video/")) {
                        if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                            fps = fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat().coerceIn(5f, 120f)
                        }
                        if (fmt.containsKey(MediaFormat.KEY_ROTATION)) {
                            rot = fmt.getInteger(MediaFormat.KEY_ROTATION)
                        }
                    } else if (mime.startsWith("audio/")) {
                        hasAudio = true
                    }
                }
            } finally {
                try { extractor.release() } catch (_: Throwable) {}
            }

            val uprightW = if (rot == 90 || rot == 270) rawH else rawW
            val uprightH = if (rot == 90 || rot == 270) rawW else rawH
            val info = VideoInspectInfo(
                uri = uri,
                width = uprightW,
                height = uprightH,
                rotation = rot,
                durationMs = durationMs,
                fps = fps,
                hasAudio = hasAudio,
                thumbPath = if (thumbFile.exists()) thumbFile.absolutePath else ""
            )
            currentVideo = info
            info.toMap()
        }

    fun getStatusSnapshot(): Map<String, Any?> {
        val vid = currentVideo
        val studioSources = SwapController.sourceItems
        return mapOf(
            "running" to (activeJob?.isActive == true),
            "video" to vid?.toMap(),
            "videoSources" to videoSources.map {
                mapOf(
                    "id" to it.id,
                    "path" to it.previewPath,
                    "ready" to (it.kps5 != null)
                )
            },
            "studioSourceCount" to studioSources.count { it.kps5 != null },
            "studioSideCount" to SwapController.sideItems.count { it.kps5 != null },
            "outputPath" to lastOutputFile?.absolutePath,
            "lastVaultId" to lastVaultItemId,
            "livePreview" to livePreviewEnabled,
            "showMetrics" to showMetricsEnabled,
            "faceRecMetric" to faceRecMetricEnabled
        )
    }

    fun setRuntimeFlags(
        livePreview: Boolean? = null,
        showMetrics: Boolean? = null,
        faceRecMetric: Boolean? = null
    ) {
        livePreview?.let { livePreviewEnabled = it }
        showMetrics?.let { showMetricsEnabled = it }
        faceRecMetric?.let { faceRecMetricEnabled = it }
    }

    fun cancelProcessing() {
        cancelRequested = true
    }

    private fun emitEvent(payload: Map<String, Any?>) {
        eventSink?.invoke(payload)
    }

    fun startVideoSwap(context: Context, options: VideoSwapOptions): Map<String, Any?> {
        if (activeJob?.isActive == true) {
            return mapOf("ok" to false, "error" to "Video swap already running")
        }
        val vid = currentVideo ?: return mapOf("ok" to false, "error" to "Pick a Target video first")

        val activeSources = if (videoSources.isNotEmpty()) videoSources else SwapController.sourceItems
        val validSources = activeSources.filter { it.kps5 != null }
        if (validSources.isEmpty()) {
            return mapOf("ok" to false, "error" to "Add at least 1 Source portrait in Video or Studio tab")
        }

        livePreviewEnabled = options.livePreview
        showMetricsEnabled = options.showMetrics
        faceRecMetricEnabled = options.faceRecMetric
        cancelRequested = false

        val appCtx = context.applicationContext
        activeJob = scope.launch {
            try {
                runVideoSwapPipeline(appCtx, vid, validSources, SwapController.sideItems, options)
            } catch (t: Throwable) {
                emitEvent(mapOf("status" to "error", "error" to (t.message ?: t.javaClass.simpleName)))
            }
        }
        return mapOf("ok" to true)
    }

    private suspend fun CoroutineScope.runVideoSwapPipeline(
        context: Context,
        vid: VideoInspectInfo,
        sources: List<SourceSlot>,
        sides: List<SourceSlot>,
        options: VideoSwapOptions
    ) {
        val settings = AppSettings.load(context)

        // 1. Prepare Source identity (multi-source + side angles)
        val mainSrc = sources.first()
        val firstSide = sides.firstOrNull()
        NativeEngine.nativePrepareSource(
            mainSrc.bitmap,
            mainSrc.lmResult.packed103x3,
            mainSrc.lmResult.confidence,
            firstSide?.bitmap,
            firstSide?.lmResult?.packed103x3,
            firstSide?.lmResult?.confidence ?: 0f
        )

        val useNeural = (options.mode != "turbo_3d") && NeuralFaceEngine.isReady
        if (useNeural) {
            val frontalPairs = sources.mapNotNull { s -> s.kps5?.let { s.bitmap to it } }
            val sidePairs = sides.mapNotNull { s -> s.kps5?.let { s.bitmap to it } }
            NeuralFaceEngine.prepareMultiSourceEmbedding(frontalPairs, sidePairs)
        }

        // 2. Encoder-safe upright dimensions (multiples of 16)
        val longest = max(vid.width, vid.height).coerceAtLeast(16)
        val scale = if (longest > options.maxResolution) {
            options.maxResolution.toFloat() / longest.toFloat()
        } else 1.0f
        val outW = (((vid.width * scale).roundToInt() + 8) / 16 * 16).coerceAtLeast(128)
        val outH = (((vid.height * scale).roundToInt() + 8) / 16 * 16).coerceAtLeast(128)

        // 3. Trim window [trimStartUs, trimEndUs]
        val trimStartMs = options.trimStartMs.coerceIn(0L, max(0L, vid.durationMs - 500L))
        val rawEndMs = if (options.trimEndMs > trimStartMs) options.trimEndMs else vid.durationMs
        val trimEndMs = rawEndMs.coerceIn(trimStartMs + 400L, max(trimStartMs + 400L, vid.durationMs))
        val trimStartUs = trimStartMs * 1000L
        val trimEndUs = trimEndMs * 1000L
        val effectiveDurationMs = (trimEndMs - trimStartMs).coerceAtLeast(400L)

        val outDir = File(context.cacheDir, "video_out").apply { mkdirs() }
        outDir.listFiles()?.forEach { if (it.isFile) it.delete() }
        val outFile = File(outDir, "TurboSwap_${System.currentTimeMillis()}.mp4")
        val livePreviewFile = File(
            File(context.cacheDir, "previews").apply { mkdirs() },
            "vid_live_${System.currentTimeMillis()}.jpg"
        )

        val extractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var eglSurface: VideoEglEncoderSurface? = null
        var muxer: MediaMuxer? = null

        var processedFrames = 0
        var muxerStarted = false
        var muxAudioTrack = -1
        var audioTrack = -1
        var firstKeptRawPtsUs = -1L
        var lastKeptRawPtsUs = -1L
        var lastGoodPreviewBmp: Bitmap? = null

        try {
            extractor.setDataSource(context, vid.uri, null)
            var videoTrack = -1
            var videoFmt: MediaFormat? = null
            var audioFmt: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/") && videoTrack < 0) {
                    videoTrack = i
                    videoFmt = fmt
                } else if (mime.startsWith("audio/") && audioTrack < 0) {
                    audioTrack = i
                    audioFmt = fmt
                }
            }
            if (videoTrack < 0 || videoFmt == null) {
                throw RuntimeException("No video track found")
            }
            extractor.selectTrack(videoTrack)
            if (trimStartUs > 0L) {
                extractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }
            videoFmt.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )

            val videoMime = videoFmt.getString(MediaFormat.KEY_MIME) ?: "video/avc"
            decoder = MediaCodec.createDecoderByType(videoMime)
            decoder.configure(videoFmt, null, null, 0)
            decoder.start()

            val targetFps = if (options.fpsCap > 0) {
                minOf(options.fpsCap.toFloat(), vid.fps)
            } else vid.fps
            val minFrameIntervalUs = if (options.fpsCap > 0) (1_000_000L / options.fpsCap) else 0L
            val estimatedTotalFrames = ((effectiveDurationMs / 1000.0) * targetFps).roundToInt().coerceAtLeast(1)

            val encFmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                val bitrate = (outW.toLong() * outH.toLong() * 4L).coerceIn(2_500_000L, 12_000_000L).toInt()
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, targetFps.roundToInt().coerceIn(10, 60))
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val encInputSurface = encoder.createInputSurface()
            encoder.start()
            eglSurface = VideoEglEncoderSurface(encInputSurface, outW, outH)

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxVideoTrack = -1

            val frameBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val swapOutBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val thumbSnapBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)

            val kpsSmoother = TemporalKpsSmoother()
            val anchors103Smoother = TemporalAnchors103Smoother()
            var lastKnownKps: FloatArray? = null
            var lastKnown103: FloatArray? = null
            var missedFaceStreak = 0

            var hasCachedPatch = false
            var cachedOcc = false
            var cachedSwapperId = "hififace"
            var keyframeKps: FloatArray? = null
            var framesSinceKeyframe = 0
            var keyframeCount = 0

            var lastBaseSimPct: Float? = null
            var lastSwapSimPct: Float? = null

            var inputDone = false
            var decodeDone = false
            var encoderDone = false

            var lastKeptPtsUs = -1_000_000L
            var lastEncodedPtsUs = -1L
            var lastPreviewEmitNs = 0L
            val tPipelineStart = System.nanoTime()

            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()

            fun drainEncoder(endOfStream: Boolean) {
                val enc = encoder ?: return
                val mx = muxer ?: return
                if (endOfStream) {
                    try { enc.signalEndOfInputStream() } catch (_: Throwable) {}
                }
                var emptyWaits = 0
                while (true) {
                    val outIdx = enc.dequeueOutputBuffer(encInfo, if (endOfStream) 10_000L else 0L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream || ++emptyWaits > 240) break
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            emptyWaits = 0
                            if (!muxerStarted) {
                                muxVideoTrack = mx.addTrack(enc.outputFormat)
                                if (audioTrack >= 0 && audioFmt != null) {
                                    try {
                                        muxAudioTrack = mx.addTrack(audioFmt)
                                    } catch (_: Throwable) {
                                        muxAudioTrack = -1
                                    }
                                }
                                mx.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            emptyWaits = 0
                            val encodedBuf = enc.getOutputBuffer(outIdx)
                            if (encodedBuf != null && muxerStarted &&
                                (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                encInfo.size > 0
                            ) {
                                encodedBuf.position(encInfo.offset)
                                encodedBuf.limit(encInfo.offset + encInfo.size)
                                mx.writeSampleData(muxVideoTrack, encodedBuf, encInfo)
                            }
                            enc.releaseOutputBuffer(outIdx, false)
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                encoderDone = true
                                break
                            }
                        }
                    }
                }
            }

            emitEvent(
                mapOf(
                    "status" to "running",
                    "frame" to 0,
                    "totalFrames" to estimatedTotalFrames,
                    "progress" to 0.0,
                    "avgMs" to 0.0,
                    "etaSeconds" to 0.0,
                    "logic" to if (useNeural) "Initializing Neural Keyframe" else "Initializing Turbo 3D"
                )
            )

            while (!encoderDone && isActive) {
                // Handle clean user cancel -> finalize partial MP4!
                if (cancelRequested) {
                    if (!decodeDone) {
                        decodeDone = true
                        if (processedFrames > 0) {
                            drainEncoder(endOfStream = true)
                        } else {
                            encoderDone = true
                        }
                    }
                    break
                }

                // Feed decoder
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        val samplePts = extractor.sampleTime
                        if (sampleSize < 0 || (trimEndUs > 0L && samplePts > trimEndUs + 250_000L)) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, samplePts, 0)
                            extractor.advance()
                        }
                    }
                }

                // Read decoded frame
                if (!decodeDone) {
                    val outIdx = decoder.dequeueOutputBuffer(decInfo, 10_000L)
                    if (outIdx >= 0) {
                        val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val rawPtsUs = decInfo.presentationTimeUs
                        val pastEnd = (trimEndUs > 0L && rawPtsUs > trimEndUs)
                        val inTrimWindow = (rawPtsUs >= trimStartUs) && !pastEnd
                        val keepFrame = !isEos && decInfo.size > 0 && inTrimWindow &&
                            (minFrameIntervalUs == 0L || (rawPtsUs - lastKeptPtsUs) >= (minFrameIntervalUs * 9L / 10L))

                        if (keepFrame) {
                            lastKeptPtsUs = rawPtsUs
                            if (firstKeptRawPtsUs < 0L) firstKeptRawPtsUs = rawPtsUs
                            lastKeptRawPtsUs = rawPtsUs

                            val image = decoder.getOutputImage(outIdx)
                            if (image != null) {
                                try {
                                    val planes = image.planes
                                    NativeEngine.nativeYuv420ToBitmap(
                                        planes[0].buffer,
                                        planes[1].buffer,
                                        planes[2].buffer,
                                        planes[0].rowStride,
                                        planes[1].rowStride,
                                        planes[1].pixelStride,
                                        image.width,
                                        image.height,
                                        vid.rotation,
                                        frameBmp
                                    )
                                } finally {
                                    image.close()
                                }
                                decoder.releaseOutputBuffer(outIdx, false)

                                val tFrame0 = System.nanoTime()
                                var detectMs = 0.0
                                var swapMs = 0.0
                                var encodeMs = 0.0
                                var logicTag = if (useNeural) "GLES Pyramid Reuse" else "Turbo 3D Smooth"

                                var frameResultBmp: Bitmap = frameBmp

                                if (useNeural) {
                                    val td0 = System.nanoTime()
                                    val fastKps = HybridLandmarkBridge.detectVideoFast(frameBmp)
                                    val rawKps = fastKps ?: if (missedFaceStreak >= 2 || processedFrames == 0) {
                                        HybridLandmarkBridge.detectAnchors(frameBmp, 0).kps5
                                    } else null
                                    detectMs = (System.nanoTime() - td0) / 1_000_000.0

                                    val smoothedKps = if (rawKps != null) {
                                        missedFaceStreak = 0
                                        val s = kpsSmoother.smooth(rawKps)
                                        lastKnownKps = s
                                        s
                                    } else {
                                        missedFaceStreak++
                                        if (missedFaceStreak <= 3) {
                                            logicTag = "Hold Last Track"
                                            lastKnownKps
                                        } else null
                                    }

                                    if (smoothedKps != null) {
                                        val ts0 = System.nanoTime()
                                        val eyeDist = max(
                                            8f,
                                            hypot(
                                                (smoothedKps[2] - smoothedKps[0]).toDouble(),
                                                (smoothedKps[3] - smoothedKps[1]).toDouble()
                                            ).toFloat()
                                        )
                                        val kfKps = keyframeKps
                                        var motionShift = 0f
                                        if (kfKps != null) {
                                            for (i in 0 until 5) {
                                                val d = hypot(
                                                    (smoothedKps[i * 2] - kfKps[i * 2]).toDouble(),
                                                    (smoothedKps[i * 2 + 1] - kfKps[i * 2 + 1]).toDouble()
                                                ).toFloat()
                                                if (d > motionShift) motionShift = d
                                            }
                                        }

                                        val needKeyframe = !hasCachedPatch ||
                                            framesSinceKeyframe >= options.keyframeInterval ||
                                            (motionShift / eyeDist) > 0.08f

                                        val mats12 = FloatArray(12)
                                        var blendOk = false

                                        if (needKeyframe) {
                                            logicTag = "Neural Keyframe"
                                            if (faceRecMetricEnabled) {
                                                lastBaseSimPct = NeuralFaceEngine.computeFaceSimilarity(frameBmp, smoothedKps)
                                            }
                                            val patch = NeuralFaceEngine.runSwapPatch(
                                                dstBmp = frameBmp,
                                                dstKps5 = smoothedKps,
                                                identityBlend = options.identityBlend,
                                                useOcclusionMask = options.keepOcclusion,
                                                preferredSwapper = settings.activeSwapper,
                                                preferredMasker = settings.activeMasker
                                            )
                                            if (patch != null) {
                                                copyBuffer(patch.patchRgbNchw, cachedPatchRgb, 3 * 256 * 256 * 4)
                                                copyBuffer(patch.patchMask, cachedPatchMask, 256 * 256 * 4)
                                                if (patch.occKeepMask != null) {
                                                    copyBuffer(patch.occKeepMask, cachedOccMask, 256 * 256 * 4)
                                                    cachedOcc = true
                                                } else {
                                                    cachedOcc = false
                                                }
                                                System.arraycopy(patch.mats12, 0, mats12, 0, 12)
                                                cachedSwapperId = patch.swapperId
                                                keyframeKps = smoothedKps.copyOf()
                                                framesSinceKeyframe = 0
                                                keyframeCount++
                                                hasCachedPatch = true
                                                blendOk = true
                                            }
                                        } else {
                                            val tpl = NeuralFaceEngine.templateTypeForSwapper(cachedSwapperId)
                                            if (NativeEngine.nativeComputeTemplateMats(smoothedKps, 256, tpl, mats12)) {
                                                framesSinceKeyframe++
                                                blendOk = true
                                            }
                                        }

                                        if (blendOk && hasCachedPatch) {
                                            cachedPatchRgb.rewind()
                                            cachedPatchMask.rewind()
                                            if (cachedOcc) cachedOccMask.rewind()
                                            val bRes = NativeEngine.nativeBlendNeuralPatch(
                                                frameBmp,
                                                swapOutBmp,
                                                cachedPatchRgb,
                                                cachedPatchMask,
                                                if (cachedOcc) cachedOccMask else null,
                                                256,
                                                mats12,
                                                options.skinMatch,
                                                options.relight,
                                                1.0f,
                                                options.feather,
                                                if (options.keepOcclusion) 0.88f else 0.25f,
                                                0.18f,
                                                options.antiMosaic
                                            )
                                            if (bRes[0] > 0.5f) {
                                                if (options.hdRestore256 && needKeyframe && NeuralFaceEngine.hasRestorer) {
                                                    NeuralFaceEngine.runFaceRestore(swapOutBmp, smoothedKps, 0.55f, "gpen")
                                                }
                                                if (faceRecMetricEnabled && needKeyframe) {
                                                    lastSwapSimPct = NeuralFaceEngine.computeFaceSimilarity(swapOutBmp, smoothedKps)
                                                }
                                                frameResultBmp = swapOutBmp
                                            }
                                        }
                                        swapMs = (System.nanoTime() - ts0) / 1_000_000.0
                                    }
                                } else {
                                    // Turbo 3D Ultra-Fast (temporally smoothed 103 anchors + eye/pore-upgraded GLES 3.0)
                                    val td0 = System.nanoTime()
                                    val lm = HybridLandmarkBridge.detectAnchors(frameBmp, 0)
                                    detectMs = (System.nanoTime() - td0) / 1_000_000.0

                                    val smoothed103 = if (lm.packed103x3 != null) {
                                        missedFaceStreak = 0
                                        val s103 = anchors103Smoother.smooth(lm.packed103x3)
                                        lastKnown103 = s103
                                        lm.kps5?.let { lastKnownKps = kpsSmoother.smooth(it) }
                                        s103
                                    } else {
                                        missedFaceStreak++
                                        if (missedFaceStreak <= 3) {
                                            logicTag = "Hold Last 3D Mesh"
                                            lastKnown103
                                        } else null
                                    }

                                    if (smoothed103 != null) {
                                        val ts0 = System.nanoTime()
                                        val prep = NativeEngine.nativePrepareTarget(
                                            frameBmp, smoothed103, 0.85f, false, null, null, 0f
                                        )
                                        if (prep[0] > 0.5f) {
                                            val gen = NativeEngine.nativeGenerate(
                                                frameBmp, swapOutBmp,
                                                options.skinMatch, options.relight, 1.0f, options.feather, 0.82f
                                            )
                                            if (gen[0] > 0.5f) {
                                                frameResultBmp = swapOutBmp
                                                if (faceRecMetricEnabled && processedFrames % max(1, options.keyframeInterval) == 0) {
                                                    lastKnownKps?.let { kp ->
                                                        lastBaseSimPct = NeuralFaceEngine.computeFaceSimilarity(frameBmp, kp)
                                                        lastSwapSimPct = NeuralFaceEngine.computeFaceSimilarity(swapOutBmp, kp)
                                                    }
                                                }
                                            }
                                        }
                                        swapMs = (System.nanoTime() - ts0) / 1_000_000.0
                                    }
                                }

                                val te0 = System.nanoTime()
                                val relPtsUs = max(0L, rawPtsUs - firstKeptRawPtsUs)
                                val ptsUs = max(relPtsUs, lastEncodedPtsUs + 1L)
                                lastEncodedPtsUs = ptsUs
                                eglSurface.drawBitmap(frameResultBmp, ptsUs)
                                drainEncoder(endOfStream = false)
                                encodeMs = (System.nanoTime() - te0) / 1_000_000.0

                                if (processedFrames == 0 || processedFrames % 12 == 0) {
                                    android.graphics.Canvas(thumbSnapBmp).drawBitmap(frameResultBmp, 0f, 0f, null)
                                    lastGoodPreviewBmp = thumbSnapBmp
                                }

                                processedFrames++
                                val nowNs = System.nanoTime()
                                val frameMs = (nowNs - tFrame0) / 1_000_000.0
                                val elapsedMs = (nowNs - tPipelineStart) / 1_000_000.0
                                val avgMs = elapsedMs / processedFrames
                                val remainingFrames = (estimatedTotalFrames - processedFrames).coerceAtLeast(0)
                                val etaSec = (remainingFrames * avgMs) / 1000.0
                                val prog = (processedFrames.toDouble() / estimatedTotalFrames.toDouble()).coerceIn(0.0, 0.99)

                                var previewPathToEmit: String? = null
                                if (livePreviewEnabled && (processedFrames == 1 || (nowNs - lastPreviewEmitNs) >= 380_000_000L)) {
                                    FileOutputStream(livePreviewFile).use { out ->
                                        frameResultBmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
                                    }
                                    lastPreviewEmitNs = nowNs
                                    previewPathToEmit = livePreviewFile.absolutePath
                                }

                                emitEvent(
                                    mapOf(
                                        "status" to "running",
                                        "frame" to processedFrames,
                                        "totalFrames" to estimatedTotalFrames,
                                        "progress" to prog,
                                        "lastFrameMs" to frameMs,
                                        "avgMs" to avgMs,
                                        "fps" to if (avgMs > 0.5) 1000.0 / avgMs else 0.0,
                                        "etaSeconds" to etaSec,
                                        "detectMs" to detectMs,
                                        "swapMs" to swapMs,
                                        "encodeMs" to encodeMs,
                                        "logic" to logicTag,
                                        "keyframeRatio" to if (processedFrames > 0) (keyframeCount * 100.0 / processedFrames) else 0.0,
                                        "baseMatchPct" to lastBaseSimPct?.toDouble(),
                                        "swapMatchPct" to lastSwapSimPct?.toDouble(),
                                        if (previewPathToEmit != null) "previewPath" to previewPathToEmit else "keep" to true
                                    )
                                )
                            } else {
                                decoder.releaseOutputBuffer(outIdx, false)
                            }
                        } else {
                            decoder.releaseOutputBuffer(outIdx, false)
                        }

                        if (isEos || pastEnd) {
                            decodeDone = true
                            drainEncoder(endOfStream = true)
                        }
                    } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        drainEncoder(endOfStream = false)
                    }
                }
            }

            val wasCancelled = cancelRequested || !isActive
            val hasPlayableOutput = processedFrames >= 2 && muxerStarted

            // 4. Mux trimmed original audio track
            if (hasPlayableOutput && muxAudioTrack >= 0 && audioTrack >= 0 && firstKeptRawPtsUs >= 0L) {
                audioExtractor.setDataSource(context, vid.uri, null)
                audioExtractor.selectTrack(audioTrack)
                if (firstKeptRawPtsUs > 0L) {
                    audioExtractor.seekTo(firstKeptRawPtsUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                }
                val audioBuf = ByteBuffer.allocate(256 * 1024)
                val audioInfo = MediaCodec.BufferInfo()
                while (true) {
                    val sampleSize = audioExtractor.readSampleData(audioBuf, 0)
                    if (sampleSize < 0) break
                    val pts = audioExtractor.sampleTime
                    if (pts < firstKeptRawPtsUs) {
                        audioExtractor.advance()
                        continue
                    }
                    if (lastKeptRawPtsUs > firstKeptRawPtsUs && pts > lastKeptRawPtsUs + 50_000L) break
                    audioInfo.offset = 0
                    audioInfo.size = sampleSize
                    audioInfo.presentationTimeUs = (pts - firstKeptRawPtsUs).coerceAtLeast(0L)
                    audioInfo.flags = audioExtractor.sampleFlags
                    muxer.writeSampleData(muxAudioTrack, audioBuf, audioInfo)
                    audioExtractor.advance()
                }
            }

            // Release muxer BEFORE saving file to App Vault so MP4 moov atom is flushed to disk!
            try { eglSurface.release() } catch (_: Throwable) {}
            eglSurface = null
            try { decoder.stop(); decoder.release() } catch (_: Throwable) {}
            decoder = null
            try { encoder.stop(); encoder.release() } catch (_: Throwable) {}
            encoder = null
            try { muxer.stop(); muxer.release() } catch (_: Throwable) {}
            muxer = null

            val totalSec = (System.nanoTime() - tPipelineStart) / 1_000_000_000.0
            val avgMs = if (processedFrames > 0) (totalSec * 1000.0) / processedFrames else 0.0
            val savedDurMs = if (lastEncodedPtsUs > 0L) (lastEncodedPtsUs / 1000L) else 0L

            if (wasCancelled) {
                if (hasPlayableOutput && options.keepPartialOnCancel && outFile.exists() && outFile.length() > 1024L) {
                    lastOutputFile = outFile
                    val vItem = VaultManager.saveVideoToVault(
                        context = context,
                        sourceMp4 = outFile,
                        thumbBmp = lastGoodPreviewBmp,
                        status = "partial",
                        title = "Partial Video (${processedFrames}f)",
                        subtitle = "${if (useNeural) "Adaptive Neural" else "Turbo 3D"} · Cancelled partway",
                        width = outW,
                        height = outH,
                        frames = processedFrames,
                        durationMs = savedDurMs
                    )
                    lastVaultItemId = vItem?.id
                    emitEvent(
                        mapOf(
                            "status" to "cancelled_saved",
                            "frame" to processedFrames,
                            "totalFrames" to processedFrames,
                            "avgMs" to avgMs,
                            "totalSeconds" to totalSec,
                            "outputPath" to outFile.absolutePath,
                            "vaultId" to vItem?.id,
                            "baseMatchPct" to lastBaseSimPct?.toDouble(),
                            "swapMatchPct" to lastSwapSimPct?.toDouble()
                        )
                    )
                } else {
                    try { outFile.delete() } catch (_: Throwable) {}
                    emitEvent(mapOf("status" to "cancelled", "frame" to processedFrames))
                }
            } else {
                lastOutputFile = outFile
                val vItem = VaultManager.saveVideoToVault(
                    context = context,
                    sourceMp4 = outFile,
                    thumbBmp = lastGoodPreviewBmp,
                    status = "completed",
                    title = "Video Swap (${outW}×${outH})",
                    subtitle = "${if (useNeural) "Adaptive Neural k=${options.keyframeInterval}" else "Turbo 3D"} · ${processedFrames}f",
                    width = outW,
                    height = outH,
                    frames = processedFrames,
                    durationMs = savedDurMs
                )
                lastVaultItemId = vItem?.id
                emitEvent(
                    mapOf(
                        "status" to "completed",
                        "frame" to processedFrames,
                        "totalFrames" to processedFrames,
                        "progress" to 1.0,
                        "avgMs" to avgMs,
                        "fps" to if (avgMs > 0.5) 1000.0 / avgMs else 0.0,
                        "totalSeconds" to totalSec,
                        "outputPath" to outFile.absolutePath,
                        "vaultId" to vItem?.id,
                        "previewPath" to (if (livePreviewFile.exists()) livePreviewFile.absolutePath else null),
                        "baseMatchPct" to lastBaseSimPct?.toDouble(),
                        "swapMatchPct" to lastSwapSimPct?.toDouble()
                    )
                )
            }
        } finally {
            try { eglSurface?.release() } catch (_: Throwable) {}
            try { decoder?.stop(); decoder?.release() } catch (_: Throwable) {}
            try { encoder?.stop(); encoder?.release() } catch (_: Throwable) {}
            try { muxer?.stop(); muxer?.release() } catch (_: Throwable) {}
            try { extractor.release() } catch (_: Throwable) {}
            try { audioExtractor.release() } catch (_: Throwable) {}
        }
    }

    suspend fun saveVideoToGallery(context: Context): Map<String, Any?> = withContext(Dispatchers.IO) {
        val vidId = lastVaultItemId
        if (!vidId.isNullOrBlank()) {
            return@withContext VaultManager.exportToAndroidGallery(context, vidId)
        }
        val src = lastOutputFile
        if (src == null || !src.exists()) {
            return@withContext mapOf("ok" to false, "error" to "Render a video swap first")
        }
        val filename = "TurboSwap_${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, filename)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/TurboSwap")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: return@withContext mapOf("ok" to false, "error" to "MediaStore insert failed")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { inp -> inp.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            mapOf("ok" to true, "filename" to filename, "bytes" to src.length())
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            mapOf("ok" to false, "error" to (t.message ?: "Export failed"))
        }
    }
}
