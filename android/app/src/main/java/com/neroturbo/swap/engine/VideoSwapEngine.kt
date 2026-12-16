package com.neroturbo.swap.engine

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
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
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import com.neroturbo.swap.v2.FaceLockTracker
import android.provider.MediaStore
import android.view.Surface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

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
        "uri" to uri.toString(),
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
    val keyframeInterval: Int = 5,        // 1..20; reuse limit in the single-face path (build 122 default 5)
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
    val antiMosaic: Float = 0.65f,
    // v0.13.0 Pro Editor & Speed extensions
    val editorOnlyNoSwap: Boolean = false,
    val previewSnippet2s: Boolean = false,
    val speed: Float = 1.0f,              // 0.5..2.0
    val speedRampCurve: String = "flat",  // "flat" | "ease_in_out" | "pulse"
    val aspectRatio: String = "orig",     // "orig" | "9:16" | "16:9" | "1:1" | "4:5"
    val faceAutoZoom: Boolean = false,
    val blurredPad: Boolean = true,
    val rotateDeg: Int = 0,               // 0 | 90 | 180 | 270
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val cutSegmentsJson: String = "",     // [[startMs, endMs], ...]
    val freezeAtMs: Long = -1L,
    val freezeHoldMs: Long = 0L,
    val dualFaceMode: String = "single",  // "single" | "dual_2person" | "cross_ab" | "morph_ab"
    // Face lock (single-face path only): the one face the owner picked, 10 floats in frame-width
    // units (eyeL, eyeR, nose, mouthL, mouthR). null = no lock, the engine behaves as before.
    val lockFaceKps: FloatArray? = null,
    // ArcFace embedding of the picked face (512, normalised), taken from the picker frame. This is
    // the hard lock's identity: a face is swapped only when it matches this.
    val lockFaceEmbedding: FloatArray? = null,
    // All locked faces (1 to 3), each with its ArcFace embedding. When set, any of them is locked.
    val lockFaceEmbeddings: List<FloatArray>? = null,
    val morphCurve: String = "linear",    // "linear" | "ease_in_out" | "pingpong"
    val splitScreenBeforeAfter: Boolean = false,
    val exportFormat: String = "mp4",     // "mp4" | "gif"
    val maskExpand: Float = 0.0f,
    val temporalOccReuse: Boolean = false,
    val fast4TapShader: Boolean = true,
    val gradeParams24: FloatArray = FloatArray(24),
    val vhsRetro: Float = 0f,
    val halation: Float = 0f,
    val glitchFx: Float = 0f,
    val kenBurnsZoom: Float = 0f,
    val audioMix: AudioMixOptions = AudioMixOptions(),
    // v0.14.0 Pro Editor & Playback extensions
    val playbackMode: String = "normal",   // "normal" | "reverse" | "boomerang"
    val captionText: String = "",
    val captionPosition: String = "bottom", // "top" | "center" | "bottom"
    val watermarkEnabled: Boolean = false,
    // v0.15.0 Video Privacy, Bokeh & Re-Lock extensions
    val privacyBlurBystanders: Boolean = false,
    val portraitBokeh: Boolean = false,
    val bokehStrength: Float = 0.65f,
    val identityReLock: Boolean = true,
    val videoSwapper: String? = null,
    val videoMasker: String? = null,
    val videoRestorer: String? = null
)

private class TemporalKpsSmoother {
    private var prev: FloatArray? = null

    fun reset() { prev = null }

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

    fun reset() { prev = null }

    fun smooth(raw103x3: FloatArray): FloatArray {
        val p = prev
        if (p == null || p.size != raw103x3.size) {
            val copy = raw103x3.copyOf()
            prev = copy
            return copy
        }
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
                out[ix] = p[ix]; out[iy] = p[iy]; out[iw] = p[iw] * 0.8f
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
    private var fxLoc = 0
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
        if (!EGL14.eglInitialize(display, vers, 0, vers, 1)) throw RuntimeException("eglInitialize failed")
        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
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
        surface = EGL14.eglCreateWindowSurface(display, configs[0], inputSurface, intArrayOf(EGL14.EGL_NONE), 0)
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) throw RuntimeException("eglMakeCurrent failed")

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
            uniform vec4 uVideoFx; // (vhs, halation, glitch, timePhase)
            void main() {
                vec2 uv = vUv;
                if (uVideoFx.z > 0.01) {
                    float band = step(0.82, fract(sin(floor(uv.y * 28.0) * 19.3 + uVideoFx.w * 11.0) * 43758.5));
                    uv.x += (band - 0.5) * 0.045 * uVideoFx.z;
                }
                vec3 col = texture2D(uTex, clamp(uv, 0.001, 0.999)).rgb;
                if (uVideoFx.x > 0.01) {
                    float shift = 0.0045 * uVideoFx.x;
                    float r = texture2D(uTex, clamp(uv + vec2(shift, 0.0), 0.0, 1.0)).r;
                    float b = texture2D(uTex, clamp(uv - vec2(shift, 0.0), 0.0, 1.0)).b;
                    float scan = 0.92 + 0.08 * sin(uv.y * 420.0);
                    col = mix(col, vec3(r, col.g, b) * scan, uVideoFx.x);
                }
                if (uVideoFx.y > 0.01) {
                    float lum = dot(col, vec3(0.299, 0.587, 0.114));
                    float glow = smoothstep(0.68, 1.0, lum) * uVideoFx.y * 0.25;
                    col = clamp(col + vec3(glow, glow * 0.45, glow * 0.2), 0.0, 1.0);
                }
                gl_FragColor = vec4(col, 1.0);
            }
        """.trimIndent()

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            val info = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            GLES20.glDeleteProgram(program)
            throw RuntimeException("Video encoder shader link failed: $info")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)

        posLoc = GLES20.glGetAttribLocation(program, "aPos")
        uvLoc = GLES20.glGetAttribLocation(program, "aUv")
        texLoc = GLES20.glGetUniformLocation(program, "uTex")
        fxLoc = GLES20.glGetUniformLocation(program, "uVideoFx")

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
        val status = IntArray(1)
        GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val info = GLES20.glGetShaderInfoLog(sh)
            GLES20.glDeleteShader(sh)
            throw RuntimeException("Video encoder shader compilation failed: $info")
        }
        return sh
    }

    fun drawBitmap(bmp: Bitmap, ptsUs: Long, vhs: Float = 0f, halation: Float = 0f, glitch: Float = 0f) {
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
            throw RuntimeException("Video encoder EGL make-current failed: 0x${EGL14.eglGetError().toString(16)}")
        }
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
        GLES20.glUniform4f(fxLoc, vhs, halation, glitch, ((ptsUs / 100_000L) % 100L) / 10.0f)

        quadVerts.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, quadVerts)

        quadVerts.position(2)
        GLES20.glEnableVertexAttribArray(uvLoc)
        GLES20.glVertexAttribPointer(uvLoc, 2, GLES20.GL_FLOAT, false, 16, quadVerts)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        val glError = GLES20.glGetError()
        if (glError != GLES20.GL_NO_ERROR) {
            throw RuntimeException("Video encoder GL draw failed: 0x${glError.toString(16)}")
        }
        if (!EGLExt.eglPresentationTimeANDROID(display, surface, ptsUs * 1000L)) {
            throw RuntimeException("Video encoder timestamp failed: 0x${EGL14.eglGetError().toString(16)}")
        }
        if (!EGL14.eglSwapBuffers(display, surface)) {
            throw RuntimeException("Video encoder buffer swap failed: 0x${EGL14.eglGetError().toString(16)}")
        }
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
    @Volatile var lastVideoFormat: String = "mp4"

    val videoSources: MutableList<SourceSlot> = mutableListOf()
    val videoSideSources: MutableList<SourceSlot> = mutableListOf()
    val extraClips: MutableList<VideoInspectInfo> = mutableListOf()
    private var seqCounter = 0L

    @Volatile var livePreviewEnabled: Boolean = true
    @Volatile var showMetricsEnabled: Boolean = true
    @Volatile var faceRecMetricEnabled: Boolean = false
    @Volatile private var cancelRequested: Boolean = false

    suspend fun addExtraClip(context: Context, uri: Uri): Map<String, Any?> = withContext(Dispatchers.IO) {
        val prev = currentVideo
        val info = inspectVideoInternal(context, uri)
        currentVideo = prev
        if (info != null && extraClips.size < 4) {
            extraClips.add(info)
        }
        getStatusSnapshot()
    }

    fun clearExtraClips(): Map<String, Any?> {
        extraClips.clear()
        return getStatusSnapshot()
    }

    suspend fun sendFrameToStudio(context: Context, timeMs: Long): Map<String, Any?> = withContext(Dispatchers.Default) {
        val path = extractFrameThumbnail(context, timeMs)
            ?: return@withContext mapOf("ok" to false, "error" to "Could not extract frame")
        val snap = SwapController.addTargetsFromUris(context, listOf(Uri.fromFile(File(path))), replaceExisting = false)
        mapOf("ok" to true, "snapshot" to snap)
    }

    suspend fun addVideoSourcesFromUris(
        context: Context,
        uris: List<Uri>,
        replaceExisting: Boolean,
        isSide: Boolean = false
    ): Map<String, Any?> = withContext(Dispatchers.Default) {
        val maxSide = AppSettings.load(context).previewMaxSide
        val dir = File(context.cacheDir, "previews").apply { mkdirs() }
        val slots = if (isSide) videoSideSources else videoSources
        if (replaceExisting) slots.clear()
        var added = 0
        for (uri in uris) {
            val bmp = SwapController.decodeBitmap(context, uri, maxSide)
            val lm = HybridLandmarkBridge.detectAnchors(bmp, 0)
            val id = "vsrc_${++seqCounter}_${System.currentTimeMillis()}"
            val thumbFile = File(dir, "$id.jpg")
            FileOutputStream(thumbFile).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            slots.add(SourceSlot(id, uri, thumbFile.absolutePath, bmp, lm, 0))
            added++
        }
        getStatusSnapshot() + mapOf("ok" to (added > 0), "added" to added)
    }

    fun removeVideoSource(id: String): Map<String, Any?> {
        videoSources.removeAll { it.id == id }
        return getStatusSnapshot()
    }

    fun removeVideoSideSource(id: String): Map<String, Any?> {
        videoSideSources.removeAll { it.id == id }
        return getStatusSnapshot()
    }

    fun clearVideoSideSources(): Map<String, Any?> {
        videoSideSources.clear()
        return getStatusSnapshot()
    }

    fun clearVideoSources(): Map<String, Any?> {
        videoSources.clear()
        return getStatusSnapshot()
    }

    private var clearedVideoBackup: VideoInspectInfo? = null
    private var clearedExtraClipsBackup: List<VideoInspectInfo> = emptyList()

    fun clearVideo(): Map<String, Any?> {
        if (activeJob?.isActive == true) cancelProcessing()
        if (currentVideo != null) {
            clearedVideoBackup = currentVideo
            clearedExtraClipsBackup = extraClips.toList()
        }
        currentVideo = null
        extraClips.clear()
        lastOutputFile = null
        lastVaultItemId = null
        return getStatusSnapshot()
    }

    fun undoClearVideo(): Map<String, Any?> {
        val bak = clearedVideoBackup
        if (bak != null) {
            currentVideo = bak
            extraClips.clear()
            extraClips.addAll(clearedExtraClipsBackup)
            clearedVideoBackup = null
            clearedExtraClipsBackup = emptyList()
        }
        return getStatusSnapshot()
    }

    private fun inspectVideoInternal(context: Context, uri: Uri): VideoInspectInfo? {
        val retriever = MediaMetadataRetriever()
        var rawW = 0; var rawH = 0; var rot = 0; var durationMs = 0L; var fps = 30f; var hasAudio = false
        val thumbFile = File(File(context.cacheDir, "previews").apply { mkdirs() }, "vid_thumb_${System.currentTimeMillis()}.jpg")
        try {
            retriever.setDataSource(context, uri)
            rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { frameBmp ->
                if (rawW == 0 || rawH == 0) { rawW = frameBmp.width; rawH = frameBmp.height }
                FileOutputStream(thumbFile).use { frameBmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            }
        } catch (_: Throwable) {
            return null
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
                    if (fmt.containsKey(MediaFormat.KEY_ROTATION)) rot = fmt.getInteger(MediaFormat.KEY_ROTATION)
                } else if (mime.startsWith("audio/")) hasAudio = true
            }
        } finally {
            try { extractor.release() } catch (_: Throwable) {}
        }

        val uprightW = if (rot == 90 || rot == 270) rawH else rawW
        val uprightH = if (rot == 90 || rot == 270) rawW else rawH
        return VideoInspectInfo(uri, uprightW, uprightH, rot, durationMs, fps, hasAudio,
            if (thumbFile.exists()) thumbFile.absolutePath else "")
    }

    /**
     * Reads a clip's metadata without making it the Video tab's open clip.
     *
     * Used by the Lab Preflight experiment, which must be able to answer questions about a
     * clip without changing what is loaded for rendering. Deliberately does NOT assign
     * [currentVideo] — that state belongs to the render path, and a read-only diagnostic
     * changing it would be the exact class of surprise the Lab tab's contract rules out.
     */
    suspend fun resolveVideoInfo(context: Context, uri: Uri): VideoInspectInfo? =
        withContext(Dispatchers.IO) { inspectVideoInternal(context, uri) }

    /**
     * Public entry point to [estimateOutputBytes] for the Lab Preflight experiment, so a
     * pre-render verdict and the render-time storage guard are computed by the same formula.
     * If those two ever disagreed, one of them would be lying to the user.
     */
    fun estimateOutputBytesForLab(outW: Int, outH: Int, durationMs: Long, bitrateMbps: Int): Long =
        estimateOutputBytes(outW, outH, durationMs, bitrateMbps)

    suspend fun inspectVideo(context: Context, uri: Uri): Map<String, Any?> =
        withContext(Dispatchers.IO) {
            val info = inspectVideoInternal(context, uri)
                ?: return@withContext mapOf("ready" to false, "error" to "Could not read video")
            currentVideo = info
            info.toMap()
        }

    suspend fun extractFrameThumbnail(context: Context, timeMs: Long): String? = withContext(Dispatchers.IO) {
        val vid = currentVideo ?: return@withContext null
        val ret = MediaMetadataRetriever()
        try {
            ret.setDataSource(context, vid.uri)
            val bmp = ret.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return@withContext null
            val f = File(File(context.cacheDir, "previews").apply { mkdirs() }, "seek_${timeMs}_${System.currentTimeMillis()}.jpg")
            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 84, it) }
            bmp.recycle()
            f.absolutePath
        } catch (_: Throwable) {
            null
        } finally {
            try { ret.release() } catch (_: Throwable) {}
        }
    }

    /** The Video tab's current target, for the face-lock picker. */
    fun currentVideoUri(): Uri? = currentVideo?.uri

    /**
     * Faces in the frame nearest [timeMs] of [uri], for the face-lock picker. The frame is also
     * written as a JPEG so the picker shows exactly the picture the faces were found in.
     * Coordinates are in frame-width units, the same space the render uses for the lock.
     */
    suspend fun probeFacesAt(context: Context, uri: Uri, timeMs: Long): Map<String, Any?>? = withContext(Dispatchers.IO) {
        val ret = MediaMetadataRetriever()
        try {
            ret.setDataSource(context, uri)
            val raw = ret.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return@withContext null
            // The ArcFace face alignment reads only ARGB_8888 pixels. Frames from the retriever are not
            // always that format (RGB_565 or hardware bitmaps), and then every face came back with no
            // identity. Convert once here, so the picker and the lock see the same pixels as the render.
            val bmp: Bitmap = if (raw.config == Bitmap.Config.ARGB_8888) raw
                else (raw.copy(Bitmap.Config.ARGB_8888, false) ?: return@withContext null).also { raw.recycle() }
            try {
                val w = bmp.width.toFloat()
                val rawFaces = HybridLandmarkBridge.detectVideoMultiFast(bmp, 6)
                // The picked face's identity: ArcFace embedding per face, from this frame. The
                // hard lock matches later frames against it. Needs face recognition installed.
                NeuralFaceEngine.init(context)
                val embeddings = rawFaces.map { k -> NeuralFaceEngine.extractNormalizedEmbedding(bmp, k) }
                val identityOk = embeddings.any { it != null }
                val identityStatus = when {
                    identityOk -> "ok"
                    rawFaces.isEmpty() -> "no face found in this frame"
                    else -> NeuralFaceEngine.arcFaceStatus(context).let { engine ->
                        if (engine == "ok") "faces found but none could be aligned (frame was ${raw.config})"
                        else engine
                    }
                }
                val f = File(File(context.cacheDir, "previews").apply { mkdirs() }, "lock_${timeMs}_${System.currentTimeMillis()}.jpg")
                FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                mapOf(
                    "thumb" to f.absolutePath,
                    "width" to bmp.width,
                    "height" to bmp.height,
                    "identity" to identityOk,
                    // Why identity is missing, when it is. "ok" means the lock has what it needs.
                    "identityStatus" to identityStatus,
                    "faces" to rawFaces.mapIndexed { i, k ->
                        mapOf(
                            "kps" to List(10) { j -> (k[j] / w).toDouble() },
                            "emb" to (embeddings[i]?.map { it.toDouble() } ?: emptyList<Double>())
                        )
                    }
                )
            } finally {
                bmp.recycle()
            }
        } catch (_: Throwable) {
            null
        } finally {
            try { ret.release() } catch (_: Throwable) {}
        }
    }

    suspend fun getWaveformPeaks(context: Context, bars: Int = 100): List<Double> = withContext(Dispatchers.IO) {
        val vid = currentVideo ?: return@withContext List(bars) { 0.08 }
        if (!vid.hasAudio) return@withContext List(bars) { 0.05 }
        AudioMixerEngine.extractWaveformPeaks(context, vid.uri, bars)
    }

    fun getStatusSnapshot(): Map<String, Any?> {
        val vid = currentVideo
        val studioSources = SwapController.sourceItems
        return mapOf(
            "running" to (activeJob?.isActive == true),
            "video" to vid?.toMap(),
            "extraClips" to extraClips.map { it.toMap() },
            "videoSources" to videoSources.map { mapOf("id" to it.id, "path" to it.previewPath, "ready" to (it.kps5 != null)) },
            "videoSideSources" to videoSideSources.map { mapOf("id" to it.id, "path" to it.previewPath, "ready" to (it.kps5 != null)) },
            "studioSourceCount" to studioSources.count { it.kps5 != null },
            "studioSideCount" to SwapController.sideItems.count { it.kps5 != null },
            "outputPath" to lastOutputFile?.absolutePath,
            "lastVaultId" to lastVaultItemId,
            "lastVideoFormat" to lastVideoFormat,
            "livePreview" to livePreviewEnabled,
            "showMetrics" to showMetricsEnabled,
            "faceRecMetric" to faceRecMetricEnabled
        )
    }

    fun isRendering(): Boolean = (activeJob?.isActive == true)

    fun setRuntimeFlags(
        context: Context? = null,
        livePreview: Boolean? = null,
        showMetrics: Boolean? = null,
        faceRecMetric: Boolean? = null
    ) {
        livePreview?.let { enabled ->
            livePreviewEnabled = enabled
            if (!enabled) {
                context?.let { ModelHubManager.clearTransientVideoScratch(it) }
                emitEvent(
                    mapOf(
                        "status" to if (isRendering()) "running" else "preview_cleared",
                        "livePreviewCleared" to true,
                        "sbsPaths" to emptyList<String>(),
                        "previewPath" to null
                    )
                )
            }
        }
        showMetrics?.let { showMetricsEnabled = it }
        faceRecMetric?.let { faceRecMetricEnabled = it }
    }

    fun cancelProcessing() {
        cancelRequested = true
    }

    private fun emitEvent(payload: Map<String, Any?>) {
        eventSink?.invoke(payload)
    }

    /**
     * Estimated output size, so the free-space check can be about this job rather than a fixed
     * number.
     *
     * The old guard refused to start below 110 MB no matter what, which is a guess in both
     * directions: a 10-second 720p clip needs about 6 MB, while a long 1080p render can exceed
     * the residue after 110 MB and fail at the save step having already spent the render time.
     */
    private fun estimateOutputBytes(
        outW: Int, outH: Int, durationMs: Long, bitrateMbps: Int
    ): Long {
        val pixels = outW.toLong() * outH.toLong()
        // Scaled from a 1080p reference so a bigger frame gets a bigger allowance without
        // pretending to model the encoder.
        val scale = (pixels / (1920.0 * 1080.0)).coerceIn(0.35, 4.0)
        val video = (bitrateMbps.toLong() * 1_000_000L / 8L) * (durationMs / 1000.0 * scale).toLong()
        // Audio plus the muxer's index and the vault copy that is written alongside it.
        return (video + 2L * 1024L * 1024L) * 2L
    }

    private fun checkHardwareGuards(context: Context, settings: AppSettingsData): Triple<Boolean, Int, String?> {
        var extraSkip = 0
        var warn: String? = null
        if (settings.lowStorageGuardEnabled) {
            try {
                val sf = StatFs(context.filesDir.absolutePath)
                if (sf.availableBytes < 110L * 1024L * 1024L) {
                    return Triple(false, 0, "Low storage (< 110 MB free) — clear Vault or device space")
                }
            } catch (_: Throwable) {}
        }
        try {
            val bat = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (bat != null) {
                val tempTenths = bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300)
                val level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, 80)
                val scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val pct = (level * 100) / scale
                if (settings.thermalGuardEnabled && tempTenths >= 435) {
                    extraSkip += 1
                    warn = "Thermal Cool Guard (${tempTenths / 10f}°C)"
                }
                if (settings.batteryGuardEnabled && pct in 1..10) {
                    extraSkip += 1
                    warn = "Low Battery Saver ($pct%)"
                }
            }
        } catch (_: Throwable) {}
        return Triple(true, extraSkip, warn)
    }

    private fun parseCutSegments(jsonStr: String): List<Pair<Long, Long>> {
        if (jsonStr.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(jsonStr)
            val list = mutableListOf<Pair<Long, Long>>()
            for (i in 0 until arr.length()) {
                val pair = arr.optJSONArray(i) ?: continue
                if (pair.length() >= 2) {
                    val s = pair.getLong(0) * 1000L
                    val e = pair.getLong(1) * 1000L
                    if (e > s) list.add(s to e)
                }
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun startVideoSwap(context: Context, options: VideoSwapOptions): Map<String, Any?> {
        if (activeJob?.isActive == true) return mapOf("ok" to false, "error" to "Video swap already running")
        val vid = currentVideo ?: return mapOf("ok" to false, "error" to "Pick a Target video first")
        val lockPicks = (options.lockFaceEmbeddings?.filter { it.size == 512 }?.takeIf { it.isNotEmpty() })
            ?: listOfNotNull(options.lockFaceEmbedding?.takeIf { it.size == 512 })
        if (options.lockFaceKps != null && lockPicks.isEmpty()) {
            return mapOf("ok" to false, "error" to "Face lock needs the face picked again (no face recognition for it). Choose the face again.")
        }

        val activeSources = if (videoSources.isNotEmpty()) videoSources else SwapController.sourceItems
        val validSources = activeSources.filter { it.kps5 != null }.toList()
        // Video-specific side portraits take precedence. Do not silently pair
        // Studio side portraits with an unrelated Video-specific identity.
        val activeSides = when {
            videoSideSources.isNotEmpty() -> videoSideSources.toList()
            videoSources.isEmpty() -> SwapController.sideItems.toList()
            else -> emptyList()
        }
        if (!options.editorOnlyNoSwap && options.dualFaceMode != "cross_ab" && validSources.isEmpty()) {
            return mapOf("ok" to false, "error" to "Add at least 1 Source portrait")
        }
        if (options.dualFaceMode == "morph_ab" && validSources.size < 2) {
            return mapOf("ok" to false, "error" to "Morph A→B requires at least 2 Source portraits")
        }

        val settings = AppSettings.load(context)
        // Explicit per-render choices must never silently fall back to another model.
        if (options.videoSwapper != null && options.videoSwapper != "auto" &&
            NeuralFaceEngine.resolveSwapperId(options.videoSwapper) != options.videoSwapper)
            return mapOf("ok" to false, "error" to "Selected face-swap model is not installed. Choose another model in Video.")
        if (options.keepOcclusion && options.videoMasker != null && options.videoMasker != "auto" &&
            NeuralFaceEngine.resolveMaskerId(options.videoMasker) != options.videoMasker)
            return mapOf("ok" to false, "error" to "Selected occlusion model is not installed. Choose another model in Video.")
        if (options.hdRestore256 && options.videoRestorer != null && options.videoRestorer != "auto" &&
            NeuralFaceEngine.resolveRestorerId(options.videoRestorer) != options.videoRestorer)
            return mapOf("ok" to false, "error" to "Selected face restoration model is not installed. Choose another model in Video.")
        val (okGuard, _, errGuard) = checkHardwareGuards(context, settings)
        if (!okGuard) return mapOf("ok" to false, "error" to (errGuard ?: "Guard blocked render"))

        livePreviewEnabled = options.livePreview
        showMetricsEnabled = options.showMetrics
        faceRecMetricEnabled = options.faceRecMetric
        cancelRequested = false

        val appCtx = context.applicationContext
        SwapForegroundService.start(appCtx, "TurboSwap Video Engine", "Rendering ${vid.width}×${vid.height}...")
        activeJob = scope.launch {
            // EGL contexts are thread-affine. A coroutine on Dispatchers.Default can
            // resume on a different worker after the decoded-frame channel suspends,
            // leaving the encoder context current on the old thread. Keep the whole
            // consumer/encoder lifecycle on one thread; decoding remains parallel.
            try {
                withVideoEncoderThread {
                    runVideoSwapPipeline(appCtx, vid, validSources, activeSides, options)
                }
            } catch (t: Throwable) {
                AppLogger.log(appCtx, "VideoEngine", "ERROR: ${t.javaClass.simpleName}: ${t.message}")
                emitEvent(mapOf("status" to "error", "error" to (t.message ?: t.javaClass.simpleName)))
            } finally {
                SwapForegroundService.stop(appCtx)
            }
        }
        return mapOf("ok" to true)
    }

    private fun computeOutputDims(srcW: Int, srcH: Int, options: VideoSwapOptions): Pair<Int, Int> {
        val effMax = if (options.previewSnippet2s) min(480, options.maxResolution) else options.maxResolution
        val baseW = if (options.rotateDeg == 90 || options.rotateDeg == 270) srcH else srcW
        val baseH = if (options.rotateDeg == 90 || options.rotateDeg == 270) srcW else srcH
        val targetAspect = when (options.aspectRatio) {
            "9:16" -> 9f / 16f
            "16:9" -> 16f / 9f
            "1:1" -> 1f
            "4:5" -> 4f / 5f
            else -> baseW.toFloat() / max(1, baseH).toFloat()
        }
        var outW: Int
        var outH: Int
        if (targetAspect >= 1f) {
            outW = effMax.coerceAtLeast(128)
            outH = (outW / targetAspect).roundToInt()
        } else {
            outH = effMax.coerceAtLeast(128)
            outW = (outH * targetAspect).roundToInt()
        }
        if (options.aspectRatio == "orig") {
            val longest = max(baseW, baseH).coerceAtLeast(16)
            val s = if (longest > effMax) effMax.toFloat() / longest.toFloat() else 1f
            outW = (baseW * s).roundToInt()
            outH = (baseH * s).roundToInt()
        }
        outW = (((outW + 8) / 16) * 16).coerceAtLeast(128)
        outH = (((outH + 8) / 16) * 16).coerceAtLeast(128)
        return outW to outH
    }

    private fun renderCanvasTransform(
        srcBmp: Bitmap,
        dstBmp: Bitmap,
        options: VideoSwapOptions,
        kps5: FloatArray?,
        progressT: Float
    ) {
        val c = Canvas(dstBmp)
        c.drawColor(Color.BLACK)
        val dw = dstBmp.width.toFloat()
        val dh = dstBmp.height.toFloat()

        val m = Matrix()
        val sw = srcBmp.width.toFloat()
        val sh = srcBmp.height.toFloat()
        m.postTranslate(-sw * 0.5f, -sh * 0.5f)
        if (options.rotateDeg != 0) m.postRotate(options.rotateDeg.toFloat())
        if (options.flipH || options.flipV) m.postScale(if (options.flipH) -1f else 1f, if (options.flipV) -1f else 1f)

        val rotW = if (options.rotateDeg == 90 || options.rotateDeg == 270) sh else sw
        val rotH = if (options.rotateDeg == 90 || options.rotateDeg == 270) sw else sh

        val kbScale = 1.0f + options.kenBurnsZoom * 0.18f * progressT
        if (options.blurredPad && options.aspectRatio != "orig") {
            val coverScale = max(dw / rotW, dh / rotH) * 1.05f
            val bgMat = Matrix(m)
            bgMat.postScale(coverScale, coverScale)
            bgMat.postTranslate(dw * 0.5f, dh * 0.5f)
            val bgPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 128 }
            c.drawBitmap(srcBmp, bgMat, bgPaint)
        }

        val fitScale = if (options.faceAutoZoom || !options.blurredPad) {
            max(dw / rotW, dh / rotH)
        } else {
            min(dw / rotW, dh / rotH)
        } * kbScale

        var offsetX = dw * 0.5f
        var offsetY = dh * 0.5f
        if (options.faceAutoZoom && kps5 != null && kps5.size >= 6 && options.rotateDeg == 0) {
            val fcx = (kps5[0] + kps5[2] + kps5[4]) / 3f
            val fcy = (kps5[1] + kps5[3] + kps5[5]) / 3f
            offsetX = (dw * 0.5f - (fcx - sw * 0.5f) * fitScale).coerceIn(dw * 0.25f, dw * 0.75f)
            offsetY = (dh * 0.46f - (fcy - sh * 0.5f) * fitScale).coerceIn(dh * 0.25f, dh * 0.75f)
        }
        m.postScale(fitScale, fitScale)
        m.postTranslate(offsetX, offsetY)
        c.drawBitmap(srcBmp, m, Paint(Paint.FILTER_BITMAP_FLAG))
    }

    private fun drawCaptionAndWatermark(bmp: Bitmap, options: VideoSwapOptions) {
        val text = options.captionText.trim()
        if (text.isEmpty() && !options.watermarkEnabled) return
        val c = Canvas(bmp)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()

        if (text.isNotEmpty()) {
            val textSizePx = (h * 0.044f).coerceIn(20f, 56f)
            val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                this.textSize = textSizePx
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
                setShadowLayer(4f, 0f, 2f, Color.argb(180, 0, 0, 0))
            }
            val padX = textSizePx * 0.7f
            val padY = textSizePx * 0.42f
            val tw = txtPaint.measureText(text).coerceAtMost(w * 0.88f)
            val cy = when (options.captionPosition) {
                "top" -> h * 0.12f
                "center" -> h * 0.50f
                else -> h * 0.86f
            }
            val bgRect = RectF(
                w * 0.5f - tw * 0.5f - padX,
                cy - textSizePx * 0.78f - padY,
                w * 0.5f + tw * 0.5f + padX,
                cy + textSizePx * 0.30f + padY
            )
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(150, 12, 16, 26)
            }
            c.drawRoundRect(bgRect, textSizePx * 0.45f, textSizePx * 0.45f, bgPaint)
            c.drawText(text, w * 0.5f, cy, txtPaint)
        }

        if (options.watermarkEnabled) {
            val wmSize = (h * 0.025f).coerceIn(14f, 26f)
            val wmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(175, 255, 255, 255)
                textSize = wmSize
                textAlign = Paint.Align.RIGHT
                isFakeBoldText = true
                setShadowLayer(3f, 0f, 1f, Color.argb(160, 0, 0, 0))
            }
            c.drawText("TurboSwap", w - wmSize * 0.9f, h - wmSize * 0.9f, wmPaint)
        }
    }

    private suspend fun CoroutineScope.runVideoSwapPipeline(
        context: Context,
        vid: VideoInspectInfo,
        sources: List<SourceSlot>,
        sides: List<SourceSlot>,
        options: VideoSwapOptions
    ) {
        val settings = AppSettings.load(context)
        val effSwapper = options.videoSwapper ?: NeuralFaceEngine.effectiveModelId(settings, isVideo = true, kind = "swapper")
        val effMasker = options.videoMasker ?: NeuralFaceEngine.effectiveModelId(settings, isVideo = true, kind = "masker")
        val effRestorer = options.videoRestorer ?: NeuralFaceEngine.effectiveModelId(settings, isVideo = true, kind = "restorer")
        var actualCodecUsed = if (options.exportFormat == "gif") "gif" else settings.videoCodec

        // Prepare Source Identities
        var embA: FloatArray? = null
        var embB: FloatArray? = null
        if (!options.editorOnlyNoSwap && sources.isNotEmpty()) {
            val mainSrc = sources.first()
            val firstSide = sides.firstOrNull()
            NativeEngine.nativePrepareSource(
                mainSrc.bitmap, mainSrc.lmResult.packed103x3, mainSrc.lmResult.confidence,
                firstSide?.bitmap, firstSide?.lmResult?.packed103x3, firstSide?.lmResult?.confidence ?: 0f
            )
            if (NeuralFaceEngine.isReady) {
                val frontalPairs = sources.mapNotNull { s -> s.kps5?.let { s.bitmap to it } }
                val sidePairs = sides.mapNotNull { s -> s.kps5?.let { s.bitmap to it } }
                NeuralFaceEngine.prepareMultiSourceEmbedding(frontalPairs, sidePairs)
                // Single-face rendering consumes the fused embedding above.
                // Separate A/B embeddings are only needed by dual and morph modes.
                if (options.dualFaceMode == "dual_2person" || options.dualFaceMode == "morph_ab") {
                    embA = sources.getOrNull(0)?.let { s -> s.kps5?.let { NeuralFaceEngine.extractNormalizedEmbedding(s.bitmap, it) } }
                    embB = sources.getOrNull(1)?.let { s -> s.kps5?.let { NeuralFaceEngine.extractNormalizedEmbedding(s.bitmap, it) } }
                }
            }
        }

        val useNeural = !options.editorOnlyNoSwap && (options.mode != "turbo_3d") && NeuralFaceEngine.isReady
        val (outW, outH) = computeOutputDims(vid.width, vid.height, options)
        val decW = (((vid.width * (min(outW, outH).toFloat() / min(vid.width, vid.height).coerceAtLeast(16))).roundToInt() + 8) / 16 * 16).coerceAtLeast(128)
        val decH = (((vid.height * (decW.toFloat() / vid.width.coerceAtLeast(16))).roundToInt() + 8) / 16 * 16).coerceAtLeast(128)

        val trimStartMs = options.trimStartMs.coerceIn(0L, max(0L, vid.durationMs - 400L))
        val rawEndMs = if (options.previewSnippet2s) min(vid.durationMs, trimStartMs + 2200L)
        else if (options.trimEndMs > trimStartMs) options.trimEndMs else vid.durationMs
        val trimEndMs = rawEndMs.coerceIn(trimStartMs + 400L, max(trimStartMs + 400L, vid.durationMs))
        val trimStartUs = trimStartMs * 1000L
        val trimEndUs = trimEndMs * 1000L
        val cutSegmentsUs = parseCutSegments(options.cutSegmentsJson)
        val effectiveDurationMs = (trimEndMs - trimStartMs).coerceAtLeast(400L)

        val isGifExport = (options.exportFormat == "gif")
        val isRevOrBoomerang = (options.playbackMode == "reverse" || options.playbackMode == "boomerang")
        val revFramesDir = if (isRevOrBoomerang) {
            File(context.cacheDir, "rev_frames_${System.currentTimeMillis()}").apply { mkdirs() }
        } else null
        val revFrameFiles = if (isRevOrBoomerang) ArrayList<File>(200) else null
        val outDir = File(context.cacheDir, "video_out").apply { mkdirs() }
        outDir.listFiles()?.forEach { if (it.isFile) it.delete() }
        val outFile = File(outDir, "TurboSwap_${System.currentTimeMillis()}.${if (isGifExport) "gif" else "mp4"}")
        val previewsDir = File(context.cacheDir, "previews").apply { mkdirs() }
        val livePreviewFile = File(previewsDir, "vid_live_${System.currentTimeMillis()}.jpg")
        val sbsDir = File(previewsDir, "sbs_live").apply {
            mkdirs()
            listFiles()?.forEach { it.delete() }
        }

        AppLogger.log(
            context,
            "VideoEngine",
            "Start render ${vid.width}x${vid.height} -> ${outW}x${outH} mode=${options.mode} neural=$useNeural swapper=$effSwapper kf=${options.keyframeInterval} speed=${options.speed} (${NeuralFaceEngine.executionModeLabel})"
        )

        val extractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var eglSurface: VideoEglEncoderSurface? = null
        var muxer: MediaMuxer? = null
        var producerJob: Job? = null

        var processedFrames = 0
        var totalFrameMs = 0.0
        var muxerStarted = false
        var muxAudioTrack = -1
        var audioTrack = -1
        var firstKeptRawPtsUs = -1L
        var lastKeptRawPtsUs = -1L
        var lastGoodPreviewBmp: Bitmap? = null
        val gifFrames = if (isGifExport) ArrayList<Bitmap>(180) else null
        val poolBitmaps = ArrayList<Bitmap>(3)
        var sbsWriter: SbsPreviewWriter? = null
        var decoderFailed = false

        data class DecodedFrameItem(val bmp: Bitmap?, val rawPtsUs: Long, val isEos: Boolean)
        val freeBmps = Channel<Bitmap>(3)
        val decodedQueue = Channel<DecodedFrameItem>(2)

        try {
            extractor.setDataSource(context, vid.uri, null)
            var videoTrack = -1
            var videoFmt: MediaFormat? = null
            var audioFmt: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/") && videoTrack < 0) { videoTrack = i; videoFmt = fmt }
                else if (mime.startsWith("audio/") && audioTrack < 0) { audioTrack = i; audioFmt = fmt }
            }
            if (videoTrack < 0 || videoFmt == null) throw RuntimeException("No video track found")
            extractor.selectTrack(videoTrack)
            if (trimStartUs > 0L) extractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            videoFmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)

            val videoMime = videoFmt.getString(MediaFormat.KEY_MIME) ?: "video/avc"
            decoder = MediaCodec.createDecoderByType(videoMime)
            decoder.configure(videoFmt, null, null, 0)
            decoder.start()

            val targetFps = when {
                isGifExport -> minOf(12f, vid.fps)
                options.fpsCap > 0 -> minOf(options.fpsCap.toFloat(), vid.fps)
                else -> vid.fps
            }
            val minFrameIntervalUs = if (targetFps > 0) (1_000_000L / targetFps.toLong()).coerceAtLeast(1L) else 0L
            val estimatedTotalFrames = ((effectiveDurationMs / 1000.0) * targetFps / options.speed.coerceIn(0.5f, 2.0f)).roundToInt().coerceAtLeast(1)

            // Mix/stretch custom audio track upfront if needed (including multi-clip audio concat)
            val hasExtraClipAudio = extraClips.isNotEmpty() && !isRevOrBoomerang
            val customAudioFile = if (!isGifExport && !options.previewSnippet2s &&
                (hasExtraClipAudio || options.audioMix.bgmUri != null || abs(options.speed - 1.0f) > 0.03f ||
                    abs(options.audioMix.eqBass) > 0.05f || abs(options.audioMix.eqMid) > 0.05f ||
                    abs(options.audioMix.eqTreble) > 0.05f || options.audioMix.voiceFx != "none" ||
                    abs(options.audioMix.originalVolume - 1.0f) > 0.05f)
            ) {
                val aOut = File(outDir, "mixed_audio_${System.currentTimeMillis()}.mp4")
                val extraDurMs = if (hasExtraClipAudio) extraClips.sumOf { it.durationMs } else 0L
                val targetDurUs = (((effectiveDurationMs + extraDurMs) * 1000L) / options.speed.coerceIn(0.5f, 2.0f)).toLong()
                val extraAudioTriples = if (hasExtraClipAudio) {
                    extraClips.map { Triple(it.uri, 0L, it.durationMs * 1000L) }
                } else emptyList()
                if (AudioMixerEngine.processAndEncodeAudioTrack(
                        context, vid.uri, trimStartUs, trimEndUs, targetDurUs, options.audioMix, aOut, extraAudioTriples
                    )
                ) aOut else null
            } else null

            var muxVideoTrack = -1
            if (!isGifExport) {
                val wantHevc = (settings.videoCodec == "hevc")
                val userBitrate = settings.videoBitrateMbps.coerceIn(6, 32) * 1_000_000
                val bitrate = (outW.toLong() * outH.toLong() * 5L).coerceIn(2_500_000L, userBitrate.toLong()).toInt()
                val fpsInt = targetFps.roundToInt().coerceIn(10, 60)

                fun createAndConfigEncoder(mime: String): MediaCodec {
                    val fmt = MediaFormat.createVideoFormat(mime, outW, outH).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                        setInteger(MediaFormat.KEY_FRAME_RATE, fpsInt)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    }
                    val enc = MediaCodec.createEncoderByType(mime)
                    try {
                        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        return enc
                    } catch (t: Throwable) {
                        try { enc.release() } catch (_: Throwable) {}
                        throw t
                    }
                }

                encoder = if (wantHevc) {
                    try {
                        actualCodecUsed = "hevc"
                        createAndConfigEncoder(MediaFormat.MIMETYPE_VIDEO_HEVC)
                    } catch (t: Throwable) {
                        AppLogger.log(context, "VideoEngine", "HEVC encoder unsupported (${t.message}), falling back to H.264")
                        actualCodecUsed = "h264"
                        createAndConfigEncoder(MediaFormat.MIMETYPE_VIDEO_AVC)
                    }
                } else {
                    actualCodecUsed = "h264"
                    createAndConfigEncoder(MediaFormat.MIMETYPE_VIDEO_AVC)
                }
                val encInputSurface = encoder.createInputSurface()
                encoder.start()
                eglSurface = VideoEglEncoderSurface(encInputSurface, outW, outH)
                muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            }

            // Per-job free-space check, before the expensive part. Finding out there is no room
            // after a 47-second render is the worst possible moment, and the old fixed 110 MB
            // floor could not tell a short clip from a long one.
            if (settings.lowStorageGuardEnabled) {
                try {
                    val need = estimateOutputBytes(outW, outH, effectiveDurationMs, settings.videoBitrateMbps)
                    val have = StatFs(context.filesDir.absolutePath).availableBytes
                    if (have < need) {
                        emitEvent(mapOf(
                            "status" to "failed",
                            "error" to "Not enough free space for this render. This clip needs " +
                                "about ${need / (1024 * 1024)} MB and ${have / (1024 * 1024)} MB is " +
                                "free. Trim the clip shorter, lower the resolution, or clear space."
                        ))
                        // `encoder` is a nullable local here, not the later non-null one.
                        try { muxer?.release() } catch (_: Throwable) {}
                        try { encoder?.stop() } catch (_: Throwable) {}
                        try { encoder?.release() } catch (_: Throwable) {}
                        try { outFile.delete() } catch (_: Throwable) {}
                        return
                    }
                } catch (_: Throwable) {}
            }

            repeat(3) {
                val b = Bitmap.createBitmap(decW, decH, Bitmap.Config.ARGB_8888)
                poolBitmaps.add(b)
                freeBmps.trySend(b)
            }
            val swapOutBmp = Bitmap.createBitmap(decW, decH, Bitmap.Config.ARGB_8888)
            val finalOutBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val thumbSnapBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)

            // Preallocated Side-by-Side Live Preview canvas (480px wide, async conflated IO writer).
            // Build 114 moved all of this into one holder so the per-frame publish is a single
            // call instead of a dozen locals - the method had grown past what the Kotlin backend
            // could transform (StackOverflowError inside "Couldn't transform method node").
            val sbs = SbsPreviewWriter(outW, outH).also { sbsWriter = it }

            val kpsSmoother = TemporalKpsSmoother()
            val anchors103Smoother = TemporalAnchors103Smoother()
            var lastKnownKps: FloatArray? = null
            var lastKnown103: FloatArray? = null
            var missedFaceStreak = 0
            // Face lock state. Created once per render; only the single-face branch reads it.
            val faceLock = options.lockFaceKps?.takeIf { it.size >= 10 }?.let { seed ->
                FaceLockTracker.withPicks(seed, (options.lockFaceEmbeddings?.filter { it.size == 512 }?.takeIf { it.isNotEmpty() })
                    ?: listOfNotNull(options.lockFaceEmbedding?.takeIf { it.size == 512 }))
            }
            var faceLockHits = 0
            var faceLockMisses = 0
            var prevRawBmp: Bitmap? = null

            var hasCachedPatch = false
            var cachedSwapperId = "hififace"
            var keyframeKps: FloatArray? = null
            var framesSinceKeyframe = 0
            var keyframeCount = 0
            val hist16 = FloatArray(16)
            val frameMetrics3 = FloatArray(3)

            var lastBaseSimPct: Float? = null
            var lastSwapSimPct: Float? = null
            var trackEmb0: FloatArray? = null
            var trackEmb1: FloatArray? = null
            var lastBystanderBoxes: FloatArray? = null
            var lastBystanderCount = 0
            val effGrade24 = options.gradeParams24.copyOf().apply {
                if (options.portraitBokeh && options.bokehStrength > 0.02f) {
                    this[11] = max(this[11], options.bokehStrength.coerceIn(0f, 1f))
                }
            }
            val effHasProGrade = effGrade24.any { abs(it) > 0.01f }

            var encoderDone = isGifExport
            var freezeInjected = false

            var lastEncodedPtsUs = -1L
            val progressThrottle = VideoProgressThrottle()
            val tPipelineStart = System.nanoTime()
            val hasProGrade = options.gradeParams24.any { abs(it) > 0.005f }
            val needsCanvasTransform = (outW != decW || outH != decH ||
                options.aspectRatio != "orig" || options.rotateDeg != 0 ||
                options.flipH || options.flipV || options.faceAutoZoom ||
                abs(options.kenBurnsZoom) > 0.01f || options.splitScreenBeforeAfter ||
                options.captionText.isNotBlank() || options.watermarkEnabled)

            val encInfo = MediaCodec.BufferInfo()

            fun drainEncoder(endOfStream: Boolean) {
                val enc = encoder ?: return
                val mx = muxer ?: return
                if (endOfStream) try { enc.signalEndOfInputStream() } catch (_: Throwable) {}
                var emptyWaits = 0
                while (true) {
                    val outIdx = enc.dequeueOutputBuffer(encInfo, if (endOfStream) 10_000L else 0L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream || ++emptyWaits > 240) break
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            emptyWaits = 0
                            if (!muxerStarted) {
                                muxVideoTrack = mx.addTrack(enc.outputFormat)
                                if (customAudioFile != null) {
                                    try {
                                        audioExtractor.setDataSource(customAudioFile.absolutePath)
                                        for (t in 0 until audioExtractor.trackCount) {
                                            val af = audioExtractor.getTrackFormat(t)
                                            if (af.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                                                muxAudioTrack = mx.addTrack(af)
                                                audioTrack = t
                                                break
                                            }
                                        }
                                    } catch (_: Throwable) { muxAudioTrack = -1 }
                                } else if (!isRevOrBoomerang && audioTrack >= 0 && audioFmt != null && abs(options.speed - 1.0f) < 0.03f && options.audioMix.originalVolume > 0.02f) {
                                    try { muxAudioTrack = mx.addTrack(audioFmt) } catch (_: Throwable) { muxAudioTrack = -1 }
                                }
                                mx.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            emptyWaits = 0
                            val encodedBuf = enc.getOutputBuffer(outIdx)
                            if (encodedBuf != null && muxerStarted &&
                                (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && encInfo.size > 0
                            ) {
                                encodedBuf.position(encInfo.offset)
                                encodedBuf.limit(encInfo.offset + encInfo.size)
                                mx.writeSampleData(muxVideoTrack, encodedBuf, encInfo)
                            }
                            enc.releaseOutputBuffer(outIdx, false)
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                encoderDone = true; break
                            }
                        }
                    }
                }
            }

            emitEvent(
                mapOf(
                    "status" to "running", "frame" to 0, "totalFrames" to estimatedTotalFrames,
                    "progress" to 0.0, "avgMs" to 0.0, "etaSeconds" to 0.0,
                    "logic" to when {
                        options.editorOnlyNoSwap -> "Editor-Only Pipeline"
                        useNeural -> "2-Stage Pipelined + GLES"
                        else -> "Turbo 3D (Experimental)"
                    }
                )
            )

            // Stage 1 Producer: MediaCodec Decode + YUV->ARGB overlapping concurrently with Stage 2 ONNX/GLES/Encode
            val decRef = decoder
            producerJob = launch(Dispatchers.Default) {
                val decInfo = MediaCodec.BufferInfo()
                var pInputDone = false
                var pDecodeDone = false
                var pLastKeptPtsUs = -1_000_000L
                var decodeFailure: Exception? = null
                try {
                    while (!pDecodeDone && isActive && !cancelRequested) {
                        if (!pInputDone) {
                            val inIdx = decRef.dequeueInputBuffer(8_000L)
                            if (inIdx >= 0) {
                                val inBuf = decRef.getInputBuffer(inIdx)
                                val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                                val samplePts = extractor.sampleTime
                                if (sampleSize < 0 || (trimEndUs > 0L && samplePts > trimEndUs + 250_000L)) {
                                    decRef.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    pInputDone = true
                                } else {
                                    decRef.queueInputBuffer(inIdx, 0, sampleSize, samplePts, 0)
                                    extractor.advance()
                                }
                            }
                        }
                        val outIdx = decRef.dequeueOutputBuffer(decInfo, 8_000L)
                        if (outIdx >= 0) {
                            val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            val rawPtsUs = decInfo.presentationTimeUs
                            val pastEnd = (trimEndUs > 0L && rawPtsUs > trimEndUs)
                            val inCutOut = cutSegmentsUs.isNotEmpty() && cutSegmentsUs.any { rawPtsUs in it.first..it.second }
                            val inTrimWindow = (rawPtsUs >= trimStartUs) && !pastEnd && !inCutOut
                            val keepFrame = !isEos && decInfo.size > 0 && inTrimWindow &&
                                (minFrameIntervalUs == 0L || (rawPtsUs - pLastKeptPtsUs) >= (minFrameIntervalUs * 9L / 10L))

                            if (keepFrame) {
                                pLastKeptPtsUs = rawPtsUs
                                val image = decRef.getOutputImage(outIdx)
                                if (image != null) {
                                    val targetBmp = freeBmps.receive()
                                    try {
                                        val planes = image.planes
                                        NativeEngine.nativeYuv420ToBitmap(
                                            planes[0].buffer, planes[1].buffer, planes[2].buffer,
                                            planes[0].rowStride, planes[1].rowStride, planes[1].pixelStride,
                                            image.width, image.height, vid.rotation, targetBmp
                                        )
                                    } finally {
                                        image.close()
                                    }
                                    decRef.releaseOutputBuffer(outIdx, false)
                                    decodedQueue.send(DecodedFrameItem(targetBmp, rawPtsUs, false))
                                } else {
                                    decRef.releaseOutputBuffer(outIdx, false)
                                }
                            } else {
                                decRef.releaseOutputBuffer(outIdx, false)
                            }
                            if (isEos || pastEnd) {
                                pDecodeDone = true
                            }
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    decodeFailure = failure
                } finally {
                    // Drain queued frames, then deliver an error rather than false completion.
                    closeDecodedFrames(decodedQueue, decodeFailure, cancelRequested)
                }
            }

            // Stage 2 Consumer: Optical Flow + Neural/GLES + Encode
            for (df in decodedQueue) {
                if (cancelRequested || !isActive || df.isEos || df.bmp == null) break
                val decBmp = df.bmp
                val rawPtsUs = df.rawPtsUs
                if (firstKeptRawPtsUs < 0L) firstKeptRawPtsUs = rawPtsUs
                lastKeptRawPtsUs = rawPtsUs

                val tFrame0 = System.nanoTime()
                var detectMs = 0.0
                var swapMs = 0.0
                var encodeMs = 0.0
                val progressT = ((rawPtsUs - trimStartUs).toFloat() / (effectiveDurationMs * 1000f)).coerceIn(0f, 1f)
                var logicTag = when {
                    options.editorOnlyNoSwap -> "Pro Editor Pass"
                    useNeural -> "Pipelined + Detection"
                    else -> "Turbo 3D (WIP)"
                }

                // Periodically check thermal/battery guard every 20 frames
                // Profile tracking state: the last fully-observed pose, and how many frames have
                // chained a reconstruction off it. Both reset on a scene cut or a lost face.
                var profileSeedKps: FloatArray? = null
                var profileSeedBox: ProfileLandmarkCompletion.Box? = null
                var profileSeedMs = 0L
                var profileFillStreak = 0
                var effKf = options.keyframeInterval
                if (processedFrames % 20 == 0) {
                    val (_, extraSkip, warn) = checkHardwareGuards(context, settings)
                    effKf += extraSkip
                    if (warn != null) logicTag = warn
                }

                NativeEngine.nativeComputeFrameMetrics(decBmp, hist16, hist16, frameMetrics3)
                val sceneCut = processedFrames > 0 && frameMetrics3[0] > 0.28f
                if (sceneCut) {
                    // Never carry landmarks or a cached face across a detected cut.
                    profileSeedKps = null
                    profileSeedBox = null
                    profileFillStreak = 0
                    kpsSmoother.reset()
                    anchors103Smoother.reset()
                    lastKnownKps = null
                    lastKnown103 = null
                    missedFaceStreak = 0
                    hasCachedPatch = false
                    keyframeKps = null
                    framesSinceKeyframe = 0
                }

                var swappedDecBmp: Bitmap = decBmp

                if (!options.editorOnlyNoSwap && useNeural) {
                    val td0 = System.nanoTime()
                    if (options.dualFaceMode == "dual_2person" || options.dualFaceMode == "cross_ab") {
                        val multiRaw = HybridLandmarkBridge.detectVideoMultiFast(decBmp, 2)
                        detectMs = (System.nanoTime() - td0) / 1_000_000.0
                        val ts0 = System.nanoTime()
                        if (multiRaw.size >= 2) {
                            var k0 = multiRaw[0]
                            var k1 = multiRaw[1]
                            if (options.identityReLock && NeuralFaceEngine.isReady && processedFrames % effKf == 0) {
                                val probe0 = NeuralFaceEngine.extractNormalizedEmbedding(decBmp, k0)
                                val probe1 = NeuralFaceEngine.extractNormalizedEmbedding(decBmp, k1)
                                val prev0 = trackEmb0
                                val prev1 = trackEmb1
                                if (probe0 != null && probe1 != null) {
                                    if (prev0 != null && prev1 != null) {
                                        fun dot(a: FloatArray, b: FloatArray): Float {
                                            var s = 0f
                                            for (i in 0 until min(a.size, b.size)) s += a[i] * b[i]
                                            return s
                                        }
                                        val keepScore = dot(probe0, prev0) + dot(probe1, prev1)
                                        val swapScore = dot(probe0, prev1) + dot(probe1, prev0)
                                        if (swapScore > keepScore + 0.08f) {
                                            val tmpK = k0; k0 = k1; k1 = tmpK
                                            trackEmb0 = probe1; trackEmb1 = probe0
                                        } else {
                                            trackEmb0 = probe0; trackEmb1 = probe1
                                        }
                                    } else {
                                        trackEmb0 = probe0; trackEmb1 = probe1
                                    }
                                }
                            }
                            val multi = listOf(k0, k1)
                            var curWork = decBmp.copy(Bitmap.Config.ARGB_8888, true)
                            // Build 115: three fresh full-frame bitmaps per frame (curWork,
                            // stepOut, origOut) was ~11 MB of garbage per frame, ~5 GB across a
                            // 15 s clip - the GC cost behind "Min 30 ms" against "Max 7647 ms".
                            // stepOut is overwritten wholesale by the native blend and consumed
                            // before the frame ends, so one reused buffer is enough. curWork is
                            // recycled at the end of the frame by the existing code.
                            val stepOutBmp = Bitmap.createBitmap(decW, decH, Bitmap.Config.ARGB_8888)
                            val f0Emb = if (options.dualFaceMode == "cross_ab") {
                                NeuralFaceEngine.extractNormalizedEmbedding(decBmp, multi[1])
                            } else embA
                            val f1Emb = if (options.dualFaceMode == "cross_ab") {
                                NeuralFaceEngine.extractNormalizedEmbedding(decBmp, multi[0])
                            } else (embB ?: embA)
                            for ((slotIdx, pair) in listOf(multi[0] to f0Emb, multi[1] to f1Emb).withIndex()) {
                                val patch = NeuralFaceEngine.runSwapPatchWithRawEmbedding(
                                    curWork, pair.first, pair.second, options.identityBlend,
                                    // The engine owns one previous-mask buffer, not one
                                    // per person. Never carry it between dual-face slots.
                                    options.keepOcclusion, false,
                                    effSwapper, effMasker
                                ) ?: continue
                                val stepOut = stepOutBmp
                                val br = NativeEngine.nativeBlendNeuralPatchEx(
                                    curWork, stepOut, patch.patchRgbNchw, patch.patchMask, patch.occKeepMask,
                                    patch.patchSize, patch.mats12, options.skinMatch, options.relight, 1.0f,
                                    options.feather, if (options.keepOcclusion) 0.88f else 0.25f, 0.18f,
                                    options.antiMosaic, options.maskExpand, options.fast4TapShader, slotIdx
                                )
                                if (br[0] > 0.5f) curWork = stepOut
                            }
                            Canvas(swapOutBmp).drawBitmap(curWork, 0f, 0f, null)
                            curWork.recycle()
                            if (!stepOutBmp.isRecycled) stepOutBmp.recycle()
                            swappedDecBmp = swapOutBmp
                            lastKnownKps = multi.first()
                            logicTag = if (options.dualFaceMode == "cross_ab") "Cross-Swap A↔B" else "Dual 2-Face Swap"
                        } else if (multiRaw.size == 1) {
                            lastKnownKps = kpsSmoother.smooth(multiRaw.first())
                        }
                        swapMs = (System.nanoTime() - ts0) / 1_000_000.0
                    } else {
                        // Build 122: optical flow tracking is removed from the app. The face is detected
                        // on every frame; the neural patch reuse limit still decides when the patch refreshes.
                        var rawKps: FloatArray? = null
                        var profileTag: String? = null
                        var observedBox: ProfileLandmarkCompletion.Box? = profileSeedBox
                        if (faceLock != null) {
                            // Every face in this frame, matched against the locked face. A frame
                            // without the locked face gets no swap at all (rawKps stays null).
                            val wF = decBmp.width.toFloat()
                            val rawFaces = HybridLandmarkBridge.detectVideoMultiFast(decBmp, 6)
                            val cands = rawFaces.map { k -> FloatArray(10) { i -> k[i] / wF } }
                            if (sceneCut) faceLock.reset()
                            // Identity: every face in the frame is embedded and compared with the picked
                            // face. A null embedding (model missing) becomes an empty array and never matches.
                            val hit = if (faceLock.hasIdentity()) {
                                val embs = rawFaces.map { k ->
                                    NeuralFaceEngine.extractNormalizedEmbedding(decBmp, k) ?: FloatArray(0)
                                }
                                faceLock.select(cands, embs)
                            } else {
                                faceLock.select(cands)
                            }
                            if (hit != null) {
                                rawKps = FloatArray(10) { i -> hit[i] * wF }
                                faceLockHits++
                                logicTag = "Locked Face"
                                if (faceLockHits == 1) AppLogger.log(context, "VideoEngine", "Face lock acquired at frame $processedFrames (${cands.size} face(s) in frame, similarity ${"%.2f".format(faceLock.lastSimilarity())})")
                            } else {
                                faceLockMisses++
                                logicTag = "Locked Face Not Visible"
                            }
                        }
                        if (rawKps == null && faceLock == null) {
                            rawKps = HybridLandmarkBridge.detectVideoFastRoi(decBmp, lastKnownKps, settings.faceTrackingQuality)
                                ?: if (missedFaceStreak >= 2 || processedFrames == 0 || sceneCut) {
                                    HybridLandmarkBridge.detectAnchors(decBmp, 0).kps5
                                } else null
                        }
                        // A turned face returns only the visible landmarks, so every strict path
                        // above says "no face". Before giving up, try to carry the hidden points
                        // forward from the last complete pose.
                        if (rawKps == null && faceLock == null && settings.profileTracking && !sceneCut) {
                            val partial = HybridLandmarkBridge.detectVideoPartial(decBmp, settings.faceTrackingQuality)
                            if (partial != null) {
                                observedBox = partial.box
                                val nowMs = processedFrames * 1000L / 30L  // frame clock is monotonic and sufficient here
                                val res = ProfileLandmarkCompletion.complete(
                                    partial = partial.pointsWithHoles,
                                    previousComplete = profileSeedKps,
                                    previousBox = profileSeedBox,
                                    currentBox = partial.box,
                                    gapMs = (nowMs - profileSeedMs).coerceAtLeast(0L),
                                    chainedFills = profileFillStreak,
                                )
                                if (res != null) {
                                    rawKps = res.points
                                    profileFillStreak++
                                    profileTag = "Profile Track ${res.yawDeg.toInt()}°"
                                } else {
                                    // Keep the seed: the pose reference is still valid, the fill
                                    // simply could not be justified this frame.
                                    profileSeedKps = partial.pointsWithHoles.takeIf {
                                        ProfileLandmarkCompletion.presentIndices(it).size == 5
                                    } ?: profileSeedKps
                                }
                            }
                        }
                        detectMs = (System.nanoTime() - td0) / 1_000_000.0

                        val smoothedKps = if (rawKps != null) {
                            missedFaceStreak = 0
                            // A fully observed face is the only trustworthy pose reference.
                            if (profileTag == null) {
                                profileSeedKps = rawKps.copyOf()
                                profileSeedBox = observedBox
                                profileSeedMs = processedFrames * 1000L / 30L
                                profileFillStreak = 0
                            }
                            kpsSmoother.smooth(rawKps).also { lastKnownKps = it }
                        } else {
                            missedFaceStreak++
                            // One rejected frame must not become an unswapped frame: that single
                            // alternation is what reads as a blink. Only a sustained miss
                            // (more than HOLD_FLOOR frames) falls back to the full policy.
                            if (faceLock == null && videoMayHoldFrame(
                                    options.keyframeInterval,
                                    missedFaceStreak, lastKnownKps != null)) {
                                logicTag = "Hold Track"
                                lastKnownKps
                            } else {
                                // Require reacquisition; stale geometry/patch must not leak into a later face.
                                lastKnownKps = null
                                kpsSmoother.reset()
                                hasCachedPatch = false
                                keyframeKps = null
                                null
                            }
                        }

                        if (smoothedKps != null) {
                            val ts0 = System.nanoTime()
                            val eyeDist = max(8f, hypot((smoothedKps[2] - smoothedKps[0]).toDouble(), (smoothedKps[3] - smoothedKps[1]).toDouble()).toFloat())
                            val kfKps = keyframeKps
                            var motionShift = 0f
                            var exprDelta = 0f
                            if (kfKps != null) {
                                for (i in 0 until 5) {
                                    motionShift = max(motionShift, hypot((smoothedKps[i * 2] - kfKps[i * 2]).toDouble(), (smoothedKps[i * 2 + 1] - kfKps[i * 2 + 1]).toDouble()).toFloat())
                                }
                                val kfEyeDist = max(8f, hypot((kfKps[2] - kfKps[0]).toDouble(), (kfKps[3] - kfKps[1]).toDouble()).toFloat())
                                val curMouthR = hypot((smoothedKps[8] - smoothedKps[6]).toDouble(), (smoothedKps[9] - smoothedKps[7]).toDouble()).toFloat() / eyeDist
                                val kfMouthR = hypot((kfKps[8] - kfKps[6]).toDouble(), (kfKps[9] - kfKps[7]).toDouble()).toFloat() / kfEyeDist
                                val curEmY = (((smoothedKps[7] + smoothedKps[9]) * 0.5f) - ((smoothedKps[1] + smoothedKps[3]) * 0.5f)) / eyeDist
                                val kfEmY = (((kfKps[7] + kfKps[9]) * 0.5f) - ((kfKps[1] + kfKps[3]) * 0.5f)) / kfEyeDist
                                exprDelta = max(abs(curMouthR - kfMouthR), abs(curEmY - kfEmY))
                            }
                            val eA = embA
                            val eB = embB
                            val isMorph = (options.dualFaceMode == "morph_ab" && eA != null && eB != null)
                            // Thresholds scale with how many frames we have already agreed to
                            // reuse, so the fast path stays reachable. Fixed 0.08/0.10 meant
                            // the first hint of head motion spent a full neural pass.
                            val needNeuralKeyframe = VideoKeyframePolicy.needsNeuralKeyframe(
                                hasCachedPatch = hasCachedPatch,
                                sceneCut = sceneCut,
                                isMorph = isMorph,
                                refreshDue = videoRefreshDue(
                                    options.keyframeInterval, effKf, framesSinceKeyframe
                                ),
                                motionRatio = motionShift / eyeDist,
                                expressionDelta = exprDelta,
                                skipLevel = effKf,
                            ) ||
                            // A landmarks-completed turned face must NOT reuse a cached patch.
                            //
                            // ProfileLandmarkCompletion invents the points the detector cannot see
                            // from the last complete pose. Those points are a good estimate for
                            // the MASK - and the mask is what decides where a face belongs - but
                            // they are not measured, so warping an old patch onto them puts the
                            // old frontal nose and forehead where the new turned ones are not.
                            // That is the owner's report: on a head turn the face tears and the
                            // forehead is worst. Measured points get a warp; estimated ones get a
                            // real neural pass.
                            profileTag != null

                            if (needNeuralKeyframe) {
                                logicTag = when {
                                    isMorph -> "Identity Morph A→B"
                                    sceneCut -> "Scene-Cut Keyframe"
                                    profileTag != null -> "Profile Keyframe"
                                    exprDelta > 0.10f -> "Expression Keyframe"
                                    else -> "Neural Keyframe"
                                }
                                val activeEmb = if (options.dualFaceMode == "morph_ab" && eA != null && eB != null) {
                                    val mt = when (options.morphCurve) {
                                        "ease_in_out" -> progressT * progressT * (3f - 2f * progressT)
                                        "pingpong" -> if (progressT < 0.5f) progressT * 2f else (1f - progressT) * 2f
                                        else -> progressT
                                    }
                                    NeuralFaceEngine.blendEmbeddings(eA, eB, mt)
                                } else null

                                if (faceRecMetricEnabled && !isMorph) {
                                    lastBaseSimPct = NeuralFaceEngine.computeFaceSimilarity(decBmp, smoothedKps)
                                }
                                val patch = NeuralFaceEngine.runSwapPatchWithRawEmbedding(
                                    decBmp, smoothedKps, activeEmb, options.identityBlend,
                                    options.keepOcclusion, options.temporalOccReuse && processedFrames > 0 && !sceneCut && (keyframeCount % 2 == 1),
                                    effSwapper, effMasker
                                )
                                // A failed refresh must be retried, never followed by stale-patch reuse.
                                hasCachedPatch = false
                                if (patch != null) {
                                    val bRes = NativeEngine.nativeBlendNeuralPatchEx(
                                        decBmp, swapOutBmp, patch.patchRgbNchw, patch.patchMask, patch.occKeepMask,
                                        patch.patchSize, patch.mats12, options.skinMatch, options.relight, 1.0f,
                                        options.feather, if (options.keepOcclusion) 0.88f else 0.25f, 0.18f,
                                        options.antiMosaic, options.maskExpand, options.fast4TapShader, 0
                                    )
                                    if (bRes[0] > 0.5f) {
                                        cachedSwapperId = patch.swapperId
                                        keyframeKps = smoothedKps.copyOf()
                                        framesSinceKeyframe = 0
                                        keyframeCount++
                                        hasCachedPatch = true
                                        if (options.hdRestore256 && NeuralFaceEngine.hasRestorer) {
                                            NeuralFaceEngine.runFaceRestore(swapOutBmp, smoothedKps, 0.55f, effRestorer)
                                        }
                                        if (faceRecMetricEnabled) {
                                            lastSwapSimPct = NeuralFaceEngine.computeFaceSimilarity(swapOutBmp, smoothedKps)
                                        }
                                        swappedDecBmp = swapOutBmp
                                    }
                                }
                            } else {
                                // Ultra-fast skip frame: reuse GPU-resident texNeuralPatch + 4-tap Mitchell!
                                val tpl = NeuralFaceEngine.templateTypeForSwapper(cachedSwapperId)
                                var reusedSuccessfully = false
                                val mats12 = FloatArray(12)
                                if (NativeEngine.nativeComputeTemplateMats(smoothedKps, 256, tpl, mats12)) {
                                    val rRes = NativeEngine.nativeReuseCachedNeuralBlend(
                                        decBmp, swapOutBmp, mats12, options.skinMatch, options.relight,
                                        1.0f, options.feather, if (options.keepOcclusion) 0.88f else 0.25f,
                                        0.18f, options.antiMosaic, options.fast4TapShader, 0.35f, 0
                                    )
                                    if (rRes[0] > 0.5f) {
                                        framesSinceKeyframe++
                                        swappedDecBmp = swapOutBmp
                                        reusedSuccessfully = true
                                    }
                                }
                                if (!reusedSuccessfully) hasCachedPatch = false
                            }
                            swapMs = (System.nanoTime() - ts0) / 1_000_000.0
                        }
                    }
                } else if (!options.editorOnlyNoSwap) {
                    // Turbo 3D (Experimental · WIP)
                    val td0 = System.nanoTime()
                    val lm = HybridLandmarkBridge.detectAnchors(decBmp, 0)
                    detectMs = (System.nanoTime() - td0) / 1_000_000.0
                    val smoothed103 = if (lm.packed103x3 != null) {
                        missedFaceStreak = 0
                        lm.kps5?.let { lastKnownKps = kpsSmoother.smooth(it) }
                        anchors103Smoother.smooth(lm.packed103x3).also { lastKnown103 = it }
                    } else {
                        missedFaceStreak++
                        if (missedFaceStreak <= 3) { logicTag = "Hold Last 3D Mesh"; lastKnown103 } else null
                    }
                    if (smoothed103 != null) {
                        val ts0 = System.nanoTime()
                        val prep = NativeEngine.nativePrepareTarget(decBmp, smoothed103, 0.85f, false, null, null, 0f)
                        if (prep[0] > 0.5f) {
                            val gen = NativeEngine.nativeGenerate(decBmp, swapOutBmp, options.skinMatch, options.relight, 1.0f, options.feather, 0.82f)
                            if (gen[0] > 0.5f) swappedDecBmp = swapOutBmp
                        }
                        swapMs = (System.nanoTime() - ts0) / 1_000_000.0
                    }
                }

                // Zero-copy ping-pong bitmap handoff: return previous frame to producer, keep current as prevRawBmp
                prevRawBmp?.let { freeBmps.trySend(it) }
                prevRawBmp = decBmp

                // Optional Privacy Blur Bystander Faces
                if (options.privacyBlurBystanders) {
                    if (processedFrames % max(1, effKf) == 0 || lastBystanderBoxes == null) {
                        val allKps = HybridLandmarkBridge.detectVideoMultiFast(decBmp, 6)
                        val primary = lastKnownKps
                        val bystanderList = if (primary != null) {
                            val pCx = (primary[0] + primary[2] + primary[4]) / 3f
                            val pCy = (primary[1] + primary[3] + primary[7] + primary[9]) / 4f
                            val eyeD = max(12f, hypot((primary[2] - primary[0]).toDouble(), (primary[3] - primary[1]).toDouble()).toFloat())
                            allKps.filter { fk ->
                                val fCx = (fk[0] + fk[2] + fk[4]) / 3f
                                val fCy = (fk[1] + fk[3] + fk[7] + fk[9]) / 4f
                                val dist = hypot((fCx - pCx).toDouble(), (fCy - pCy).toDouble()).toFloat()
                                dist > eyeD * 1.35f
                            }
                        } else emptyList()
                        if (bystanderList.isNotEmpty()) {
                            val boxes = FloatArray(bystanderList.size * 4)
                            for ((bi, fk) in bystanderList.withIndex()) {
                                val fCx = (fk[0] + fk[2] + fk[4]) / 3f
                                val fCy = (fk[1] + fk[3] + fk[7] + fk[9]) / 4f
                                val ed = max(10f, hypot((fk[2] - fk[0]).toDouble(), (fk[3] - fk[1]).toDouble()).toFloat())
                                boxes[bi * 4 + 0] = fCx - ed * 1.45f
                                boxes[bi * 4 + 1] = fCy - ed * 1.75f
                                boxes[bi * 4 + 2] = fCx + ed * 1.45f
                                boxes[bi * 4 + 3] = fCy + ed * 1.75f
                            }
                            lastBystanderBoxes = boxes
                            lastBystanderCount = bystanderList.size
                        } else {
                            lastBystanderBoxes = null
                            lastBystanderCount = 0
                        }
                    }
                    val bBoxes = lastBystanderBoxes
                    if (bBoxes != null && lastBystanderCount > 0) {
                        if (swappedDecBmp === decBmp) {
                            Canvas(swapOutBmp).drawBitmap(decBmp, 0f, 0f, null)
                            swappedDecBmp = swapOutBmp
                        }
                        NativeEngine.nativeBlurBystanderFaces(swappedDecBmp, bBoxes, lastBystanderCount)
                    }
                }

                // Apply optional Pro Grade LUT/Tone/Retouch/Bokeh onto swapped frame
                if (effHasProGrade) {
                    NativeEngine.nativeApplyProGrade(swappedDecBmp, effGrade24, lastKnownKps, 0.25f, processedFrames)
                }

                val outFrameBmp: Bitmap = if (needsCanvasTransform) {
                    renderCanvasTransform(swappedDecBmp, finalOutBmp, options, lastKnownKps, progressT)
                    if (options.splitScreenBeforeAfter) {
                        val origOut = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                        renderCanvasTransform(decBmp, origOut, options, lastKnownKps, progressT)
                        val c = Canvas(finalOutBmp)
                        val halfX = outW / 2
                        c.drawBitmap(origOut, Rect(0, 0, halfX, outH), Rect(0, 0, halfX, outH), null)
                        c.drawLine(halfX.toFloat(), 0f, halfX.toFloat(), outH.toFloat(),
                            Paint().apply { color = Color.rgb(0, 229, 195); strokeWidth = 4f })
                        origOut.recycle()
                    }
                    drawCaptionAndWatermark(finalOutBmp, options)
                    finalOutBmp
                } else {
                    swappedDecBmp
                }

                val te0 = System.nanoTime()
                // Compute PTS with Speed / Speed Ramp
                val effSpd = when (options.speedRampCurve) {
                    "ease_in_out" -> options.speed * (0.65f + 0.7f * sin(progressT * PI).toFloat())
                    "pulse" -> options.speed * (0.75f + 0.5f * abs(sin(progressT * PI * 2.0)).toFloat())
                    else -> options.speed
                }.coerceIn(0.4f, 2.5f)
                val stepUs = (1_000_000L / targetFps.coerceAtLeast(1f) / effSpd).toLong().coerceAtLeast(16_666L)
                val relPtsUs = if (cutSegmentsUs.isNotEmpty()) {
                    lastEncodedPtsUs + stepUs
                } else {
                    (max(0L, rawPtsUs - firstKeptRawPtsUs) / effSpd).toLong()
                }
                val ptsUs = max(relPtsUs, lastEncodedPtsUs + 16_666L)
                lastEncodedPtsUs = ptsUs

                if (isRevOrBoomerang) {
                    if (revFramesDir != null && revFrameFiles != null && revFrameFiles.size < 200) {
                        val rf = File(revFramesDir, "f_${revFrameFiles.size}.jpg")
                        FileOutputStream(rf).use { outFrameBmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                        revFrameFiles.add(rf)
                    }
                } else if (isGifExport) {
                    if (gifFrames != null && gifFrames.size < 160) {
                        gifFrames.add(outFrameBmp.copy(Bitmap.Config.ARGB_8888, false))
                    }
                } else {
                    eglSurface?.drawBitmap(outFrameBmp, ptsUs, options.vhsRetro, options.halation, options.glitchFx)
                    drainEncoder(false)

                    // Optional Freeze-Frame Hold
                    if (!freezeInjected && options.freezeHoldMs > 200L && options.freezeAtMs >= 0L &&
                        (rawPtsUs / 1000L) >= options.freezeAtMs
                    ) {
                        freezeInjected = true
                        val holdFrames = ((options.freezeHoldMs / 1000.0) * targetFps).roundToInt().coerceIn(2, 120)
                        for (hf in 0 until holdFrames) {
                            lastEncodedPtsUs += stepUs
                            eglSurface?.drawBitmap(outFrameBmp, lastEncodedPtsUs, options.vhsRetro, options.halation, options.glitchFx)
                            drainEncoder(false)
                        }
                    }
                }
                encodeMs = (System.nanoTime() - te0) / 1_000_000.0

                if (processedFrames == 0 || processedFrames % 12 == 0) {
                    Canvas(thumbSnapBmp).drawBitmap(outFrameBmp, null, Rect(0, 0, outW, outH), null)
                    lastGoodPreviewBmp = thumbSnapBmp
                }

                processedFrames++
                val nowNs = System.nanoTime()
                val frameMs = (nowNs - tFrame0) / 1_000_000.0
                val elapsedMs = (nowNs - tPipelineStart) / 1_000_000.0
                val avgMs = elapsedMs / processedFrames
                // Per-frame average is wall time per frame, but Min/Max come from frameMs.
                // When frameMs excludes some of the pipeline - or when frames overlap - the
                // average can fall below the reported minimum, which is what the Video tab
                // was showing (avg 1367 against min 2037). Averaging the measured frame
                // times keeps min <= avg <= max true by construction.
                totalFrameMs += frameMs
                val avgFrameMs = totalFrameMs / processedFrames
                val remainingFrames = (estimatedTotalFrames - processedFrames).coerceAtLeast(0)
                val etaSec = (remainingFrames * avgMs) / 1000.0
                val prog = (processedFrames.toDouble() / estimatedTotalFrames.toDouble()).coerceIn(0.0, 0.99)

                if (processedFrames % 15 == 0) {
                    SwapForegroundService.updateProgress(
                        context, "TurboSwap Rendering",
                        "Frame $processedFrames/$estimatedTotalFrames · ETA ${etaSec.roundToInt()}s",
                        (prog * 100).roundToInt()
                    )
                }

                // Non-blocking Side-by-Side Live Preview ring (strictly gated by livePreviewEnabled).
                // Build 114: the whole publish lives in SbsPreviewWriter, which adds a frame's
                // path to the ring only after its bytes are on disk. The old code published the
                // path first and wrote afterwards, so consumers found the file missing and kept
                // showing the previous picture - the "frozen preview" report.
                if (livePreviewEnabled && (processedFrames == 1 || processedFrames % 4 == 0)) {
                    sbs.publish(decBmp, outFrameBmp, sbsDir, this)
                } else if (!livePreviewEnabled) {
                    sbs.clear()
                }

                // Limit running-state UI work, but never throttle terminal events.
                // Include the latest preview ring even if it changed on an earlier frame.
                if (progressThrottle.shouldEmit(nowNs)) {
                    emitEvent(
                        buildMap {
                            put("status", "running")
                            put("frame", processedFrames)
                            put("totalFrames", estimatedTotalFrames)
                            put("progress", prog)
                            put("lastFrameMs", frameMs)
                            put("avgMs", avgFrameMs)
                            put("fps", if (avgMs > 0.5) 1000.0 / avgMs else 0.0)
                            put("etaSeconds", etaSec)
                            put("detectMs", detectMs)
                            put("swapMs", swapMs)
                            put("encodeMs", encodeMs)
                            put("logic", logicTag)
                            put("keyframeRatio", if (processedFrames > 0) (keyframeCount * 100.0 / processedFrames) else 0.0)
                            put("baseMatchPct", lastBaseSimPct?.toDouble())
                            put("swapMatchPct", lastSwapSimPct?.toDouble())
                            val snapshotPaths = if (livePreviewEnabled) sbs.snapshot() else emptyList()
                            if (snapshotPaths.isNotEmpty()) {
                                val paths = snapshotPaths
                                put("sbsPaths", paths)
                                put("sbsCount", paths.size)
                                put("previewPath", paths.last())
                                // The same frame as two halves, so a preview can give each pane
                                // half the width and show each picture at full size. Derived from
                                // the mosaic path, which is only published once it is on disk.
                                val panes = paths.last().let { listOf(panePath(it, "a"), panePath(it, "b")) }
                                if (panes.all { File(it).exists() }) put("sbsPanes", panes)
                            }
                        }
                    )
                }
            }

            // Flush Reverse / Boomerang, Multi-Clip Stitcher, and finish encoder
            if (!cancelRequested && isActive) {
                if (isRevOrBoomerang && revFrameFiles != null && revFrameFiles.isNotEmpty()) {
                    val ordered = if (options.playbackMode == "boomerang") {
                        val revTail = if (revFrameFiles.size > 2) revFrameFiles.subList(1, revFrameFiles.size - 1).asReversed() else emptyList()
                        revFrameFiles + revTail
                    } else {
                        revFrameFiles.asReversed()
                    }
                    val revStepUs = (1_000_000L / (targetFps.coerceAtLeast(1f) * options.speed.coerceIn(0.4f, 2.5f))).toLong().coerceAtLeast(16_666L)
                    var revPts = 0L
                    for ((idx, rf) in ordered.withIndex()) {
                        if (cancelRequested || !isActive) break
                        val bmp = BitmapFactory.decodeFile(rf.absolutePath) ?: continue
                        if (isGifExport) {
                            if (gifFrames != null && gifFrames.size < 160) gifFrames.add(bmp) else bmp.recycle()
                        } else {
                            eglSurface?.drawBitmap(bmp, revPts, options.vhsRetro, options.halation, options.glitchFx)
                            drainEncoder(false)
                            bmp.recycle()
                            lastEncodedPtsUs = revPts
                            revPts += revStepUs
                        }
                        if (idx % 6 == 0) {
                            emitEvent(mapOf(
                                "status" to "running",
                                "frame" to (idx + 1),
                                "totalFrames" to ordered.size,
                                "progress" to (0.5 + 0.5 * ((idx + 1).toDouble() / ordered.size.coerceAtLeast(1))).coerceIn(0.0, 0.99),
                                "logic" to if (options.playbackMode == "boomerang") "Boomerang Flush" else "Reverse Flush"
                            ))
                        }
                    }
                    processedFrames = ordered.size
                }

                if (!isRevOrBoomerang && !isGifExport && extraClips.isNotEmpty() && !options.previewSnippet2s) {
                    val stitchStepUs = (1_000_000L / (targetFps.coerceAtLeast(1f) * options.speed.coerceIn(0.4f, 2.5f))).toLong().coerceAtLeast(16_666L)
                    val totalClipSteps = extraClips.sumOf { c -> ((c.durationMs / 1000.0) * targetFps).roundToInt().coerceIn(1, 360) }
                    var stitchedCount = 0
                    for (clip in extraClips) {
                        if (cancelRequested || !isActive) break
                        val mmrClip = MediaMetadataRetriever()
                        try {
                            mmrClip.setDataSource(context, clip.uri)
                            val clipDurUs = clip.durationMs * 1000L
                            val frameStepSrcUs = (1_000_000L / targetFps.coerceAtLeast(1f)).toLong().coerceAtLeast(16_666L)
                            var tUs = 0L
                            var clipFrames = 0
                            while (tUs < clipDurUs && clipFrames < 360 && !cancelRequested && isActive) {
                                val rawClipBmp = mmrClip.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                if (rawClipBmp != null) {
                                    val scaledClip = if (rawClipBmp.width != decW || rawClipBmp.height != decH) {
                                        Bitmap.createScaledBitmap(rawClipBmp, decW, decH, true).also { rawClipBmp.recycle() }
                                    } else rawClipBmp
                                    var outClipBmp = scaledClip
                                    if (!options.editorOnlyNoSwap) {
                                        if (useNeural) {
                                            val kps5 = HybridLandmarkBridge.detectVideoFastRoi(scaledClip, null)
                                                ?: HybridLandmarkBridge.detectAnchors(scaledClip, 0).kps5
                                            if (kps5 != null) {
                                                val patch = NeuralFaceEngine.runSwapPatchWithRawEmbedding(
                                                    scaledClip, kps5, null, options.identityBlend,
                                                    options.keepOcclusion, false, effSwapper, effMasker
                                                )
                                                if (patch != null) {
                                                    val bRes = NativeEngine.nativeBlendNeuralPatchEx(
                                                        scaledClip, swapOutBmp, patch.patchRgbNchw, patch.patchMask, patch.occKeepMask,
                                                        patch.patchSize, patch.mats12, options.skinMatch, options.relight, 1.0f,
                                                        options.feather, if (options.keepOcclusion) 0.88f else 0.25f, 0.18f,
                                                        options.antiMosaic, options.maskExpand, options.fast4TapShader, 0
                                                    )
                                                    if (bRes[0] > 0.5f) outClipBmp = swapOutBmp
                                                }
                                            }
                                        } else {
                                            val lmRes = HybridLandmarkBridge.detectAnchors(scaledClip, 0)
                                            if (lmRes.confidence > 0.25f) {
                                                val prep = NativeEngine.nativePrepareTarget(scaledClip, lmRes.packed103x3, 0.85f, false, null, null, 0f)
                                                if (prep[0] > 0.5f) {
                                                    val gen = NativeEngine.nativeGenerate(scaledClip, swapOutBmp, options.skinMatch, options.relight, 1.0f, options.feather, 0.82f)
                                                    if (gen[0] > 0.5f) outClipBmp = swapOutBmp
                                                }
                                            }
                                        }
                                    }
                                    if (hasProGrade) {
                                        NativeEngine.nativeApplyProGrade(outClipBmp, options.gradeParams24, null, 0.25f, processedFrames)
                                    }
                                    val clipFinal = if (needsCanvasTransform) {
                                        renderCanvasTransform(outClipBmp, finalOutBmp, options, null, 0.5f)
                                        drawCaptionAndWatermark(finalOutBmp, options)
                                        finalOutBmp
                                    } else outClipBmp
                                    lastEncodedPtsUs += stitchStepUs
                                    eglSurface?.drawBitmap(clipFinal, lastEncodedPtsUs, options.vhsRetro, options.halation, options.glitchFx)
                                    drainEncoder(false)
                                    scaledClip.recycle()
                                    processedFrames++
                                    stitchedCount++
                                    clipFrames++
                                    if (stitchedCount % 4 == 0) {
                                        emitEvent(mapOf(
                                            "status" to "running",
                                            "frame" to processedFrames,
                                            "totalFrames" to (estimatedTotalFrames + totalClipSteps),
                                            "progress" to (0.85 + 0.14 * (stitchedCount.toDouble() / totalClipSteps.coerceAtLeast(1))).coerceIn(0.0, 0.99),
                                            "logic" to "Multi-Clip Stitch"
                                        ))
                                    }
                                }
                                tUs += frameStepSrcUs
                            }
                        } catch (_: Throwable) {
                        } finally {
                            try { mmrClip.release() } catch (_: Throwable) {}
                        }
                    }
                }
            }

            fun buildVideoMetaMap(kindStr: String, savedDur: Long, totalS: Double, avgM: Double): Map<String, Any?> {
                val resolvedSwp = if (options.editorOnlyNoSwap) "none" else if (useNeural) (NeuralFaceEngine.resolveSwapperId(effSwapper) ?: "geometric_3d") else "geometric_3d"
                val resolvedMsk = if (!options.editorOnlyNoSwap && options.keepOcclusion && NeuralFaceEngine.hasMasker) (NeuralFaceEngine.resolveMaskerId(effMasker) ?: "none") else "none"
                val resolvedRst = if (!options.editorOnlyNoSwap && options.hdRestore256 && NeuralFaceEngine.hasRestorer) (NeuralFaceEngine.resolveRestorerId(effRestorer) ?: "none") else "none"
                return mapOf(
                    "kind" to kindStr,
                    "models" to mapOf(
                        "swapper" to resolvedSwp,
                        "masker" to resolvedMsk,
                        "restorer" to resolvedRst,
                        "embedder" to if (options.editorOnlyNoSwap) "none" else "arcface",
                        "executionMode" to NeuralFaceEngine.executionModeLabel
                    ),
                    "videoSettings" to mapOf(
                        "editorOnlyNoSwap" to options.editorOnlyNoSwap,
                        "maxResolution" to options.maxResolution,
                        "fpsCap" to options.fpsCap,
                        "keyframeInterval" to options.keyframeInterval,
                        "codec" to actualCodecUsed,
                        "bitrateMbps" to settings.videoBitrateMbps,
                        "speed" to options.speed.toDouble(),
                        "speedRampCurve" to options.speedRampCurve,
                        "dualFaceMode" to options.dualFaceMode,
                        "faceLockHits" to faceLockHits,
                        "faceLockMisses" to faceLockMisses,
                        "morphCurve" to options.morphCurve,
                        "trimStartMs" to trimStartMs,
                        "trimEndMs" to trimEndMs,
                        "freezeHoldMs" to options.freezeHoldMs
                    ),
                    "tuning" to mapOf(
                        "identityBlend" to options.identityBlend.toDouble(),
                        "skinMatch" to options.skinMatch.toDouble(),
                        "relight" to options.relight.toDouble(),
                        "feather" to options.feather.toDouble(),
                        "antiMosaic" to options.antiMosaic.toDouble(),
                        "maskExpand" to options.maskExpand.toDouble()
                    ),
                    "toggles" to mapOf(
                        "keepOcclusion" to options.keepOcclusion,
                        "hdRestore256" to options.hdRestore256,
                        "temporalOccReuse" to options.temporalOccReuse,
                        "fast4TapShader" to options.fast4TapShader,
                        "identityReLock" to options.identityReLock,
                        "keepPartialOnCancel" to options.keepPartialOnCancel
                    ),
                    "audio" to mapOf(
                        "origVol" to options.audioMix.originalVolume.toDouble(),
                        "hasBgm" to (options.audioMix.bgmUri != null),
                        "bgmVol" to options.audioMix.bgmVolume.toDouble(),
                        "autoDucking" to options.audioMix.autoDucking,
                        "eqBass" to options.audioMix.eqBass.toDouble(),
                        "eqMid" to options.audioMix.eqMid.toDouble(),
                        "eqTreble" to options.audioMix.eqTreble.toDouble(),
                        "voiceFx" to options.audioMix.voiceFx
                    ),
                    "stats" to mapOf(
                        "width" to outW,
                        "height" to outH,
                        "frames" to processedFrames,
                        // Count successful neural patch refreshes for the single-face
                        // path, not model attempts or a quality score.
                        "neuralRefreshes" to (if (useNeural && options.dualFaceMode != "dual_2person" && options.dualFaceMode != "cross_ab") keyframeCount else null),
                        "neuralRefreshRatio" to (if (useNeural && options.dualFaceMode != "dual_2person" && options.dualFaceMode != "cross_ab" && processedFrames > 0) keyframeCount * 100.0 / processedFrames else null),
                        "durationMs" to savedDur,
                        "totalSeconds" to totalS,
                        "avgMs" to avgM,
                        "fps" to if (avgM > 0.5) 1000.0 / avgM else 0.0,
                        "onnxThreads" to settings.onnxThreads,
                        "baseMatchPct" to lastBaseSimPct?.toDouble(),
                        "swapMatchPct" to lastSwapSimPct?.toDouble()
                    )
                )
            }

            if (!isGifExport && processedFrames > 0) drainEncoder(true)

            val wasCancelled = cancelRequested || !isActive
            if (isGifExport) {
                val okGif = GifExporter.exportGif(gifFrames ?: emptyList(), targetFps.roundToInt().coerceIn(6, 15), outFile)
                gifFrames?.forEach { it.recycle() }
                lastVideoFormat = "gif"
                val totalSec = (System.nanoTime() - tPipelineStart) / 1_000_000_000.0
                val gifAvgMs = if (processedFrames > 0) (totalSec * 1000.0) / processedFrames else 0.0
                val gifDurMs = processedFrames * 83L
                if (okGif) {
                    lastOutputFile = outFile
                    val gifMeta = buildVideoMetaMap("gif", gifDurMs, totalSec, gifAvgMs)
                    val vItem = VaultManager.saveVideoToVault(
                        context, outFile, lastGoodPreviewBmp, "completed",
                        "Animated GIF (${outW}×${outH})", "${processedFrames}f · GIF", outW, outH, processedFrames, gifDurMs,
                        type = "gif", metaJson = JSONObject(gifMeta).toString()
                    )
                    lastVaultItemId = vItem?.id
                    emitEvent(mapOf(
                        "status" to "completed", "frame" to processedFrames, "totalFrames" to processedFrames,
                        "progress" to 1.0, "totalSeconds" to totalSec, "outputPath" to outFile.absolutePath,
                        "vaultId" to vItem?.id, "format" to "gif", "meta" to gifMeta,
                        "keyframeRatio" to (if (processedFrames > 0) keyframeCount * 100.0 / processedFrames else 0.0)
                    ))
                } else {
                    emitEvent(mapOf("status" to "error", "error" to "GIF export failed"))
                }
                return
            }

            val hasPlayableOutput = processedFrames >= 2 && muxerStarted
            val allowAudioMux = !isRevOrBoomerang || customAudioFile != null
            if (hasPlayableOutput && allowAudioMux && muxAudioTrack >= 0 && firstKeptRawPtsUs >= 0L) {
                if (customAudioFile == null) {
                    audioExtractor.setDataSource(context, vid.uri, null)
                    audioExtractor.selectTrack(audioTrack)
                    if (firstKeptRawPtsUs > 0L) audioExtractor.seekTo(firstKeptRawPtsUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                } else {
                    audioExtractor.selectTrack(audioTrack)
                }
                val audioBuf = ByteBuffer.allocate(256 * 1024)
                val audioInfo = MediaCodec.BufferInfo()
                while (true) {
                    val sampleSize = audioExtractor.readSampleData(audioBuf, 0)
                    if (sampleSize < 0) break
                    val pts = audioExtractor.sampleTime
                    if (customAudioFile == null) {
                        if (pts < firstKeptRawPtsUs) { audioExtractor.advance(); continue }
                        if (lastKeptRawPtsUs > firstKeptRawPtsUs && pts > lastKeptRawPtsUs + 50_000L) break
                        audioInfo.presentationTimeUs = (pts - firstKeptRawPtsUs).coerceAtLeast(0L)
                    } else {
                        audioInfo.presentationTimeUs = pts.coerceAtLeast(0L)
                    }
                    audioInfo.offset = 0
                    audioInfo.size = sampleSize
                    audioInfo.flags = audioExtractor.sampleFlags
                    muxer?.writeSampleData(muxAudioTrack, audioBuf, audioInfo)
                    audioExtractor.advance()
                }
            }

            try { eglSurface?.release() } catch (_: Throwable) {}; eglSurface = null
            try { decoder.stop(); decoder.release() } catch (_: Throwable) {}; decoder = null
            try { encoder?.stop(); encoder?.release() } catch (_: Throwable) {}; encoder = null
            try { muxer?.stop(); muxer?.release() } catch (_: Throwable) {}; muxer = null

            val totalSec = (System.nanoTime() - tPipelineStart) / 1_000_000_000.0
            val avgMs = if (processedFrames > 0) (totalSec * 1000.0) / processedFrames else 0.0
            val savedDurMs = if (lastEncodedPtsUs > 0L) (lastEncodedPtsUs / 1000L) else 0L
            lastVideoFormat = "mp4"

            if (wasCancelled) {
                if (hasPlayableOutput && options.keepPartialOnCancel && outFile.exists() && outFile.length() > 1024L) {
                    lastOutputFile = outFile
                    val partMeta = buildVideoMetaMap("video", savedDurMs, totalSec, avgMs)
                    val vItem = VaultManager.saveVideoToVault(
                        context, outFile, lastGoodPreviewBmp, "partial",
                        "Partial Video (${processedFrames}f)", "Cancelled partway", outW, outH, processedFrames, savedDurMs,
                        metaJson = JSONObject(partMeta).toString()
                    )
                    lastVaultItemId = vItem?.id
                    emitEvent(mapOf(
                        "status" to "cancelled_saved", "frame" to processedFrames, "totalFrames" to processedFrames,
                        "avgMs" to avgMs, "totalSeconds" to totalSec, "outputPath" to outFile.absolutePath,
                        "vaultId" to vItem?.id, "meta" to partMeta,
                        "keyframeRatio" to (if (processedFrames > 0) keyframeCount * 100.0 / processedFrames else 0.0)
                    ))
                } else {
                    try { outFile.delete() } catch (_: Throwable) {}
                    emitEvent(mapOf("status" to "cancelled", "frame" to processedFrames))
                }
            } else {
                lastOutputFile = outFile
                val vidMeta = buildVideoMetaMap("video", savedDurMs, totalSec, avgMs)
                val vItem = VaultManager.saveVideoToVault(
                    context, outFile, lastGoodPreviewBmp, "completed",
                    "Video (${outW}×${outH})",
                    "${if (options.editorOnlyNoSwap) "Pro Editor" else if (useNeural) "Neural k=${options.keyframeInterval}" else "Geometric 3D"} · ${processedFrames}f",
                    outW, outH, processedFrames, savedDurMs,
                    metaJson = JSONObject(vidMeta).toString()
                )
                lastVaultItemId = vItem?.id
                AppLogger.log(
                    context,
                    "VideoEngine",
                    "Completed ${processedFrames}f in ${"%.2f".format(totalSec)}s (avg ${"%.1f".format(avgMs)}ms/f, ${"%.1f".format(if (avgMs > 0.5) 1000.0 / avgMs else 0.0)} fps)"
                )
                emitEvent(mapOf(
                    "status" to "completed", "frame" to processedFrames, "totalFrames" to processedFrames,
                    "progress" to 1.0, "avgMs" to avgMs, "fps" to if (avgMs > 0.5) 1000.0 / avgMs else 0.0,
                    "keyframeRatio" to (if (processedFrames > 0) keyframeCount * 100.0 / processedFrames else 0.0),
                    "totalSeconds" to totalSec, "outputPath" to outFile.absolutePath, "vaultId" to vItem?.id,
                    "sbsPaths" to (if (livePreviewEnabled) sbs.snapshot() else emptyList()),
                    "sbsPanes" to (if (livePreviewEnabled) sbs.snapshot().lastOrNull()?.let { mosaic ->
                        listOf(panePath(mosaic, "a"), panePath(mosaic, "b")).filter { File(it).exists() }
                    } ?: emptyList<String>() else emptyList<String>()),
                    "previewPath" to (if (livePreviewEnabled) (sbs.snapshot().lastOrNull() ?: if (livePreviewFile.exists()) livePreviewFile.absolutePath else null) else null),
                    "baseMatchPct" to lastBaseSimPct?.toDouble(), "swapMatchPct" to lastSwapSimPct?.toDouble(),
                    "meta" to vidMeta
                ))
            }
        } catch (failure: VideoDecodeException) {
            decoderFailed = true
            throw failure
        } finally {
            try { cancelRequested = true } catch (_: Throwable) {}
            // Stop the producer before releasing its codec or recycling pooled frames.
            // Cleanup must still wait if the surrounding coroutine was cancelled.
            withContext(NonCancellable) {
                producerJob?.cancelAndJoin()
            }
            try { freeBmps.close() } catch (_: Throwable) {}
            try { decodedQueue.close() } catch (_: Throwable) {}
            try { eglSurface?.release() } catch (_: Throwable) {}
            try { decoder?.stop(); decoder?.release() } catch (_: Throwable) {}
            try { encoder?.stop(); encoder?.release() } catch (_: Throwable) {}
            try { muxer?.stop(); muxer?.release() } catch (_: Throwable) {}
            try { extractor.release() } catch (_: Throwable) {}
            try { audioExtractor.release() } catch (_: Throwable) {}
            try { revFramesDir?.deleteRecursively() } catch (_: Throwable) {}
            try { sbsDir.deleteRecursively() } catch (_: Throwable) {}
            try { poolBitmaps.forEach { if (!it.isRecycled) it.recycle() } } catch (_: Throwable) {}
            try { sbsWriter?.let { w -> if (!w.bitmap.isRecycled && !w.isBusy) w.bitmap.recycle() } } catch (_: Throwable) {}
            if (decoderFailed) {
                // This is an incomplete temporary output, not a saved vault item.
                try { gifFrames?.forEach { if (!it.isRecycled) it.recycle() } } catch (_: Throwable) {}
                try { outFile.delete() } catch (_: Throwable) {}
            }
        }
    }

    suspend fun saveVideoToGallery(context: Context): Map<String, Any?> = withContext(Dispatchers.IO) {
        val vidId = lastVaultItemId
        if (!vidId.isNullOrBlank()) return@withContext VaultManager.exportToAndroidGallery(context, vidId)
        val src = lastOutputFile
        if (src == null || !src.exists()) return@withContext mapOf("ok" to false, "error" to "Render a video first")
        val isGif = lastVideoFormat == "gif"
        val filename = "TurboSwap_${System.currentTimeMillis()}.${if (isGif) "gif" else "mp4"}"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, if (isGif) "image/gif" else "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, (if (isGif) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_MOVIES) + "/TurboSwap")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val coll = if (isGif) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(coll, values) ?: return@withContext mapOf("ok" to false, "error" to "MediaStore insert failed")
        try {
            resolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
            values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            mapOf("ok" to true, "filename" to filename, "bytes" to src.length())
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            mapOf("ok" to false, "error" to (t.message ?: "Export failed"))
        }
    }
}

/**
 * Owns the side-by-side live preview: one preallocated canvas, one conflated writer, one ring.
 *
 * Build 114. Two things forced this out of `runVideoSwapPipeline`:
 *
 * 1. **The bug.** The old code added a frame's file path to the ring *before* writing the bytes,
 *    in a background task. Every consumer that checked for the file found it missing and fell
 *    back to the newest entry - the same unfinished file - so the panes kept showing the previous
 *    picture. That is the "frozen preview" report. A path is now published only after a
 *    successful, non-empty write.
 * 2. **The compiler.** Inlining another try/catch made the enclosing method too large for the
 *    Kotlin backend, which failed with StackOverflowError inside "Couldn't transform method node".
 *    Moving it here keeps that method transformable.
 *
 * One write at a time is enforced by [busy]: a slow disk drops a preview frame rather than
 * queueing them, because a preview that lags the render is worse than one that skips.
 */
private class SbsPreviewWriter(outW: Int, outH: Int) {
    /**
     * Build 119. The live preview is published as **two separate images**, not one stitched one.
     *
     * Why this changed. The old writer drew "before | rendered" into a single 480 px JPEG and the
     * Video tab displayed that whole JPEG as the *after* pane of a two-pane viewer. So the screen
     * showed three pictures: the before player on the left, and on the right a picture that already
     * contained before and rendered side by side, complete with its own labels and green divider.
     * Each real picture was therefore only a quarter of the screen wide, and the "before" half of
     * the engine's composite sat directly beside a second, live before. That is the crowded,
     * squeezed preview the owner circled on a screenshot.
     *
     * Now each half is written as its own file at the panel's own aspect ratio, so a caller that
     * gives each pane half the width shows each picture at exactly the size it was rendered - no
     * duplication, nothing shrunk twice. [publish] still composes the same mosaic internally, then
     * crops it, so the per-frame cost is one extra Bitmap creation per published frame (one frame
     * in four) rather than a new canvas per pane.
     */
    // Panel geometry preserves the frame's own aspect ratio.
    //
    // The previous size was "240 wide, height = 240 * outH / outW, then clamped to 96..360". For a
    // portrait 720x1280 clip that computes 427 and clamps to 360, so a 0.5625-aspect frame was
    // drawn into a 0.667-aspect box: every live preview frame was squashed about 19% vertically,
    // which makes a face look wrong in exactly the view being used to judge the swap. The clamp
    // now sizes the PANEL to fit the budget instead of distorting the picture: whichever of the
    // two dimensions is the limit, the other follows, and the aspect ratio is never altered.
    private val panelW: Int
    private val panelH: Int
    private val width: Int
    private val height: Int

    init {
        val maxW = 240
        val maxH = 360
        val srcW = max(1, outW)
        val srcH = max(1, outH)
        // Scale the frame to fit inside (maxW x maxH), letting whichever dimension runs out first
        // decide the other. No clamp can then change one side without the other.
        val scale = minOf(maxW.toFloat() / srcW, maxH.toFloat() / srcH)
        panelW = (srcW * scale).roundToInt().coerceAtLeast(96)
        panelH = (srcH * scale).roundToInt().coerceAtLeast(96)
        width = panelW * 2
        height = panelH
    }

    /** The mosaic canvas. Kept because teardown recycles it. */
    val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val divider = Paint().apply { color = Color.rgb(0, 229, 195); strokeWidth = 2f }
    // Two scratch panels, reused so publishing a frame allocates no pixels after the first one.
    private val leftPanel: Bitmap = Bitmap.createBitmap(panelW, panelH, Bitmap.Config.ARGB_8888)
    private val rightPanel: Bitmap = Bitmap.createBitmap(panelW, panelH, Bitmap.Config.ARGB_8888)
    private val ring = ArrayList<String>(24)
    private val busy = AtomicBoolean(false)
    private var captured = 0

    val isBusy: Boolean get() = busy.get()

    /** Side-by-side mosaic paths already on disk, oldest first. Safe from the render thread. */
    fun snapshot(): List<String> = synchronized(ring) { ring.toList() }

    fun clear() {
        synchronized(ring) { ring.clear() }
    }

    fun publish(left: Bitmap, right: Bitmap, dir: File, scope: CoroutineScope) {
        if (!busy.compareAndSet(false, true)) return
        // Compose and cut SYNCHRONOUSLY, on the render thread, before any suspension point.
        //
        // This ordering is not incidental. `left` and `right` are pooled bitmaps owned by the
        // render loop and recycled once the loop moves on, so drawing them inside the IO
        // coroutine below would race the pool and could copy a frame that is already being
        // reused - wrong pixels, or an "recycled bitmap" crash. Only the JPEG encoding, which
        // reads the private panels below, is deferred.
        //
        // Both panels are cut from one canvas so they are the same frame by construction; two
        // independent draws could otherwise land on different frames and disagree about time.
        try {
            canvas.drawBitmap(left, null, Rect(0, 0, panelW, height), paint)
            canvas.drawBitmap(right, null, Rect(panelW, 0, width, height), paint)
            canvas.drawLine(panelW.toFloat(), 0f, panelW.toFloat(), height.toFloat(), divider)
            Canvas(leftPanel).drawBitmap(bitmap, Rect(0, 0, panelW, height), Rect(0, 0, panelW, panelH), null)
            Canvas(rightPanel).drawBitmap(bitmap, Rect(panelW, 0, width, height), Rect(0, 0, panelW, panelH), null)
        } catch (_: Throwable) {
            busy.set(false)
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                dir.mkdirs()
                val index = captured++
                val stem = "f_${index.toString().padStart(5, '0')}"
                val mosaicFile = File(dir, "$stem.jpg")
                val leftFile = File(dir, "$stem" + "_a.jpg")
                val rightFile = File(dir, "$stem" + "_b.jpg")
                val wroteMosaic = write(mosaicFile, bitmap)
                val wroteLeft = write(leftFile, leftPanel)
                val wroteRight = write(rightFile, rightPanel)
                if (wroteMosaic) {
                    synchronized(ring) {
                        while (ring.size >= 24) {
                            val evicted = ring.removeAt(0)
                            // The mosaic AND its two halves. Deleting only the mosaic left a
                            // full render's worth of _a/_b files behind in the cache directory.
                            try { File(evicted).delete() } catch (_: Throwable) {}
                            try { File(panePath(evicted, "a")).delete() } catch (_: Throwable) {}
                            try { File(panePath(evicted, "b")).delete() } catch (_: Throwable) {}
                        }
                        ring.add(mosaicFile.absolutePath)
                    }
                }
                // A pane pair is only offered when both halves really exist; a caller that finds
                // one half missing falls back to the mosaic instead of showing half a comparison.
                if (!wroteLeft || !wroteRight) {
                    try { leftFile.delete() } catch (_: Throwable) {}
                    try { rightFile.delete() } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {
            } finally {
                busy.set(false)
            }
        }
    }

    /** True only for a successful, non-empty write. */
    private fun write(file: File, source: Bitmap): Boolean {
        val ok = try {
            FileOutputStream(file).use { out -> source.compress(Bitmap.CompressFormat.JPEG, 72, out) }
        } catch (_: Throwable) {
            false
        }
        return ok && file.length() > 0L
    }
}

/**
 * Build 119. `f_00042.jpg` -> `f_00042_a.jpg` / `f_00042_b.jpg`.
 *
 * The live preview writer now publishes the same frame three ways: the stitched mosaic (what a
 * single-pane caller still wants) and the two halves. Deriving the half paths from the mosaic
 * path keeps one naming rule in one place, so a file can never be written under one name and
 * looked for under another.
 */
private fun panePath(mosaicPath: String, half: String): String {
    val suffix = ".jpg"
    val base = if (mosaicPath.endsWith(suffix)) mosaicPath.dropLast(suffix.length) else mosaicPath
    return base + "_" + half + suffix
}
