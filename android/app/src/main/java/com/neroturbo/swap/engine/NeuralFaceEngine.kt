package com.neroturbo.swap.engine

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import ai.onnxruntime.providers.NNAPIFlags
import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import java.util.EnumSet
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class NeuralSwapPatch(
    val patchRgbNchw: ByteBuffer,
    val patchMask: ByteBuffer,
    val occKeepMask: ByteBuffer?,
    val patchSize: Int,
    val mats12: FloatArray,
    val swapperId: String,
    val swapMs: Float,
    val maskMs: Float
)

object NeuralFaceEngine {

    private val lock = Any()
    private var env: OrtEnvironment? = null

    private var arcSession: OrtSession? = null
    private var crossHifiSession: OrtSession? = null
    private var hifiSession: OrtSession? = null
    private var hyperSession: OrtSession? = null
    private var crossSimSession: OrtSession? = null
    private var simSession: OrtSession? = null

    private var bisenet18Session: OrtSession? = null
    private var bisenet34Session: OrtSession? = null
    private var xsegSession: OrtSession? = null

    private var gpen256Session: OrtSession? = null
    private var gpen512Session: OrtSession? = null
    private var gfpganSession: OrtSession? = null
    private var spanSession: OrtSession? = null

    private val loadedPaths = mutableMapOf<String, String>()
    private var lastThreadCount = -1
    private var lastAccelMode = ""
    private var lastUseOrtCache = true

    private var cachedSourceKey: Long = 0L
    private var cachedRawNormEmb: FloatArray? = null
    private var cachedHifiEmb: FloatArray? = null
    private var cachedSimEmb: FloatArray? = null

    private var cachedOccKey: Long = 0L
    private var cachedOccMask256: FloatArray? = null
    private var hasValidOccBuf = false

    var executionModeLabel: String = "ARM64 NEON"
        private set

    @Volatile
    var lastArcFaceMs: Float = 0f
        private set

    // Reusable direct buffers (zero per-swap GC)
    private val arcInputBuf: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(3 * 112 * 112 * 4).order(ByteOrder.nativeOrder())
    }
    private val swapTargetBuf256: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(3 * 256 * 256 * 4).order(ByteOrder.nativeOrder())
    }
    private val swapOutPatchBuf256: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(3 * 256 * 256 * 4).order(ByteOrder.nativeOrder())
    }
    private val swapOutMaskBuf256: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(256 * 256 * 4).order(ByteOrder.nativeOrder())
    }
    private val bisenetInputBuf512: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(3 * 512 * 512 * 4).order(ByteOrder.nativeOrder())
    }
    private val xsegInputBuf256: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(3 * 256 * 256 * 4).order(ByteOrder.nativeOrder())
    }
    private val occMask256Buf: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(256 * 256 * 4).order(ByteOrder.nativeOrder())
    }
    private val restoreIn256Buf: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(3 * 256 * 256 * 4).order(ByteOrder.nativeOrder())
    }
    private val restoreOut256Buf: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(3 * 256 * 256 * 4).order(ByteOrder.nativeOrder())
    }
    private val restoreIn512Buf: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(3 * 512 * 512 * 4).order(ByteOrder.nativeOrder())
    }
    private val restoreOut512Buf: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(3 * 512 * 512 * 4).order(ByteOrder.nativeOrder())
    }

    val hasHifi: Boolean
        get() = arcSession != null && crossHifiSession != null && hifiSession != null

    val hasHyper: Boolean
        get() = arcSession != null && hyperSession != null

    val hasSim: Boolean
        get() = arcSession != null && crossSimSession != null && simSession != null

    val isReady: Boolean
        get() = hasHifi || hasHyper || hasSim

    val hasMasker: Boolean
        get() = xsegSession != null || bisenet34Session != null || bisenet18Session != null

    val hasRestorer: Boolean
        get() = gfpganSession != null || gpen512Session != null || gpen256Session != null

    val hasUpscaler: Boolean
        get() = spanSession != null

    fun init(context: Context): Boolean = synchronized(lock) {
        val ortEnv = OrtEnvironment.getEnvironment()
        env = ortEnv

        val settings = AppSettings.load(context)
        val threads = settings.onnxThreads.coerceIn(2, Runtime.getRuntime().availableProcessors().coerceIn(2, 6))
        val accelMode = settings.acceleratorMode
        val useOrtCache = settings.useOrtCache
        val threadsChanged = (lastThreadCount != -1 && (lastThreadCount != threads || lastAccelMode != accelMode || lastUseOrtCache != useOrtCache))
        lastThreadCount = threads
        lastAccelMode = accelMode
        lastUseOrtCache = useOrtCache

        try {
            NativeEngine.nativePinBigCores(settings.pinBigCores)
        } catch (_: Throwable) {}

        val ortCacheDir = File(context.filesDir, "ort_cache").apply { mkdirs() }

        fun buildBaseOpts(numThreads: Int): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(numThreads)
            setInterOpNumThreads(1)
            if (useOrtCache) {
                try {
                    val cacheFile = File(ortCacheDir, "${accelMode}_${numThreads}.ort")
                    // Will be overridden per-slot below if needed
                    cacheFile.parentFile?.mkdirs()
                } catch (_: Throwable) {}
            }
            try {
                addConfigEntry("session.intra_op.allow_spinning", "1")
            } catch (_: Throwable) {}
        }

        fun openSession(slotId: String, file: File, numThreads: Int): OrtSession {
            val slotCache = File(ortCacheDir, "${slotId}_${file.length()}_$accelMode.ort")
            fun makeOpts(mode: String): OrtSession.SessionOptions = buildBaseOpts(numThreads).apply {
                if (useOrtCache) {
                    try {
                        setOptimizedModelFilePath(slotCache.absolutePath)
                    } catch (_: Throwable) {}
                }
                when (mode) {
                    "nnapi_fp16" -> addNnapi(EnumSet.of(NNAPIFlags.USE_FP16))
                    "nnapi" -> addNnapi()
                    "xnnpack" -> addXnnpack(mapOf("intra_op_num_threads" to numThreads.toString()))
                }
            }

            val order = when (accelMode) {
                "nnapi" -> listOf("nnapi_fp16", "nnapi", "xnnpack", "neon")
                "neon" -> listOf("neon")
                else -> listOf("xnnpack", "neon")
            }
            var lastErr: Throwable? = null
            for (tier in order) {
                var opts: OrtSession.SessionOptions? = null
                try {
                    opts = makeOpts(tier)
                    val sess = ortEnv.createSession(file.absolutePath, opts)
                    executionModeLabel = when (tier) {
                        "nnapi_fp16" -> "NNAPI FP16 + ARM64 ($numThreads threads)"
                        "nnapi" -> "NNAPI + ARM64 ($numThreads threads)"
                        "xnnpack" -> "XNNPACK + ARM64 ($numThreads threads)"
                        else -> "ARM64 NEON ($numThreads threads)"
                    }
                    AppLogger.log(context, "ORT", "Loaded $slotId via $executionModeLabel")
                    return sess
                } catch (t: Throwable) {
                    lastErr = t
                    AppLogger.log(context, "ORT", "$slotId tier=$tier failed: ${t.message}")
                    try { opts?.close() } catch (_: Throwable) {}
                }
            }
            throw (lastErr ?: RuntimeException("Failed to open $slotId"))
        }

        fun syncSlot(slotId: String, current: OrtSession?, nThreads: Int): OrtSession? {
            val file = ModelHubManager.resolveInstalledFile(context, slotId)
            val newPath = file?.absolutePath
            val oldPath = loadedPaths[slotId]
            if (!threadsChanged && newPath == oldPath && current != null) return current
            try { current?.close() } catch (_: Throwable) {}
            if (file == null) {
                loadedPaths.remove(slotId)
                return null
            }
            val session = try {
                openSession(slotId, file, nThreads)
            } catch (_: Throwable) {
                return null
            }
            loadedPaths[slotId] = file.absolutePath
            return session
        }

        arcSession = syncSlot("arcface", arcSession, threads)
        crossHifiSession = syncSlot("crossface", crossHifiSession, 2)
        hifiSession = syncSlot("hififace", hifiSession, threads)
        hyperSession = syncSlot("hyperswap_1a", hyperSession, threads)
        crossSimSession = syncSlot("crossface_simswap", crossSimSession, 2)
        simSession = syncSlot("simswap_256", simSession, threads)

        bisenet18Session = syncSlot("bisenet", bisenet18Session, threads)
        bisenet34Session = syncSlot("bisenet_r34", bisenet34Session, threads)
        xsegSession = syncSlot("xseg_1", xsegSession, threads)

        gpen256Session = syncSlot("gpen", gpen256Session, threads)
        gpen512Session = syncSlot("gpen_512", gpen512Session, threads)
        gfpganSession = syncSlot("gfpgan_14", gfpganSession, threads)
        spanSession = syncSlot("span_x4", spanSession, threads)

        cachedSourceKey = 0L
        cachedRawNormEmb = null
        cachedHifiEmb = null
        cachedSimEmb = null
        cachedOccKey = 0L
        cachedOccMask256 = null
        return isReady
    }

    fun reloadIfNeeded(context: Context) {
        try {
            init(context)
        } catch (_: Throwable) {
        }
    }

    fun activeCapabilities(): Map<String, Any> = mapOf(
        "ready" to isReady,
        "hasHifi" to hasHifi,
        "hasHyper" to hasHyper,
        "hasSim" to hasSim,
        "hasMasker" to hasMasker,
        "hasBiSeNet" to (bisenet18Session != null || bisenet34Session != null),
        "hasXSeg" to (xsegSession != null),
        "hasRestorer" to hasRestorer,
        "hasGpen" to (gpen256Session != null || gpen512Session != null),
        "hasGfpgan" to (gfpganSession != null),
        "hasUpscaler" to hasUpscaler,
        "executionMode" to executionModeLabel
    )

    fun templateTypeForSwapper(swapperId: String): Int = when (swapperId) {
        "hyperswap_1a" -> 2
        "simswap_256" -> 4
        else -> 1
    }

    // --- IEEE-754 FP16 helpers for FP16 ONNX models (e.g. hyperswap_1a_256) ---
    private fun floatToHalf(f: Float): Short {
        val bits = java.lang.Float.floatToIntBits(f)
        val sign = (bits ushr 16) and 0x8000
        var valBits = (bits and 0x7fffffff) + 0x1000
        if (valBits >= 0x47800000) {
            return if ((bits and 0x7fffffff) >= 0x47800000) {
                (sign or 0x7c00).toShort()
            } else {
                (sign or 0x7bff).toShort()
            }
        }
        if (valBits >= 0x38800000) {
            return (sign or ((valBits - 0x38000000) ushr 13)).toShort()
        }
        if (valBits < 0x33000000) return sign.toShort()
        valBits = (bits and 0x7fffffff) ushr 23
        return (sign or ((((bits and 0x7fffff) or 0x800000) + (0x800000 ushr (valBits - 102))) ushr (126 - valBits))).toShort()
    }

    private fun halfToFloat(h: Short): Float {
        val bits = h.toInt() and 0xffff
        var mant = bits and 0x03ff
        var exp = bits and 0x7c00
        if (exp == 0x7c00) {
            exp = 0x3fc00
        } else if (exp != 0) {
            exp += 0x1c000
            if (mant == 0 && exp > 0x1c400) {
                return java.lang.Float.intBitsToFloat(((bits and 0x8000) shl 16) or (exp shl 13) or 0x3ff)
            }
        } else if (mant != 0) {
            exp = 0x1c400
            do {
                mant = mant shl 1
                exp -= 0x400
            } while ((mant and 0x400) == 0)
            mant = mant and 0x3ff
        }
        return java.lang.Float.intBitsToFloat(((bits and 0x8000) shl 16) or ((exp or mant) shl 13))
    }

    private fun isInputFloat16(session: OrtSession, inputName: String): Boolean {
        val info = session.inputInfo[inputName]?.info as? TensorInfo ?: return false
        return info.type == OnnxJavaType.FLOAT16
    }

    private fun createFloatOrFp16Tensor(
        ortEnv: OrtEnvironment,
        session: OrtSession,
        inputName: String,
        srcFloats: FloatBuffer,
        shape: LongArray
    ): OnnxTensor {
        val count = shape.fold(1L) { a, b -> a * b }.toInt()
        if (!isInputFloat16(session, inputName)) {
            srcFloats.rewind()
            return OnnxTensor.createTensor(ortEnv, srcFloats, shape)
        }
        val sb = ByteBuffer.allocateDirect(count * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
        srcFloats.rewind()
        for (i in 0 until count) {
            sb.put(floatToHalf(srcFloats.get()))
        }
        sb.rewind()
        return OnnxTensor.createTensor(ortEnv, sb, shape, OnnxJavaType.FLOAT16)
    }

    private fun readTensorAsFloats(tensor: OnnxTensor, dst: FloatArray, count: Int) {
        val info = tensor.info
        if (info.type == OnnxJavaType.FLOAT16) {
            val sb = tensor.shortBuffer
            for (i in 0 until count) {
                dst[i] = halfToFloat(sb.get())
            }
        } else {
            tensor.floatBuffer.get(dst, 0, count)
        }
    }

    private fun readTensorToDirectBuffer(tensor: OnnxTensor, dst: ByteBuffer, count: Int) {
        dst.clear()
        val fb = dst.asFloatBuffer()
        val info = tensor.info
        if (info.type == OnnxJavaType.FLOAT16) {
            val sb = tensor.shortBuffer
            for (i in 0 until count) {
                fb.put(halfToFloat(sb.get()))
            }
        } else {
            fb.put(tensor.floatBuffer)
        }
        dst.rewind()
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var sq = 0.0
        for (v in vec) sq += v * v
        val inv = if (sq > 1e-12) (1.0 / sqrt(sq)).toFloat() else 1.0f
        return FloatArray(vec.size) { i -> vec[i] * inv }
    }

    private fun extractRawArcFaceLocked(ortEnv: OrtEnvironment, arc: OrtSession, bmp: Bitmap, kps5: FloatArray): FloatArray? {
        arcInputBuf.clear()
        if (!NativeEngine.nativeWarpAlignedFace(bmp, kps5, 112, 0, arcInputBuf, null)) {
            return null
        }
        arcInputBuf.rewind()
        val inputName = arc.inputNames.firstOrNull() ?: "input.1"
        val tensor = createFloatOrFp16Tensor(ortEnv, arc, inputName, arcInputBuf.asFloatBuffer(), longArrayOf(1, 3, 112, 112))
        return tensor.use { t ->
            arc.run(mapOf(inputName to t)).use { res ->
                val outTensor = res[0] as OnnxTensor
                FloatArray(512).also { readTensorAsFloats(outTensor, it, 512) }
            }
        }
    }

    private fun convertAndNormalizeLocked(ortEnv: OrtEnvironment, cross: OrtSession, rawEmb: FloatArray): FloatArray {
        val inputName = cross.inputNames.firstOrNull() ?: "input"
        val convTensor = createFloatOrFp16Tensor(ortEnv, cross, inputName, FloatBuffer.wrap(rawEmb), longArrayOf(1, 512))
        val converted = convTensor.use { t ->
            cross.run(mapOf(inputName to t)).use { res ->
                val outTensor = res[0] as OnnxTensor
                FloatArray(512).also { readTensorAsFloats(outTensor, it, 512) }
            }
        }
        return l2Normalize(converted)
    }

    fun prepareMultiSourceEmbedding(
        frontalSources: List<Pair<Bitmap, FloatArray>>,
        sideSources: List<Pair<Bitmap, FloatArray>>
    ): Boolean = synchronized(lock) {
        val ortEnv = env ?: return false
        val arc = arcSession ?: return false
        if (frontalSources.isEmpty()) return false

        var key = 17L
        for ((bmp, kps) in frontalSources) {
            key = key * 31L + System.identityHashCode(bmp).toLong()
            key = key * 31L + kps.contentHashCode().toLong()
        }
        for ((bmp, kps) in sideSources) {
            key = key * 31L + System.identityHashCode(bmp).toLong() + 7L
            key = key * 31L + kps.contentHashCode().toLong()
        }
        if (key == cachedSourceKey && cachedRawNormEmb != null) {
            return true
        }

        val t0 = System.nanoTime()
        val accum = FloatArray(512)
        var totalWeight = 0f

        for ((bmp, kps) in frontalSources) {
            val emb = extractRawArcFaceLocked(ortEnv, arc, bmp, kps) ?: continue
            val norm = l2Normalize(emb)
            for (i in 0 until 512) accum[i] += norm[i] * 1.0f
            totalWeight += 1.0f
        }
        if (totalWeight <= 0f) return false

        for ((bmp, kps) in sideSources) {
            val emb = extractRawArcFaceLocked(ortEnv, arc, bmp, kps) ?: continue
            val norm = l2Normalize(emb)
            val w = 0.38f / sideSources.size.coerceAtLeast(1)
            for (i in 0 until 512) accum[i] += norm[i] * w
            totalWeight += w
        }

        val rawAvg = FloatArray(512) { i -> accum[i] / totalWeight }
        val rawNorm = l2Normalize(rawAvg)

        cachedRawNormEmb = rawNorm
        cachedHifiEmb = crossHifiSession?.let { convertAndNormalizeLocked(ortEnv, it, rawNorm) }
        cachedSimEmb = crossSimSession?.let { convertAndNormalizeLocked(ortEnv, it, rawNorm) }
        cachedSourceKey = key
        lastArcFaceMs = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()
        return true
    }

    fun getRawEmbeddingCopy(): FloatArray? = synchronized(lock) {
        cachedRawNormEmb?.copyOf()
    }

    fun prepareEmbeddingDirectly(rawNorm512: FloatArray): Boolean = synchronized(lock) {
        val ortEnv = env ?: return false
        if (rawNorm512.size != 512) return false
        val rawNorm = l2Normalize(rawNorm512)
        cachedRawNormEmb = rawNorm
        cachedHifiEmb = crossHifiSession?.let { convertAndNormalizeLocked(ortEnv, it, rawNorm) }
        cachedSimEmb = crossSimSession?.let { convertAndNormalizeLocked(ortEnv, it, rawNorm) }
        cachedSourceKey = rawNorm.contentHashCode().toLong()
        true
    }

    fun extractNormalizedEmbedding(bmp: Bitmap, kps5: FloatArray): FloatArray? = synchronized(lock) {
        val ortEnv = env ?: return null
        val arc = arcSession ?: return null
        val raw = extractRawArcFaceLocked(ortEnv, arc, bmp, kps5) ?: return null
        l2Normalize(raw)
    }

    fun prepareWeightedSourceEmbedding(
        weightedSources: List<Triple<Bitmap, FloatArray, Float>>
    ): Boolean = synchronized(lock) {
        val ortEnv = env ?: return false
        val arc = arcSession ?: return false
        if (weightedSources.isEmpty()) return false
        val accum = FloatArray(512)
        var totalW = 0f
        for ((bmp, kps, wRaw) in weightedSources) {
            val w = wRaw.coerceAtLeast(0.01f)
            val emb = extractRawArcFaceLocked(ortEnv, arc, bmp, kps) ?: continue
            val norm = l2Normalize(emb)
            for (i in 0 until 512) accum[i] += norm[i] * w
            totalW += w
        }
        if (totalW <= 0f) return false
        val rawNorm = l2Normalize(FloatArray(512) { i -> accum[i] / totalW })
        cachedRawNormEmb = rawNorm
        cachedHifiEmb = crossHifiSession?.let { convertAndNormalizeLocked(ortEnv, it, rawNorm) }
        cachedSimEmb = crossSimSession?.let { convertAndNormalizeLocked(ortEnv, it, rawNorm) }
        cachedSourceKey = rawNorm.contentHashCode().toLong()
        true
    }

    fun blendEmbeddings(embA: FloatArray, embB: FloatArray, t: Float): FloatArray {
        val u = t.coerceIn(0f, 1f)
        val out = FloatArray(512) { i -> embA[i] * (1f - u) + embB[i] * u }
        return l2Normalize(out)
    }

    fun effectiveModelId(settings: AppSettingsData, isVideo: Boolean, kind: String): String {
        val overrideVal = when {
            isVideo && kind == "swapper" -> settings.videoSwapper
            isVideo && kind == "masker" -> settings.videoMasker
            isVideo && kind == "restorer" -> settings.videoRestorer
            !isVideo && kind == "swapper" -> settings.photoSwapper
            !isVideo && kind == "masker" -> settings.photoMasker
            else -> settings.photoRestorer
        }
        if (overrideVal != "inherit" && overrideVal.isNotBlank()) return overrideVal
        return when (kind) {
            "swapper" -> settings.activeSwapper
            "masker" -> settings.activeMasker
            else -> settings.activeRestorer
        }
    }

    fun computeFaceSimilarity(bmp: Bitmap, kps5: FloatArray): Float? = synchronized(lock) {
        val ortEnv = env ?: return null
        val arc = arcSession ?: return null
        val ref = cachedRawNormEmb ?: return null
        val emb = extractRawArcFaceLocked(ortEnv, arc, bmp, kps5) ?: return null
        val norm = l2Normalize(emb)
        var dot = 0.0
        for (i in 0 until 512) {
            dot += ref[i] * norm[i]
        }
        // Map cosine similarity [-0.1..0.85] -> intuitive 0..100% recognition confidence
        (((dot.toFloat() + 0.05f) / 0.85f) * 100f).coerceIn(0f, 99.9f)
    }

    private fun resolveSwapper(preferred: String): String? {
        return when (preferred) {
            "hyperswap_1a" -> if (hasHyper) "hyperswap_1a" else resolveSwapper("auto")
            "simswap_256" -> if (hasSim) "simswap_256" else resolveSwapper("auto")
            "hififace" -> if (hasHifi) "hififace" else resolveSwapper("auto")
            else -> when {
                hasHifi -> "hififace"
                hasHyper -> "hyperswap_1a"
                hasSim -> "simswap_256"
                else -> null
            }
        }
    }

    private fun resolveMasker(preferred: String): String? {
        return when (preferred) {
            "xseg_1" -> if (xsegSession != null) "xseg_1" else resolveMasker("auto")
            "bisenet_r34" -> if (bisenet34Session != null) "bisenet_r34" else resolveMasker("auto")
            "bisenet" -> if (bisenet18Session != null) "bisenet" else resolveMasker("auto")
            else -> when {
                xsegSession != null -> "xseg_1"
                bisenet34Session != null -> "bisenet_r34"
                bisenet18Session != null -> "bisenet"
                else -> null
            }
        }
    }

    private fun resolveRestorer(preferred: String): String? {
        return when (preferred) {
            "gfpgan_14" -> if (gfpganSession != null) "gfpgan_14" else resolveRestorer("auto")
            "gpen_512" -> if (gpen512Session != null) "gpen_512" else resolveRestorer("auto")
            "gpen" -> if (gpen256Session != null) "gpen" else resolveRestorer("auto")
            else -> when {
                gfpganSession != null -> "gfpgan_14"
                gpen512Session != null -> "gpen_512"
                gpen256Session != null -> "gpen"
                else -> null
            }
        }
    }

    private fun fillEllipticalFaceMask(dst: ByteBuffer) {
        dst.clear()
        val fb = dst.asFloatBuffer()
        for (y in 0 until 256) {
            val dy = (y - 130f) / 96f
            for (x in 0 until 256) {
                val dx = (x - 128f) / 84f
                val r = sqrt(dx * dx + dy * dy)
                val v = ((1.02f - r) / 0.24f).coerceIn(0f, 1f)
                // Smoothstep in [0, 1] -> C++ expects [-1, 1] or [0, 1] (prepareNeuralBlend checks <=1.05 & maps)
                val sm = v * v * (3f - 2f * v)
                fb.put(sm * 2f - 1f)
            }
        }
        dst.rewind()
    }

    private fun runMaskerCachedLocked(
        ortEnv: OrtEnvironment,
        dstBmp: Bitmap,
        dstKps5: FloatArray,
        preferredMasker: String
    ): Pair<ByteBuffer?, Float> {
        val maskerId = resolveMasker(preferredMasker) ?: return null to 0f
        val occKey = (System.identityHashCode(dstBmp).toLong() shl 32) xor
            (dstKps5.contentHashCode().toLong() and 0xffffffffL) xor
            (maskerId.hashCode().toLong() shl 8)

        val cached = cachedOccMask256
        if (occKey == cachedOccKey && cached != null) {
            occMask256Buf.clear()
            occMask256Buf.asFloatBuffer().put(cached)
            occMask256Buf.rewind()
            return occMask256Buf to 0f
        }

        val tb0 = System.nanoTime()
        val maskArr = FloatArray(256 * 256)
        var ok = false

        if (maskerId == "xseg_1" && xsegSession != null) {
            val xs = xsegSession!!
            xsegInputBuf256.clear()
            if (NativeEngine.nativeWarpAlignedFace(dstBmp, dstKps5, 256, 6, xsegInputBuf256, null)) {
                xsegInputBuf256.rewind()
                val inName = xs.inputNames.firstOrNull() ?: "in_face:0"
                val info = xs.inputInfo[inName]?.info as? TensorInfo
                val isNhwc = info != null && info.shape.size == 4 && info.shape[1] == 256L
                val tensor = if (isNhwc) {
                    // Transpose NCHW -> NHWC [1, 256, 256, 3]
                    val plane = 256 * 256
                    val nchw = FloatArray(3 * plane)
                    xsegInputBuf256.asFloatBuffer().get(nchw)
                    val nhwc = FloatArray(3 * plane)
                    for (p in 0 until plane) {
                        nhwc[p * 3 + 0] = nchw[p]
                        nhwc[p * 3 + 1] = nchw[plane + p]
                        nhwc[p * 3 + 2] = nchw[plane * 2 + p]
                    }
                    createFloatOrFp16Tensor(ortEnv, xs, inName, FloatBuffer.wrap(nhwc), longArrayOf(1, 256, 256, 3))
                } else {
                    createFloatOrFp16Tensor(ortEnv, xs, inName, xsegInputBuf256.asFloatBuffer(), longArrayOf(1, 3, 256, 256))
                }
                tensor.use { xt ->
                    xs.run(mapOf(inName to xt)).use { xRes ->
                        readTensorAsFloats(xRes[0] as OnnxTensor, maskArr, 256 * 256)
                        for (i in maskArr.indices) {
                            maskArr[i] = maskArr[i].coerceIn(0f, 1f)
                        }
                        ok = true
                    }
                }
            }
        } else {
            val bis = if (maskerId == "bisenet_r34") bisenet34Session else bisenet18Session
            if (bis != null) {
                bisenetInputBuf512.clear()
                if (NativeEngine.nativeWarpAlignedFace(dstBmp, dstKps5, 512, 3, bisenetInputBuf512, null)) {
                    bisenetInputBuf512.rewind()
                    val inName = bis.inputNames.firstOrNull() ?: "input"
                    val bTensor = createFloatOrFp16Tensor(
                        ortEnv, bis, inName, bisenetInputBuf512.asFloatBuffer(), longArrayOf(1, 3, 512, 512)
                    )
                    bTensor.use { bt ->
                        bis.run(mapOf(inName to bt)).use { bRes ->
                            val plane512 = 512 * 512
                            val logitsArr = FloatArray(19 * plane512)
                            readTensorAsFloats(bRes[0] as OnnxTensor, logitsArr, logitsArr.size)
                            val keep512 = FloatArray(plane512)
                            for (p in 0 until plane512) {
                                var bestCls = 0
                                var bestVal = logitsArr[p]
                                for (c in 1 until 19) {
                                    val v = logitsArr[c * plane512 + p]
                                    if (v > bestVal) {
                                        bestVal = v
                                        bestCls = c
                                    }
                                }
                                keep512[p] = when (bestCls) {
                                    1, 2, 3, 4, 5, 10, 11, 12, 13 -> 1.0f
                                    else -> 0.0f
                                }
                            }
                            for (y in 0 until 256) {
                                val y2 = y * 2
                                for (x in 0 until 256) {
                                    val x2 = x * 2
                                    maskArr[y * 256 + x] = 0.25f * (
                                        keep512[y2 * 512 + x2] +
                                            keep512[y2 * 512 + x2 + 1] +
                                            keep512[(y2 + 1) * 512 + x2] +
                                            keep512[(y2 + 1) * 512 + x2 + 1]
                                        )
                                }
                            }
                            ok = true
                        }
                    }
                }
            }
        }

        if (!ok) return null to 0f
        cachedOccKey = occKey
        cachedOccMask256 = maskArr
        hasValidOccBuf = true
        occMask256Buf.clear()
        occMask256Buf.asFloatBuffer().put(maskArr)
        occMask256Buf.rewind()
        val maskMs = ((System.nanoTime() - tb0) / 1_000_000.0).toFloat()
        return occMask256Buf to maskMs
    }

    fun runSwapPatchWithRawEmbedding(
        dstBmp: Bitmap,
        dstKps5: FloatArray,
        rawNormSourceEmb: FloatArray?,
        identityBlend: Float = 1.0f,
        useOcclusionMask: Boolean = true,
        reusePreviousOccMask: Boolean = false,
        preferredSwapper: String = "auto",
        preferredMasker: String = "auto"
    ): NeuralSwapPatch? = synchronized(lock) {
        val ortEnv = env ?: return null
        val swapperId = resolveSwapper(preferredSwapper) ?: return null
        val arc = arcSession

        val baseEmb = if (rawNormSourceEmb != null && rawNormSourceEmb.size == 512) {
            when (swapperId) {
                "hyperswap_1a" -> l2Normalize(rawNormSourceEmb)
                "simswap_256" -> crossSimSession?.let { convertAndNormalizeLocked(ortEnv, it, rawNormSourceEmb) } ?: l2Normalize(rawNormSourceEmb)
                else -> crossHifiSession?.let { convertAndNormalizeLocked(ortEnv, it, rawNormSourceEmb) } ?: l2Normalize(rawNormSourceEmb)
            }
        } else {
            when (swapperId) {
                "hyperswap_1a" -> cachedRawNormEmb
                "simswap_256" -> cachedSimEmb
                else -> cachedHifiEmb
            }
        } ?: return null

        val activeEmb = if (identityBlend < 0.99f && arc != null) {
            val rawTgt = extractRawArcFaceLocked(ortEnv, arc, dstBmp, dstKps5)
            if (rawTgt != null) {
                val convTgt = when (swapperId) {
                    "hyperswap_1a" -> l2Normalize(rawTgt)
                    "simswap_256" -> crossSimSession?.let { convertAndNormalizeLocked(ortEnv, it, rawTgt) } ?: l2Normalize(rawTgt)
                    else -> crossHifiSession?.let { convertAndNormalizeLocked(ortEnv, it, rawTgt) } ?: l2Normalize(rawTgt)
                }
                val wSrc = identityBlend.coerceIn(0.35f, 1.0f)
                val wTgt = 1.0f - wSrc
                l2Normalize(FloatArray(512) { i -> baseEmb[i] * wSrc + convTgt[i] * wTgt })
            } else baseEmb
        } else baseEmb

        val t0 = System.nanoTime()
        val mats12 = FloatArray(12)

        when (swapperId) {
            "hyperswap_1a" -> {
                val hyper = hyperSession ?: return null
                swapTargetBuf256.clear()
                if (!NativeEngine.nativeWarpAlignedFace(dstBmp, dstKps5, 256, 2, swapTargetBuf256, mats12)) return null
                val plane = 256 * 256
                val rgb = FloatArray(3 * plane)
                swapTargetBuf256.rewind()
                swapTargetBuf256.asFloatBuffer().get(rgb)
                val bgr = FloatArray(3 * plane)
                System.arraycopy(rgb, plane * 2, bgr, 0, plane)
                System.arraycopy(rgb, plane, bgr, plane, plane)
                System.arraycopy(rgb, 0, bgr, plane * 2, plane)
                val names = hyper.inputNames
                val tgtName = names.firstOrNull { it.contains("target", true) } ?: "target"
                val srcName = names.firstOrNull { it.contains("source", true) } ?: "source"
                createFloatOrFp16Tensor(ortEnv, hyper, tgtName, FloatBuffer.wrap(bgr), longArrayOf(1, 3, 256, 256)).use { tt ->
                    createFloatOrFp16Tensor(ortEnv, hyper, srcName, FloatBuffer.wrap(activeEmb), longArrayOf(1, 512)).use { st ->
                        hyper.run(mapOf(tgtName to tt, srcName to st)).use { res ->
                            val outBgr = FloatArray(3 * plane)
                            readTensorAsFloats(res[0] as OnnxTensor, outBgr, 3 * plane)
                            swapOutPatchBuf256.clear()
                            val outFb = swapOutPatchBuf256.asFloatBuffer()
                            outFb.put(outBgr, plane * 2, plane)
                            outFb.put(outBgr, plane, plane)
                            outFb.put(outBgr, 0, plane)
                            swapOutPatchBuf256.rewind()
                        }
                    }
                }
                fillEllipticalFaceMask(swapOutMaskBuf256)
            }
            "simswap_256" -> {
                val sim = simSession ?: return null
                swapTargetBuf256.clear()
                if (!NativeEngine.nativeWarpAlignedFace(dstBmp, dstKps5, 256, 4, swapTargetBuf256, mats12)) return null
                swapTargetBuf256.rewind()
                val plane = 256 * 256
                val names = sim.inputNames
                val tgtName = names.firstOrNull { it.contains("target", true) } ?: "target"
                val srcName = names.firstOrNull { it.contains("source", true) } ?: "source"
                createFloatOrFp16Tensor(ortEnv, sim, tgtName, swapTargetBuf256.asFloatBuffer(), longArrayOf(1, 3, 256, 256)).use { tt ->
                    createFloatOrFp16Tensor(ortEnv, sim, srcName, FloatBuffer.wrap(activeEmb), longArrayOf(1, 512)).use { st ->
                        sim.run(mapOf(tgtName to tt, srcName to st)).use { res ->
                            val rawOut = FloatArray(3 * plane)
                            readTensorAsFloats(res[0] as OnnxTensor, rawOut, 3 * plane)
                            swapOutPatchBuf256.clear()
                            val outFb = swapOutPatchBuf256.asFloatBuffer()
                            for (i in rawOut.indices) outFb.put(rawOut[i].coerceIn(0f, 1f) * 2f - 1f)
                            swapOutPatchBuf256.rewind()
                        }
                    }
                }
                fillEllipticalFaceMask(swapOutMaskBuf256)
            }
            else -> {
                val hifi = hifiSession ?: return null
                swapTargetBuf256.clear()
                if (!NativeEngine.nativeWarpAlignedFace(dstBmp, dstKps5, 256, 1, swapTargetBuf256, mats12)) return null
                swapTargetBuf256.rewind()
                val names = hifi.inputNames
                val tgtName = names.firstOrNull { it.contains("target", true) } ?: "target"
                val srcName = names.firstOrNull { it.contains("source", true) } ?: "source"
                createFloatOrFp16Tensor(ortEnv, hifi, tgtName, swapTargetBuf256.asFloatBuffer(), longArrayOf(1, 3, 256, 256)).use { tt ->
                    createFloatOrFp16Tensor(ortEnv, hifi, srcName, FloatBuffer.wrap(activeEmb), longArrayOf(1, 512)).use { st ->
                        hifi.run(mapOf(tgtName to tt, srcName to st)).use { res ->
                            readTensorToDirectBuffer(res[0] as OnnxTensor, swapOutPatchBuf256, 3 * 256 * 256)
                            readTensorToDirectBuffer(res[1] as OnnxTensor, swapOutMaskBuf256, 256 * 256)
                        }
                    }
                }
            }
        }
        val swapMs = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()

        val (occBuf, maskMs) = when {
            !useOcclusionMask -> null to 0f
            reusePreviousOccMask && hasValidOccBuf -> {
                occMask256Buf.rewind()
                occMask256Buf to 0f
            }
            else -> runMaskerCachedLocked(ortEnv, dstBmp, dstKps5, preferredMasker)
        }

        return NeuralSwapPatch(
            patchRgbNchw = swapOutPatchBuf256,
            patchMask = swapOutMaskBuf256,
            occKeepMask = occBuf,
            patchSize = 256,
            mats12 = mats12,
            swapperId = swapperId,
            swapMs = swapMs,
            maskMs = maskMs
        )
    }

    fun runQuickBenchmark(context: Context): Map<String, Any> = synchronized(lock) {
        init(context)
        val missingCore = ModelHubManager.missingCoreDescriptions(context)
        if (!isReady) {
            AppLogger.log(context, "Benchmark", "Not ready; missing core: $missingCore")
            return mapOf(
                "ready" to false,
                "missingCore" to missingCore,
                "swapperId" to "none",
                "swapMs" to 0.0,
                "maskMs" to 0.0,
                "restoreMs" to 0.0,
                "arcFaceMs" to 0.0,
                "est10sSec" to 0.0,
                "executionMode" to executionModeLabel
            )
        }
        val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(0xFFD6A892.toInt())
        val kps5 = floatArrayOf(88f, 108f, 168f, 108f, 128f, 148f, 96f, 192f, 160f, 192f)
        val emb = extractNormalizedEmbedding(bmp, kps5) ?: FloatArray(512) { 0.04f }
        // Warmup 1 pass then timed pass for accurate steady-state throughput
        runSwapPatchWithRawEmbedding(bmp, kps5, emb, 1.0f, hasMasker, false, "auto", "auto")
        val patch = runSwapPatchWithRawEmbedding(bmp, kps5, emb, 1.0f, hasMasker, false, "auto", "auto")
        val restoreMs = if (hasRestorer) runFaceRestore(bmp, kps5, 0.7f, "auto") else 0f
        bmp.recycle()
        val swapMs = patch?.swapMs ?: 0f
        val maskMs = patch?.maskMs ?: 0f
        // Estimate 10s @ 24fps (240 frames) with Keyframe Interval 3 (~80 neural keyframes + 160 cached GLES frames)
        val est10sSec = ((80.0 * (swapMs + maskMs) + 160.0 * 12.0 + 240.0 * 14.0) / 1000.0)
        AppLogger.log(
            context,
            "Benchmark",
            "swapper=${patch?.swapperId} swap=${"%.1f".format(swapMs)}ms mask=${"%.1f".format(maskMs)}ms restore=${"%.1f".format(restoreMs)}ms est10s=${"%.1f".format(est10sSec)}s ($executionModeLabel)"
        )
        mapOf(
            "ready" to (patch != null),
            "missingCore" to missingCore,
            "swapperId" to (patch?.swapperId ?: "none"),
            "swapMs" to swapMs.toDouble(),
            "maskMs" to maskMs.toDouble(),
            "restoreMs" to restoreMs.toDouble(),
            "arcFaceMs" to lastArcFaceMs.toDouble(),
            "est10sSec" to est10sSec,
            "executionMode" to executionModeLabel
        )
    }

    fun runSwapPatch(
        dstBmp: Bitmap,
        dstKps5: FloatArray,
        identityBlend: Float = 1.0f,
        useOcclusionMask: Boolean = true,
        preferredSwapper: String = "auto",
        preferredMasker: String = "auto"
    ): NeuralSwapPatch? = synchronized(lock) {
        val ortEnv = env ?: return null
        val swapperId = resolveSwapper(preferredSwapper) ?: return null
        val arc = arcSession

        val baseEmb = when (swapperId) {
            "hyperswap_1a" -> cachedRawNormEmb
            "simswap_256" -> cachedSimEmb
            else -> cachedHifiEmb
        } ?: return null

        val activeEmb = if (identityBlend < 0.99f && arc != null) {
            val rawTgt = extractRawArcFaceLocked(ortEnv, arc, dstBmp, dstKps5)
            if (rawTgt != null) {
                val convTgt = when (swapperId) {
                    "hyperswap_1a" -> l2Normalize(rawTgt)
                    "simswap_256" -> crossSimSession?.let { convertAndNormalizeLocked(ortEnv, it, rawTgt) } ?: l2Normalize(rawTgt)
                    else -> crossHifiSession?.let { convertAndNormalizeLocked(ortEnv, it, rawTgt) } ?: l2Normalize(rawTgt)
                }
                val wSrc = identityBlend.coerceIn(0.35f, 1.0f)
                val wTgt = 1.0f - wSrc
                l2Normalize(FloatArray(512) { i -> baseEmb[i] * wSrc + convTgt[i] * wTgt })
            } else baseEmb
        } else baseEmb

        val t0 = System.nanoTime()
        val mats12 = FloatArray(12)

        when (swapperId) {
            "hyperswap_1a" -> {
                val hyper = hyperSession ?: return null
                swapTargetBuf256.clear()
                if (!NativeEngine.nativeWarpAlignedFace(dstBmp, dstKps5, 256, 2, swapTargetBuf256, mats12)) {
                    return null
                }
                // HyperSwap expects BGR [-1, 1] NCHW -> swap R and B planes
                val plane = 256 * 256
                val rgb = FloatArray(3 * plane)
                swapTargetBuf256.rewind()
                swapTargetBuf256.asFloatBuffer().get(rgb)
                val bgr = FloatArray(3 * plane)
                System.arraycopy(rgb, plane * 2, bgr, 0, plane)
                System.arraycopy(rgb, plane, bgr, plane, plane)
                System.arraycopy(rgb, 0, bgr, plane * 2, plane)

                val names = hyper.inputNames
                val tgtName = names.firstOrNull { it.contains("target", true) } ?: "target"
                val srcName = names.firstOrNull { it.contains("source", true) } ?: "source"
                val tt = createFloatOrFp16Tensor(ortEnv, hyper, tgtName, FloatBuffer.wrap(bgr), longArrayOf(1, 3, 256, 256))
                val st = createFloatOrFp16Tensor(ortEnv, hyper, srcName, FloatBuffer.wrap(activeEmb), longArrayOf(1, 512))
                tt.use { tTensor ->
                    st.use { sTensor ->
                        hyper.run(mapOf(tgtName to tTensor, srcName to sTensor)).use { res ->
                            val outBgr = FloatArray(3 * plane)
                            readTensorAsFloats(res[0] as OnnxTensor, outBgr, 3 * plane)
                            // Convert BGR [-1, 1] -> RGB [-1, 1]
                            swapOutPatchBuf256.clear()
                            val outFb = swapOutPatchBuf256.asFloatBuffer()
                            outFb.put(outBgr, plane * 2, plane)
                            outFb.put(outBgr, plane, plane)
                            outFb.put(outBgr, 0, plane)
                            swapOutPatchBuf256.rewind()
                        }
                    }
                }
                fillEllipticalFaceMask(swapOutMaskBuf256)
            }

            "simswap_256" -> {
                val sim = simSession ?: return null
                swapTargetBuf256.clear()
                if (!NativeEngine.nativeWarpAlignedFace(dstBmp, dstKps5, 256, 4, swapTargetBuf256, mats12)) {
                    return null
                }
                swapTargetBuf256.rewind()
                val plane = 256 * 256
                val names = sim.inputNames
                val tgtName = names.firstOrNull { it.contains("target", true) } ?: "target"
                val srcName = names.firstOrNull { it.contains("source", true) } ?: "source"
                val tt = createFloatOrFp16Tensor(ortEnv, sim, tgtName, swapTargetBuf256.asFloatBuffer(), longArrayOf(1, 3, 256, 256))
                val st = createFloatOrFp16Tensor(ortEnv, sim, srcName, FloatBuffer.wrap(activeEmb), longArrayOf(1, 512))
                tt.use { tTensor ->
                    st.use { sTensor ->
                        sim.run(mapOf(tgtName to tTensor, srcName to sTensor)).use { res ->
                            val rawOut = FloatArray(3 * plane)
                            readTensorAsFloats(res[0] as OnnxTensor, rawOut, 3 * plane)
                            swapOutPatchBuf256.clear()
                            val outFb = swapOutPatchBuf256.asFloatBuffer()
                            for (i in rawOut.indices) {
                                outFb.put(rawOut[i].coerceIn(0f, 1f) * 2f - 1f)
                            }
                            swapOutPatchBuf256.rewind()
                        }
                    }
                }
                fillEllipticalFaceMask(swapOutMaskBuf256)
            }

            else -> { // hififace
                val hifi = hifiSession ?: return null
                swapTargetBuf256.clear()
                if (!NativeEngine.nativeWarpAlignedFace(dstBmp, dstKps5, 256, 1, swapTargetBuf256, mats12)) {
                    return null
                }
                swapTargetBuf256.rewind()
                val names = hifi.inputNames
                val tgtName = names.firstOrNull { it.contains("target", true) } ?: "target"
                val srcName = names.firstOrNull { it.contains("source", true) } ?: "source"
                val tt = createFloatOrFp16Tensor(ortEnv, hifi, tgtName, swapTargetBuf256.asFloatBuffer(), longArrayOf(1, 3, 256, 256))
                val st = createFloatOrFp16Tensor(ortEnv, hifi, srcName, FloatBuffer.wrap(activeEmb), longArrayOf(1, 512))
                tt.use { tTensor ->
                    st.use { sTensor ->
                        hifi.run(mapOf(tgtName to tTensor, srcName to sTensor)).use { res ->
                            readTensorToDirectBuffer(res[0] as OnnxTensor, swapOutPatchBuf256, 3 * 256 * 256)
                            readTensorToDirectBuffer(res[1] as OnnxTensor, swapOutMaskBuf256, 256 * 256)
                        }
                    }
                }
            }
        }
        val swapMs = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()

        val (occBuf, maskMs) = if (useOcclusionMask) {
            runMaskerCachedLocked(ortEnv, dstBmp, dstKps5, preferredMasker)
        } else {
            null to 0f
        }

        return NeuralSwapPatch(
            patchRgbNchw = swapOutPatchBuf256,
            patchMask = swapOutMaskBuf256,
            occKeepMask = occBuf,
            patchSize = 256,
            mats12 = mats12,
            swapperId = swapperId,
            swapMs = swapMs,
            maskMs = maskMs
        )
    }

    fun runFaceRestore(
        swappedBmp: Bitmap,
        dstKps5: FloatArray,
        blendWeight: Float = 0.72f,
        preferredRestorer: String = "auto"
    ): Float = synchronized(lock) {
        val ortEnv = env ?: return 0f
        val restorerId = resolveRestorer(preferredRestorer) ?: return 0f
        val session = when (restorerId) {
            "gfpgan_14" -> gfpganSession
            "gpen_512" -> gpen512Session
            else -> gpen256Session
        } ?: return 0f

        val pSize = if (restorerId == "gpen") 256 else 512
        val tplType = if (restorerId == "gpen") 2 else 5 // arcface_128 vs ffhq_512
        val inBuf = if (pSize == 256) restoreIn256Buf else restoreIn512Buf
        val outBuf = if (pSize == 256) restoreOut256Buf else restoreOut512Buf

        val t0 = System.nanoTime()
        inBuf.clear()
        val mats12 = FloatArray(12)
        if (!NativeEngine.nativeWarpAlignedFace(swappedBmp, dstKps5, pSize, tplType, inBuf, mats12)) {
            return 0f
        }
        inBuf.rewind()
        val inName = session.inputNames.firstOrNull() ?: "input"
        val inTensor = createFloatOrFp16Tensor(
            ortEnv, session, inName, inBuf.asFloatBuffer(), longArrayOf(1, 3, pSize.toLong(), pSize.toLong())
        )
        inTensor.use { itTensor ->
            val feed = mutableMapOf<String, OnnxTensor>(inName to itTensor)
            val weightName = session.inputNames.firstOrNull { it.contains("weight", true) }
            val extraWeightTensor = if (weightName != null && weightName != inName) {
                OnnxTensor.createTensor(ortEnv, doubleArrayOf(1.0))
            } else null
            try {
                if (extraWeightTensor != null && weightName != null) {
                    feed[weightName] = extraWeightTensor
                }
                session.run(feed).use { res ->
                    readTensorToDirectBuffer(res[0] as OnnxTensor, outBuf, 3 * pSize * pSize)
                }
            } finally {
                extraWeightTensor?.close()
            }
        }
        NativeEngine.nativeBlendRestoredPatch(swappedBmp, outBuf, pSize, mats12, blendWeight)
        return ((System.nanoTime() - t0) / 1_000_000.0).toFloat()
    }

    fun runSpanUpscale(bmp: Bitmap): Bitmap? = synchronized(lock) {
        val ortEnv = env ?: return null
        val span = spanSession ?: return null
        var srcBmp = bmp
        // Guard memory on 4 GB mobile devices: cap input so 4x output never exceeds 4096px
        val maxIn = 1024
        if (srcBmp.width > maxIn || srcBmp.height > maxIn) {
            val s = min(maxIn.toFloat() / srcBmp.width, maxIn.toFloat() / srcBmp.height)
            srcBmp = Bitmap.createScaledBitmap(
                srcBmp,
                (srcBmp.width * s).toInt().coerceAtLeast(64),
                (srcBmp.height * s).toInt().coerceAtLeast(64),
                true
            )
        }
        val w = srcBmp.width
        val h = srcBmp.height

        val tile = 128
        val pad = 8
        val scale = 4
        val outW = w * scale
        val outH = h * scale
        val outPixels = IntArray(outW * outH)
        val inPixels = IntArray(w * h)
        srcBmp.getPixels(inPixels, 0, w, 0, 0, w, h)

        val inName = span.inputNames.firstOrNull() ?: "input"
        val step = tile - pad * 2
        val tileFloat = FloatArray(3 * tile * tile)
        val outArr = FloatArray(3 * (tile * scale) * (tile * scale))
        val plane = tile * tile

        var ty = 0
        while (ty < h) {
            var tx = 0
            while (tx < w) {
                val x0 = (tx - pad).coerceAtLeast(0)
                val y0 = (ty - pad).coerceAtLeast(0)
                for (yy in 0 until tile) {
                    val sy = (y0 + yy).coerceIn(0, h - 1)
                    for (xx in 0 until tile) {
                        val sx = (x0 + xx).coerceIn(0, w - 1)
                        val c = inPixels[sy * w + sx]
                        val idx = yy * tile + xx
                        tileFloat[idx] = ((c ushr 16) and 0xff) / 255.0f
                        tileFloat[plane + idx] = ((c ushr 8) and 0xff) / 255.0f
                        tileFloat[plane * 2 + idx] = (c and 0xff) / 255.0f
                    }
                }

                val tTensor = createFloatOrFp16Tensor(
                    ortEnv, span, inName, FloatBuffer.wrap(tileFloat), longArrayOf(1, 3, tile.toLong(), tile.toLong())
                )
                tTensor.use { tt ->
                    span.run(mapOf(inName to tt)).use { res ->
                        readTensorAsFloats(res[0] as OnnxTensor, outArr, outArr.size)
                    }
                }

                val outTileW = tile * scale
                val outPlane = outTileW * outTileW
                val validXStart = (tx - x0) * scale
                val validYStart = (ty - y0) * scale
                val validW = min(step, w - tx) * scale
                val validH = min(step, h - ty) * scale

                for (oy in 0 until validH) {
                    val dstY = ty * scale + oy
                    val srcY = validYStart + oy
                    for (ox in 0 until validW) {
                        val dstX = tx * scale + ox
                        val srcX = validXStart + ox
                        val sIdx = srcY * outTileW + srcX
                        val r = (outArr[sIdx].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                        val g = (outArr[outPlane + sIdx].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                        val b = (outArr[outPlane * 2 + sIdx].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                        outPixels[dstY * outW + dstX] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
                tx += step
            }
            ty += step
        }

        return Bitmap.createBitmap(outPixels, outW, outH, Bitmap.Config.ARGB_8888)
    }

    fun release() = synchronized(lock) {
        cachedSourceKey = 0L
        cachedRawNormEmb = null
        cachedHifiEmb = null
        cachedSimEmb = null
        cachedOccKey = 0L
        cachedOccMask256 = null
        loadedPaths.clear()
        listOf(
            arcSession, crossHifiSession, hifiSession, hyperSession,
            crossSimSession, simSession, bisenet18Session, bisenet34Session,
            xsegSession, gpen256Session, gpen512Session, gfpganSession, spanSession
        ).forEach { s ->
            try { s?.close() } catch (_: Throwable) {}
        }
        arcSession = null
        crossHifiSession = null
        hifiSession = null
        hyperSession = null
        crossSimSession = null
        simSession = null
        bisenet18Session = null
        bisenet34Session = null
        xsegSession = null
        gpen256Session = null
        gpen512Session = null
        gfpganSession = null
        spanSession = null
    }
}
