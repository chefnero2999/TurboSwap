package com.neroturbo.swap.engine

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import java.util.EnumSet
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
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

    /**
     * Crop size XSeg-1 is run at.
     *
     * 256 is the trained size. 128 halves the pixels fed to the masker, which is the single
     * cheapest speed lever in the per-frame budget, at the cost of a coarser mask boundary.
     * Kept as a named constant so the choice is visible rather than buried in a magic number.
     */
    private const val XSEG_INPUT_SIZE = 128

    private val lock = Any()
    private var appCtx: Context? = null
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
    private var lastThreadCount = 4
    private var lastAccelMode = "xnnpack"          // resolved from settings, never "auto"
    /** Benchmark-only: never let a session fall back to a different provider. */
    private var strictProvider = false
    /** Stage timings from the most recent patch, for the lab report. Guarded by [lock]. */
    private var lastStages: Map<String, Any> = emptyMap()
    /** Failure text from the most recent provider attempt, for the benchmark report. */
    private var lastTierError: String? = null
    /** Set while a traced session should be created; consumed by openSessionLocked. */
    private var pendingProfilePrefix: String? = null
    /** The blended identity vector actually used by the last patch, for the blender score. */
    private var lastBlendedEmb: FloatArray? = null
    /** The source embedding used by the last patch, so a score can be computed from one call. */
    private var lastSourceEmb: FloatArray? = null
    private var lastXnnpackThreads = 4
    private var lastNnapiFp16 = false
    /** NCHW is rejected by NNAPI below a device feature level, so it is opt-in. */
    private var lastNnapiNchw = false
    private var lastNnapiStrict = false
    /** Which tier each loaded slot actually opened on, for the render report. */
    private val openedTier = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var lastUseOrtCache = true

    private var cachedSourceKey: Long = 0L
    private var cachedRawNormEmb: FloatArray? = null
    private var cachedHifiEmb: FloatArray? = null
    private var cachedSimEmb: FloatArray? = null

    private var cachedOccKey: Long = 0L
    private var cachedOccMask256: FloatArray? = null
    private var hasValidOccBuf = false

    var executionModeLabel: String = "XNNPACK + ARM64"
        private set

    @Volatile
    var lastArcFaceMs: Float = 0f
        private set

    // Reusable direct buffers (lazy-allocated only when inference actually runs)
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

    private fun hasOnDisk(slotId: String): Boolean {
        val ctx = appCtx ?: return false
        return ModelHubManager.resolveInstalledFile(ctx, slotId) != null
    }

    val hasHifi: Boolean
        get() = hasOnDisk("arcface") && hasOnDisk("crossface") && hasOnDisk("hififace")

    val hasHyper: Boolean
        get() = hasOnDisk("arcface") && hasOnDisk("hyperswap_1a")

    val hasSim: Boolean
        get() = hasOnDisk("arcface") && hasOnDisk("crossface_simswap") && hasOnDisk("simswap_256")

    val isReady: Boolean
        get() = hasHifi || hasHyper || hasSim

    val hasMasker: Boolean
        get() = hasOnDisk("xseg_1") || hasOnDisk("bisenet_r34") || hasOnDisk("bisenet")

    val hasRestorer: Boolean
        get() = hasOnDisk("gfpgan_14") || hasOnDisk("gpen_512") || hasOnDisk("gpen")

    val hasUpscaler: Boolean
        get() = hasOnDisk("span_x4")

    /**
     * Lightweight startup check: records app context and settings with ZERO ONNX sessions opened.
     * Sessions load lazily on-demand (1 swapper / 1 masker / 1 restorer at a time).
     */
    fun init(context: Context): Boolean = synchronized(lock) {
        val ctx = context.applicationContext
        appCtx = ctx
        syncSettingsLocked(ctx)
        executionModeLabel = when (lastAccelMode) {
            "neon" -> "ARM64 NEON ($lastThreadCount threads)"
            "nnapi" -> "NNAPI${if (lastNnapiFp16) " FP16" else ""}${
                if (lastNnapiStrict) " (no CPU fallback)" else ""}"
            else -> "XNNPACK + ARM64 ($lastThreadCount threads)"
        }
        isReady
    }

    fun onConfigChanged(context: Context) = synchronized(lock) {
        val ctx = context.applicationContext
        appCtx = ctx
        if (syncSettingsLocked(ctx)) {
            closeAllSessionsLocked()
        }
    }

    fun onCatalogChanged(context: Context) = synchronized(lock) {
        val ctx = context.applicationContext
        appCtx = ctx
        // Close any session whose file was deleted or replaced
        val toCheck = listOf(
            "arcface" to { arcSession },
            "crossface" to { crossHifiSession },
            "hififace" to { hifiSession },
            "hyperswap_1a" to { hyperSession },
            "crossface_simswap" to { crossSimSession },
            "simswap_256" to { simSession },
            "bisenet" to { bisenet18Session },
            "bisenet_r34" to { bisenet34Session },
            "xseg_1" to { xsegSession },
            "gpen" to { gpen256Session },
            "gpen_512" to { gpen512Session },
            "gfpgan_14" to { gfpganSession },
            "span_x4" to { spanSession }
        )
        for ((id, getter) in toCheck) {
            val cur = getter() ?: continue
            val diskPath = ModelHubManager.resolveInstalledFile(ctx, id)?.absolutePath
            if (diskPath != loadedPaths[id]) {
                try { cur.close() } catch (_: Throwable) {}
                clearSlotRefLocked(id)
                loadedPaths.remove(id)
            }
        }
    }

    fun reloadIfNeeded(context: Context) {
        onCatalogChanged(context)
    }

    private fun syncSettingsLocked(ctx: Context): Boolean {
        val settings = AppSettings.load(ctx)
        val threads = settings.onnxThreads.coerceIn(2, Runtime.getRuntime().availableProcessors().coerceIn(2, 6))
        // "auto" is the pre-existing behaviour (xnnpack first, NEON fallback) so an install
        // that never touches the new control behaves exactly as before.
        val accelMode = when (settings.acceleratorMode) {
            "neon" -> "neon"
            "nnapi" -> "nnapi"
            else -> "xnnpack"
        }
        val useOrtCache = settings.useOrtCache
        val changed = (lastThreadCount != threads || lastAccelMode != accelMode ||
            lastUseOrtCache != useOrtCache ||
            lastXnnpackThreads != settings.xnnpackThreads ||
            lastNnapiFp16 != settings.nnapiFp16 ||
            lastNnapiStrict != settings.nnapiStrict)
        lastThreadCount = threads
        lastAccelMode = accelMode
        lastXnnpackThreads = settings.xnnpackThreads
        lastNnapiFp16 = settings.nnapiFp16
        lastNnapiStrict = settings.nnapiStrict
        lastUseOrtCache = useOrtCache
        return changed
    }

    private fun clearSlotRefLocked(slotId: String) {
        when (slotId) {
            "arcface" -> arcSession = null
            "crossface" -> crossHifiSession = null
            "hififace" -> hifiSession = null
            "hyperswap_1a" -> hyperSession = null
            "crossface_simswap" -> crossSimSession = null
            "simswap_256" -> simSession = null
            "bisenet" -> bisenet18Session = null
            "bisenet_r34" -> bisenet34Session = null
            "xseg_1" -> xsegSession = null
            "gpen" -> gpen256Session = null
            "gpen_512" -> gpen512Session = null
            "gfpgan_14" -> gfpganSession = null
            "span_x4" -> spanSession = null
        }
    }

    private fun closeSlotLocked(slotId: String) {
        val cur = when (slotId) {
            "arcface" -> arcSession
            "crossface" -> crossHifiSession
            "hififace" -> hifiSession
            "hyperswap_1a" -> hyperSession
            "crossface_simswap" -> crossSimSession
            "simswap_256" -> simSession
            "bisenet" -> bisenet18Session
            "bisenet_r34" -> bisenet34Session
            "xseg_1" -> xsegSession
            "gpen" -> gpen256Session
            "gpen_512" -> gpen512Session
            "gfpgan_14" -> gfpganSession
            "span_x4" -> spanSession
            else -> null
        }
        if (cur != null) {
            try { cur.close() } catch (_: Throwable) {}
            clearSlotRefLocked(slotId)
        }
        loadedPaths.remove(slotId)
    }

    private fun openSessionLocked(slotId: String, file: File, numThreads: Int): OrtSession {
        val ctx = appCtx ?: throw IllegalStateException("Engine not initialized")
        val ortEnv = env ?: OrtEnvironment.getEnvironment().also { env = it }
        val ortCacheDir = File(ctx.filesDir, "ort_cache").apply { mkdirs() }
        val slotCache = File(ortCacheDir, "${slotId}_${file.length()}_$lastAccelMode.ort")

        fun makeOpts(mode: String): OrtSession.SessionOptions =
            buildSessionOptions(mode, numThreads, slotCache)

        // "neon" is a real choice now, not a fallback nobody could select.
        //
        // During a benchmark this fallback is wrong, and was the reason all three tiers
        // reported the same time: XNNPACK and the ARM64 build are both bundled into the same
        // native library, so addXnnpack() registers a provider that always succeeds. Any later
        // tier could therefore "succeed" without ever being exercised. In benchmark mode the
        // requested provider is the only one allowed, so a provider that cannot initialise
        // reports a failure instead of quietly reporting CPU timings under its own name.
        val order = if (strictProvider) {
            listOf(lastAccelMode)
        } else when (lastAccelMode) {
            "neon" -> listOf("neon")
            "nnapi" -> listOf("nnapi", "neon")
            else -> listOf("xnnpack", "neon")
        }
        var lastErr: Throwable? = null
        for (tier in order) {
            var opts: OrtSession.SessionOptions? = null
            try {
                opts = makeOpts(tier)
                val sess = ortEnv.createSession(file.absolutePath, opts)
                // This label reflects the tier that actually created the session, not the
                // tier we hoped for. That distinction is the whole point of the setting.
                executionModeLabel = when (tier) {
                    "xnnpack" -> "XNNPACK + ARM64 ($lastXnnpackThreads threads)"
                    "nnapi" -> "NNAPI${if (lastNnapiFp16) " FP16" else ""}${
                        if (lastNnapiStrict) " (no CPU fallback)" else ""} + $numThreads threads"
                    else -> "ARM64 NEON ($numThreads threads)"
                }
                openedTier[slotId] = tier
                // Keep every traced session, keyed by slot. A swap opens several models
                // (swapper, masker, restorer); recording only the last one meant a trace
                // covered one model and silently dropped the rest, so a slow op could not be
                // attributed to anything.
                synchronized(profiledSessions) {
                    if (pendingProfilePrefix != null) profiledSessions[slotId] = sess
                }
                AppLogger.log(ctx, "ORT", "Lazy-loaded $slotId via $executionModeLabel")
                return sess
            } catch (t: Throwable) {
                lastErr = t
                // Keep the reason where the benchmark can surface it. Without this the UI
                // could only say "did not run", which is not enough to fix anything.
                lastTierError = "${t.javaClass.simpleName}: ${t.message ?: "no message"}"
                AppLogger.log(ctx, "ORT", "$slotId tier=$tier failed: ${t.message}")
                try { opts?.close() } catch (_: Throwable) {}
            }
        }
        throw (lastErr ?: RuntimeException("Failed to open $slotId"))
    }

    /**
     * Renders one swap patch per execution provider and reports what each one actually did.
     *
     * Why a benchmark and not a metadata read: ONNX Runtime's Java API never reports which
     * provider executed which node, so the only honest way to answer "is NNAPI really working
     * on this phone" is to force each provider, run identical work, and compare. A provider
     * that silently fell back to CPU shows up as a time indistinguishable from CPU.
     *
     * Sessions are rebuilt per provider and the previous set is closed first: holding an NNAPI
     * session while opening a second one is the documented way to get a silent fallback.
     *
     * The user's provider setting is restored afterwards, always, including on failure.
     */
    /** Deletes the cached optimised graphs. The next load rebuilds them. */
    fun clearOrtCache(context: Context): Map<String, Any> = synchronized(lock) {
        val dir = File(context.filesDir, "ort_cache")
        var files = 0
        var bytes = 0L
        dir.listFiles()?.forEach { f ->
            bytes += f.length()
            if (f.delete()) files++
        }
        // Sessions built from a now-missing cache file are fine, but drop them so the next
        // render starts from a clean graph rather than a half-remembered one.
        closeAllSessionsLocked()
        mapOf("ok" to true, "files" to files, "bytes" to bytes)
    }

    /** Closes and reopens every session in place, keeping the current settings. */
    fun reloadSessions(context: Context): Map<String, Any> = synchronized(lock) {
        appCtx = context.applicationContext
        closeAllSessionsLocked()
        openedTier.clear()
        syncSettingsLocked(context.applicationContext)
        mapOf("ok" to true, "label" to executionModeLabel)
    }

    fun benchmarkProviders(context: Context, bmp: Bitmap, kps: FloatArray): Map<String, Any> =
        synchronized(lock) {
            val ctx = context.applicationContext
            appCtx = ctx
            val settings = AppSettings.load(ctx)
            val savedMode = lastAccelMode
            val savedXnn = lastXnnpackThreads
            val savedFp16 = lastNnapiFp16
            val savedStrict = lastNnapiStrict
            val results = mutableListOf<Map<String, Any>>()
            try {
                // 2 threads for every tier so the comparison is about the provider, not the
                // thread count.
                lastThreadCount = 2
                lastXnnpackThreads = 2
                for (tier in listOf("neon", "xnnpack", "nnapi")) {
                    closeAllSessionsLocked()
                    openedTier.clear()
                    lastAccelMode = tier
                    // No fallback during measurement: a tier that cannot open must fail
                    // loudly rather than report CPU numbers under its own label.
                    strictProvider = true
                    lastTierError = null
                    val row = mutableMapOf<String, Any>("tier" to tier)
                    val t0 = System.nanoTime()
                    try {
                        val loaded = prepareMultiSourceEmbedding(
                            listOf(bmp to kps), emptyList()
                        )
                        if (loaded != true) {
                            row["ok"] = false
                            row["error"] = "Embedding preparation failed on this provider."
                            results.add(row)
                            continue
                        }
                        // Warm once, then measure. First-run cost is session creation, which
                        // is not what the user feels during a render.
                        runSwapPatch(bmp, kps, 1.0f, false, "auto", "auto")
                        val t1 = System.nanoTime()
                        var ms = 0.0
                        var runs = 0
                        // Each sample is kept. A mean hides the shape of the distribution, and
                        // the shape is the diagnosis: a first call several times slower than
                        // its successors means one-off setup is inside the measurement, which
                        // would inflate the average and make every provider look identical.
                        val samples = mutableListOf<Double>()
                        repeat(3) {
                            val a = System.nanoTime()
                            val patch = runSwapPatch(bmp, kps, 1.0f, false, "auto", "auto")
                            if (patch != null) {
                                val one = (System.nanoTime() - a) / 1_000_000.0
                                ms += one
                                runs++
                                samples.add(one)
                            }
                        }
                        row["ok"] = runs > 0
                        row["swapMs"] = if (runs > 0) ms / runs else -1.0
                        row["samples"] = samples
                        // Median is the honest headline when the first sample is poisoned by
                        // setup: it is the number a user actually feels on frames 2..n.
                        row["medianMs"] = if (samples.isNotEmpty()) {
                            samples.sorted()[samples.size / 2]
                        } else -1.0
                        row["stages"] = lastStages
                        row["setupMs"] = (t1 - t0) / 1_000_000.0
                        row["openedTier"] = openedTier.values.toSet().joinToString(",")
                        row["providerLabel"] = executionModeLabel
                        if (runs == 0) row["error"] = "Swap returned nothing on this provider."
                    } catch (t: Throwable) {
                        row["ok"] = false
                        row["error"] = lastTierError
                            ?: "${t.javaClass.simpleName}: ${t.message ?: "failed"}"
                        AppLogger.log(ctx, "SELFTEST", "tier=$tier threw ${t.javaClass.simpleName}")
                    }
                    if (row["ok"] != true && row["error"] == null) {
                        row["error"] = lastTierError ?: "Provider did not open."
                    }
                    results.add(row)
                }
            } finally {
                strictProvider = false
                // Restore the real configuration no matter how the loop ended.
                lastAccelMode = savedMode
                lastXnnpackThreads = savedXnn
                lastNnapiFp16 = savedFp16
                lastNnapiStrict = savedStrict
                lastThreadCount = settings.onnxThreads
                closeAllSessionsLocked()
                openedTier.clear()
                syncSettingsLocked(ctx)
            }
            mapOf(
                "ok" to true,
                "results" to results,
                "summary" to summarizeBenchmark(results),
                // Environment fingerprint. Without this a stored record cannot be compared to
                // a later one: a difference could be the provider, the build, the GPU path or
                // the mask size, and none of them would be attributable.
                "gpuProfile" to runCatching { NativeEngine.nativeGetGpuProfile() }
                    .getOrDefault("Unknown"),
                "versionName" to (runCatching {
                    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
                }.getOrNull() ?: "?"),
                "versionCode" to (runCatching {
                    val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                    @Suppress("DEPRECATION")
                    pi.versionCode
                }.getOrDefault(0))
            )
        }

    /**
     * Turns the raw rows into one sentence that states a conclusion rather than dumping numbers.
     *
     * The threshold is deliberately generous: on the same phone, the same model and the same
     * thread count, two runs of a different provider will not differ by 5% unless something
     * real changed. Anything inside that is reported as "same speed as CPU", which is exactly
     * what a silent CPU fallback looks like.
     */
    /**
     * Cosine similarity between the blended identity embedding at [weight] and the source
     * embedding, or null when the pair cannot be computed.
     *
     * Recorded at the same point runSwapPatch builds it, so the number describes the vector
     * that was actually sent to the swapper rather than a reconstruction of it.
     */
    fun blendScore(weight: Float): Double? = synchronized(lock) {
        // Both vectors must come from the same patch. Using the module-level source cache
        // compared a previous render's identity with this render's blend, which is why the
        // scores came out negative and meaningless.
        val src = lastSourceEmb?.takeIf { it.size == 512 } ?: return null
        val blend = lastBlendedEmb?.takeIf { it.size == 512 } ?: return null
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in 0 until 512) {
            dot += src[i] * blend[i]
            na += src[i] * src[i]
            nb += blend[i] * blend[i]
        }
        if (na <= 0.0 || nb <= 0.0) return null
        dot / (kotlin.math.sqrt(na) * kotlin.math.sqrt(nb))
    }

    /**
     * Opens a session per provider and reports whether the provider itself initialised.
     *
     * The timed benchmark cannot tell "provider refused to initialise" from "provider opened
     * but the model produced nothing", because both surface as a failure on the same row.
     * This does the smallest possible thing per provider — open a session on the smallest
     * installed model and close it — and records the exact exception text.
     */
    fun probeProviders(context: Context): List<Map<String, Any>> = synchronized(lock) {
        appCtx = context.applicationContext
        val ctx = context.applicationContext
        val ortEnv = env ?: OrtEnvironment.getEnvironment().also { env = it }
        val probeFile = ModelHubManager.resolveInstalledFile(ctx, "xseg_1")
            ?: ModelHubManager.resolveInstalledFile(ctx, "bisenet")
            ?: ModelHubManager.resolveInstalledFile(ctx, "arcface")
        val out = mutableListOf<Map<String, Any>>()
        if (probeFile == null) {
            return listOf(mapOf(
                "tier" to "all",
                "ok" to false,
                "error" to "No installed model to probe with."
            ))
        }
        val savedMode = lastAccelMode
        val savedStrict = strictProvider
        try {
            strictProvider = true
            for (tier in listOf("neon", "xnnpack", "nnapi")) {
                lastAccelMode = tier
                val row = mutableMapOf<String, Any>("tier" to tier)
                val t0 = System.nanoTime()
                try {
                    val opts = buildSessionOptions(tier, 2)
                    try {
                        val sess = ortEnv.createSession(probeFile.absolutePath, opts)
                        sess.close()
                        row["ok"] = true
                        row["provider"] = executionModeLabel
                    } finally {
                        try { opts.close() } catch (_: Throwable) {}
                    }
                } catch (t: Throwable) {
                    row["ok"] = false
                    row["error"] = "${t.javaClass.simpleName}: ${t.message ?: "no message"}"
                }
                row["openMs"] = (System.nanoTime() - t0) / 1_000_000.0
                out.add(row)
            }
        } finally {
            lastAccelMode = savedMode
            strictProvider = savedStrict
        }
        @Suppress("UNCHECKED_CAST")
        out
    }

    /**
     * Runs one swap per provider with ORT profiling enabled and reports which provider
     * executed which nodes.
     *
     * Every conclusion drawn from total frame times so far has been wrong, because a total
     * cannot say whether the accelerator received any work. The trace can: ORT records each
     * node execution with the provider that ran it and how long it took.
     *
     * Deliberately one provider at a time with sessions rebuilt in between, the same way the
     * timed benchmark works, so the trace describes one configuration rather than a mixture.
     */
    fun profileProviders(
        context: Context,
        bmp: Bitmap,
        kps: FloatArray
    ): List<Map<String, Any?>> = synchronized(lock) {
        appCtx = context.applicationContext
        val settings = AppSettings.load(context.applicationContext)
        val savedMode = lastAccelMode
        val savedStrict = strictProvider
        val results = mutableListOf<Map<String, Any?>>()
        try {
            lastThreadCount = 2
            lastXnnpackThreads = 2
            for (tier in listOf("neon", "xnnpack", "nnapi")) {
                closeAllSessionsLocked()
                openedTier.clear()
                lastAccelMode = tier
                strictProvider = true
                lastTierError = null
                val row = mutableMapOf<String, Any?>("tier" to tier)
                try {
                    val loaded = prepareMultiSourceEmbedding(listOf(bmp to kps), emptyList())
                    if (loaded != true) {
                        row["ok"] = false
                        row["error"] = "Embedding preparation failed on this provider."
                        results.add(row)
                        continue
                    }
                    // Warm once WITHOUT profiling so the first-run costs (graph load,
                    // optimisation, shader init) stay out of the trace.
                    runSwapPatch(bmp, kps, 1.0f, false, "auto", "auto")

                    // Then throw those sessions away. This is the ordering that broke the
                    // first tier: profiling is a session-creation option, so enabling it
                    // after sessions already exist meant no session was ever created with it
                    // and neon reported "Profiler did not produce a trace". Closing first
                    // forces the traced run below to rebuild every model with profiling on.
                    closeAllSessionsLocked()
                    openedTier.clear()

                    val tracePrefix = runCatching {
                        val f = File(appCtx!!.filesDir, "ort_trace_$tier")
                        if (f.exists()) f.delete()
                        // ORT appends its own timestamp and extension to the prefix.
                        f.absolutePath
                    }.getOrNull()
                    enableSessionProfiling(tracePrefix)

                    val patch = runSwapPatch(bmp, kps, 1.0f, false, "auto", "auto")
                    row["ok"] = patch != null
                    if (patch == null) {
                        row["error"] = lastTierError ?: "Swap returned nothing under profiling."
                        results.add(row)
                        continue
                    }
                    val traceJson = runCatching { endSessionProfiling() }.getOrNull()
                    if (traceJson.isNullOrBlank()) {
                        row["error"] = "Profiler did not produce a trace."
                    } else {
                        val parsed = OnnxProfiler.parse(traceJson)
                        row["profiler"] = mapOf(
                            "summary" to OnnxProfiler.summarise(parsed),
                            "ok" to parsed.ok,
                            "nodeCount" to parsed.nodeCount,
                            "totalNodeMs" to parsed.totalNodeMs,
                            "setupMs" to parsed.totalSetupMs,
                            "dominant" to parsed.dominantProvider,
                            "providers" to parsed.providers.map {
                                mapOf(
                                    "provider" to it.provider,
                                    "nodes" to it.nodes,
                                    "ms" to it.totalMs,
                                    "share" to it.share
                                )
                            },
                            "slowest" to parsed.slowest.map {
                                mapOf("op" to it.opName, "provider" to it.provider, "ms" to it.ms)
                            },
                            "byModel" to parsed.byModel.map {
                                mapOf(
                                    "slot" to it.slot,
                                    "nodes" to it.nodes,
                                    "ms" to it.totalMs,
                                    "share" to it.share
                                )
                            },
                            "modelSplit" to OnnxProfiler.modelSplit(parsed)
                        )
                        row["ok"] = parsed.ok
                        if (!parsed.ok) row["error"] = parsed.error ?: "Profiler returned no provider data."
                    }
                } catch (t: Throwable) {
                    row["ok"] = false
                    row["error"] = lastTierError
                        ?: "${t.javaClass.simpleName}: ${t.message ?: "failed"}"
                }
                results.add(row)
            }
        } finally {
            strictProvider = savedStrict
            lastAccelMode = savedMode
            lastThreadCount = settings.onnxThreads
            closeAllSessionsLocked()
        }
        results
    }

    /**
     * Traced sessions, keyed by model slot.
     *
     * More than one model runs per swap, and ORT keeps a separate trace per session. One
     * field was not enough: it recorded whichever model opened last and dropped the others.
     */
    private val profiledSessions = java.util.Collections.synchronizedMap(
        LinkedHashMap<String, OrtSession>()
    )

    /**
     * Turns profiling on for the next session this engine builds.
     *
     * ORT takes the profile name at session creation, so the flag is held and applied in
     * openSessionLocked rather than toggled on an existing session.
     */
    fun enableSessionProfiling(prefix: String?) {
        synchronized(lock) { pendingProfilePrefix = prefix }
    }

    /**
     * Ends the trace on every profiled session and merges their traces into one array.
     *
     * Merging happens here rather than in the parser because ORT hands back one document per
     * session and the events carry no model label of their own. Each event is tagged with
     * the slot it came from before being merged, which is the only way a slow operation can
     * later be attributed to the swapper rather than the masker.
     *
     * Returns null when no session was profiled, so the caller can say "not attributed"
     * instead of phrasing an empty result as a zero.
     */
    fun endSessionProfiling(): String? = synchronized(lock) {
        val snapshot = synchronized(profiledSessions) {
            val copy = profiledSessions.toMap()
            profiledSessions.clear()
            copy
        }
        if (snapshot.isEmpty()) return null
        val events = StringBuilder("[")
        var wrote = 0
        for ((slot, sess) in snapshot) {
            val text = try {
                val path = sess.endProfiling()
                runCatching { File(path).readText() }.getOrNull()
                    ?: runCatching { File("$path.json").readText() }.getOrNull()
            } catch (_: Throwable) {
                null
            } ?: continue
            val array = runCatching { org.json.JSONArray(text) }.getOrNull() ?: continue
            for (i in 0 until array.length()) {
                val e = array.optJSONObject(i) ?: continue
                // Tag with the model slot. args is where ORT keeps everything else, and the
                // merge is the last point where the slot is still known.
                val args = e.optJSONObject("args") ?: org.json.JSONObject()
                args.put("nr_slot", slot)
                e.put("args", args)
                if (wrote > 0) events.append(',')
                events.append(e.toString())
                wrote++
            }
        }
        events.append("]")
        if (wrote == 0) null else events.toString()
    }

    /** Result of a mask-only pass, for the inspector. */
    data class MaskOnly(val mask: ByteBuffer, val maskerId: String, val ms: Double)

    /**
     * Runs just the masker, for diagnostics.
     *
     * Separate from runSwapPatch because the inspector must not require a swapper, an
     * embedding or a rendered patch: it answers "what does the masker see" on its own, with
     * nothing else able to fail first.
     */
    fun runMaskOnly(
        context: Context,
        frame: Bitmap,
        kps5: FloatArray,
        preferredMasker: String
    ): MaskOnly? = synchronized(lock) {
        appCtx = context.applicationContext
        val ortEnv = env ?: OrtEnvironment.getEnvironment().also { env = it }
        val maskerId = resolveMasker(preferredMasker) ?: return null
        val (buf, ms) = runMaskerCachedLocked(ortEnv, frame, kps5, maskerId)
        if (buf == null) return null
        MaskOnly(buf, maskerId, ms.toDouble())
    }

    /** Stage breakdown from the most recent swap patch. Empty until one has run. */
    fun lastStageTimings(): Map<String, Any> = synchronized(lock) { lastStages }

    internal fun summarizeBenchmark(rows: List<Map<String, Any>>): String {
        if (rows.isEmpty()) return "Self-test produced no results."
        val byTier = rows.associateBy { it["tier"].toString() }
        val cpu = (byTier["neon"]?.get("swapMs") as? Double) ?: -1.0
        val parts = mutableListOf<String>()
        for (tier in listOf("neon", "xnnpack", "nnapi")) {
            val row = byTier[tier] ?: continue
            val label = when (tier) {
                "neon" -> "CPU"
                "xnnpack" -> "XNNPACK"
                else -> "NNAPI"
            }
            if (row["ok"] != true) {
                val why = (row["error"] as? String)?.takeIf { it.isNotBlank() }
                parts.add("$label did not run${if (why != null) " ($why)" else ""}")
                continue
            }
            val ms = (row["swapMs"] as? Double) ?: -1.0
            if (cpu <= 0 || tier == "neon") {
                parts.add("$label ${"%.1f".format(ms)} ms")
                continue
            }
            val delta = (ms - cpu) / cpu * 100.0
            parts.add(
                when {
                    delta < -5.0 -> "$label ${"%.1f".format(ms)} ms, ${"%.0f".format(-delta)}% faster than CPU"
                    delta > 5.0 -> "$label ${"%.1f".format(ms)} ms, ${"%.0f".format(delta)}% slower than CPU"
                    else -> "$label ${"%.1f".format(ms)} ms, no better than CPU (likely a CPU fallback)"
                }
            )
        }
        // Append the stage split for the fastest tier that ran. This line is what the user
        // actually reads, and the separate comparison card was never reached on device.
        val fastest = rows
            .filter { it["ok"] == true }
            .minByOrNull { (it["medianMs"] as? Number)?.toDouble() ?: Double.MAX_VALUE }
        val stages = fastest?.get("stages") as? Map<*, *>
        if (stages != null) {
            val run = (stages["run"] as? Number)?.toDouble() ?: -1.0
            val warp = (stages["warp"] as? Number)?.toDouble() ?: -1.0
            val mask = (stages["mask"] as? Number)?.toDouble() ?: -1.0
            val total = (stages["swapTotal"] as? Number)?.toDouble() ?: -1.0
            if (total > 0 && run > 0) {
                parts.add(
                    "inside one frame: warp ${"%.0f".format(warp)} ms, " +
                        "swapper ${"%.0f".format(run)} ms, mask ${"%.0f".format(mask)} ms, " +
                        "total ${"%.0f".format(total)} ms"
                )
                // Only judge when the swapper was actually timed. Zero timers mean "not measured",
                // not "cheap".
                if (run / total < 0.5) {
                    parts.add("the model is not the bottleneck")
                } else {
                    parts.add("the model is the bottleneck")
                }
            } else if (total > 0) {
                parts.add("stage split unavailable for this swapper")
            }
        }
        return parts.joinToString("; ") + "."
    }

    private fun ensureSlotLocked(slotId: String, current: OrtSession?, nThreads: Int): OrtSession? {
        val ctx = appCtx ?: return null
        if (env == null) env = OrtEnvironment.getEnvironment()
        val file = ModelHubManager.resolveInstalledFile(ctx, slotId)
        val newPath = file?.absolutePath
        if (newPath == null) {
            closeSlotLocked(slotId)
            return null
        }
        if (current != null && loadedPaths[slotId] == newPath) return current
        closeSlotLocked(slotId)
        return try {
            val s = openSessionLocked(slotId, file, nThreads)
            loadedPaths[slotId] = newPath
            s
        } catch (_: Throwable) {
            null
        }
    }

    private fun ensureArcLocked(): OrtSession? {
        arcSession = ensureSlotLocked("arcface", arcSession, lastThreadCount)
        return arcSession
    }

    private fun ensureCrossHifiLocked(): OrtSession? {
        crossHifiSession = ensureSlotLocked("crossface", crossHifiSession, 2)
        return crossHifiSession
    }

    private fun ensureCrossSimLocked(): OrtSession? {
        crossSimSession = ensureSlotLocked("crossface_simswap", crossSimSession, 2)
        return crossSimSession
    }

    private fun ensureSwapperLocked(swapperId: String): Boolean {
        return when (swapperId) {
            "hyperswap_1a" -> {
                closeSlotLocked("crossface")
                closeSlotLocked("hififace")
                closeSlotLocked("crossface_simswap")
                closeSlotLocked("simswap_256")
                hyperSession = ensureSlotLocked("hyperswap_1a", hyperSession, lastThreadCount)
                hyperSession != null
            }
            "simswap_256" -> {
                closeSlotLocked("crossface")
                closeSlotLocked("hififace")
                closeSlotLocked("hyperswap_1a")
                ensureCrossSimLocked()
                simSession = ensureSlotLocked("simswap_256", simSession, lastThreadCount)
                crossSimSession != null && simSession != null
            }
            else -> {
                closeSlotLocked("hyperswap_1a")
                closeSlotLocked("crossface_simswap")
                closeSlotLocked("simswap_256")
                ensureCrossHifiLocked()
                hifiSession = ensureSlotLocked("hififace", hifiSession, lastThreadCount)
                crossHifiSession != null && hifiSession != null
            }
        }
    }

    /**
     * Builds session options for one provider.
     *
     * Extracted so the provider probe and a real render use exactly the same configuration -
     * a probe that builds options differently would be testing something else.
     */
    private fun buildSessionOptions(
        mode: String,
        threads: Int,
        cacheFile: File? = null
    ): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            if (lastUseOrtCache && cacheFile != null) {
                try {
                    setOptimizedModelFilePath(cacheFile.absolutePath)
                } catch (_: Throwable) {}
            }
            // Profiling is a session-creation option in ORT's Java API. Applied here so the
            // trace starts at the first node rather than after a session already exists.
            pendingProfilePrefix?.let { prefix ->
                try {
                    enableProfiling(prefix)
                } catch (_: Throwable) {}
            }
            when (mode) {
                "xnnpack" -> addXnnpack(mapOf("intra_op_num_threads" to lastXnnpackThreads.toString()))
                "nnapi" -> {
                    val flags = EnumSet.noneOf(NNAPIFlags::class.java)
                    if (lastNnapiNchw) flags.add(NNAPIFlags.USE_NCHW)
                    if (lastNnapiFp16) flags.add(NNAPIFlags.USE_FP16)
                    if (lastNnapiStrict) flags.add(NNAPIFlags.CPU_DISABLED)
                    addNnapi(flags)
                }
            }
        }

    private fun ensureMaskerLocked(maskerId: String): OrtSession? {
        return when (maskerId) {
            "xseg_1" -> {
                closeSlotLocked("bisenet")
                closeSlotLocked("bisenet_r34")
                xsegSession = ensureSlotLocked("xseg_1", xsegSession, lastThreadCount)
                xsegSession
            }
            "bisenet_r34" -> {
                closeSlotLocked("xseg_1")
                closeSlotLocked("bisenet")
                bisenet34Session = ensureSlotLocked("bisenet_r34", bisenet34Session, lastThreadCount)
                bisenet34Session
            }
            else -> {
                closeSlotLocked("xseg_1")
                closeSlotLocked("bisenet_r34")
                bisenet18Session = ensureSlotLocked("bisenet", bisenet18Session, lastThreadCount)
                bisenet18Session
            }
        }
    }

    private fun ensureRestorerLocked(restorerId: String): OrtSession? {
        return when (restorerId) {
            "gfpgan_14" -> {
                closeSlotLocked("gpen")
                closeSlotLocked("gpen_512")
                gfpganSession = ensureSlotLocked("gfpgan_14", gfpganSession, lastThreadCount)
                gfpganSession
            }
            "gpen_512" -> {
                closeSlotLocked("gfpgan_14")
                closeSlotLocked("gpen")
                gpen512Session = ensureSlotLocked("gpen_512", gpen512Session, lastThreadCount)
                gpen512Session
            }
            else -> {
                closeSlotLocked("gfpgan_14")
                closeSlotLocked("gpen_512")
                gpen256Session = ensureSlotLocked("gpen", gpen256Session, lastThreadCount)
                gpen256Session
            }
        }
    }

    private fun closeAllSessionsLocked() {
        loadedPaths.clear()
        // Traced sessions are the same sessions; closing them without dropping the map would
        // leave dangling handles that endSessionProfiling would later try to read.
        synchronized(profiledSessions) { profiledSessions.clear() }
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

    fun releaseHeavySessions(keepEmbedder: Boolean = false) = synchronized(lock) {
        if (!keepEmbedder) {
            closeSlotLocked("arcface")
        }
        closeSlotLocked("crossface")
        closeSlotLocked("hififace")
        closeSlotLocked("hyperswap_1a")
        closeSlotLocked("crossface_simswap")
        closeSlotLocked("simswap_256")
        closeSlotLocked("bisenet")
        closeSlotLocked("bisenet_r34")
        closeSlotLocked("xseg_1")
        closeSlotLocked("gpen")
        closeSlotLocked("gpen_512")
        closeSlotLocked("gfpgan_14")
        closeSlotLocked("span_x4")
        cachedOccKey = 0L
        cachedOccMask256 = null
        hasValidOccBuf = false
    }

    fun activeCapabilities(): Map<String, Any> = mapOf(
        "ready" to isReady,
        "hasHifi" to hasHifi,
        "hasHyper" to hasHyper,
        "hasSim" to hasSim,
        "hasMasker" to hasMasker,
        "hasBiSeNet" to (hasOnDisk("bisenet") || hasOnDisk("bisenet_r34")),
        "hasXSeg" to hasOnDisk("xseg_1"),
        "hasRestorer" to hasRestorer,
        "hasGpen" to (hasOnDisk("gpen") || hasOnDisk("gpen_512")),
        "hasGfpgan" to hasOnDisk("gfpgan_14"),
        "hasUpscaler" to hasUpscaler,
        "executionMode" to executionModeLabel,
        // slot -> the tier that actually created that session. Empty until a slot loads.
        // This is the evidence that distinguishes "user picked NEON" from "XNNPACK threw and
        // we fell back", which nothing in the app could answer before.
        "openedTiers" to openedTier.toMap()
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
        val arc = ensureArcLocked() ?: return false
        val ortEnv = env ?: return false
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
        // The cache key must include the provider. It did not, and the benchmark ran
        // prepareMultiSourceEmbedding once per tier with the same bitmap and the same
        // landmarks - so tier 2 and tier 3 hit the cache from tier 1 and did no inference
        // work at all. That is why three providers reported times within 4% of each other
        // across two different builds: two of them were measuring a cache hit.
        key = key * 31L + lastAccelMode.hashCode().toLong()
        key = key * 31L + lastThreadCount.toLong()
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
        cachedHifiEmb = null
        cachedSimEmb = null
        cachedSourceKey = key
        lastArcFaceMs = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()
        return true
    }

    fun getRawEmbeddingCopy(): FloatArray? = synchronized(lock) {
        cachedRawNormEmb?.copyOf()
    }

    fun prepareEmbeddingDirectly(rawNorm512: FloatArray): Boolean = synchronized(lock) {
        if (appCtx == null) return false
        if (rawNorm512.size != 512) return false
        val rawNorm = l2Normalize(rawNorm512)
        cachedRawNormEmb = rawNorm
        cachedHifiEmb = null
        cachedSimEmb = null
        cachedSourceKey = rawNorm.contentHashCode().toLong()
        true
    }

    /**
     * Face lock diagnostic. Runs ArcFace once on a blank test face and names the first step that fails,
     * so the picker can say why identity is unavailable instead of guessing. Returns "ok" when it works.
     */
    fun arcFaceStatus(context: Context): String = synchronized(lock) {
        val ctx = context.applicationContext
        appCtx = ctx
        val file = ModelHubManager.resolveInstalledFile(ctx, "arcface")
            ?: return@synchronized "ArcFace file not found on disk"
        val ortEnv = try {
            env ?: OrtEnvironment.getEnvironment().also { env = it }
        } catch (t: Throwable) {
            return@synchronized "ONNX runtime: ${t.javaClass.simpleName}: ${t.message?.take(160)}"
        }
        val sess = try {
            openSessionLocked("arcface", file, 2)
        } catch (t: Throwable) {
            return@synchronized "session open: ${t.javaClass.simpleName}: ${t.message?.take(160)}"
        }
        try {
            val test = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
            val kps = floatArrayOf(88f, 112f, 168f, 112f, 128f, 150f, 98f, 190f, 158f, 190f)
            val raw = extractRawArcFaceLocked(ortEnv, sess, test, kps)
            test.recycle()
            if (raw == null) "face alignment returned nothing" else "ok"
        } catch (t: Throwable) {
            "run: ${t.javaClass.simpleName}: ${t.message?.take(160)}"
        } finally {
            runCatching { sess.close() }
        }
    }

    fun extractNormalizedEmbedding(bmp: Bitmap, kps5: FloatArray): FloatArray? = synchronized(lock) {
        val arc = ensureArcLocked() ?: return null
        val ortEnv = env ?: return null
        val raw = extractRawArcFaceLocked(ortEnv, arc, bmp, kps5) ?: return null
        l2Normalize(raw)
    }

    fun prepareWeightedSourceEmbedding(
        weightedSources: List<Triple<Bitmap, FloatArray, Float>>
    ): Boolean = synchronized(lock) {
        val arc = ensureArcLocked() ?: return false
        val ortEnv = env ?: return false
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
        cachedHifiEmb = null
        cachedSimEmb = null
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
        val arc = ensureArcLocked() ?: return null
        val ortEnv = env ?: return null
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

    fun resolveSwapperId(preferred: String): String? = resolveSwapper(preferred)

    fun resolveMaskerId(preferred: String): String? = resolveMasker(preferred)

    fun resolveRestorerId(preferred: String): String? = resolveRestorer(preferred)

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
            "xseg_1" -> if (hasOnDisk("xseg_1")) "xseg_1" else resolveMasker("auto")
            "bisenet_r34" -> if (hasOnDisk("bisenet_r34")) "bisenet_r34" else resolveMasker("auto")
            "bisenet" -> if (hasOnDisk("bisenet")) "bisenet" else resolveMasker("auto")
            else -> when {
                hasOnDisk("xseg_1") -> "xseg_1"
                hasOnDisk("bisenet_r34") -> "bisenet_r34"
                hasOnDisk("bisenet") -> "bisenet"
                else -> null
            }
        }
    }

    private fun resolveRestorer(preferred: String): String? {
        return when (preferred) {
            "gfpgan_14" -> if (hasOnDisk("gfpgan_14")) "gfpgan_14" else resolveRestorer("auto")
            "gpen_512" -> if (hasOnDisk("gpen_512")) "gpen_512" else resolveRestorer("auto")
            "gpen" -> if (hasOnDisk("gpen")) "gpen" else resolveRestorer("auto")
            else -> when {
                hasOnDisk("gfpgan_14") -> "gfpgan_14"
                hasOnDisk("gpen_512") -> "gpen_512"
                hasOnDisk("gpen") -> "gpen"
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
        // Includes the provider for the same reason as the embedding key: during a benchmark
        // every tier processes an identical bitmap with identical landmarks, so without this
        // the mask would be produced once and reused, and two of the three providers would
        // report a cache hit as a mask inference.
        val occKey = (System.identityHashCode(dstBmp).toLong() shl 32) xor
            (dstKps5.contentHashCode().toLong() and 0xffffffffL) xor
            (maskerId.hashCode().toLong() shl 8) xor
            (lastAccelMode.hashCode().toLong() shl 20)

        val cached = cachedOccMask256
        // Video reuses mutable Bitmap objects for different frames. Their identity
        // and landmarks can match even when their pixels (and occlusion) changed.
        // An identity-based cache hit is safe only for an immutable bitmap.
        if (!dstBmp.isMutable && occKey == cachedOccKey && cached != null) {
            occMask256Buf.clear()
            occMask256Buf.asFloatBuffer().put(cached)
            occMask256Buf.rewind()
            return occMask256Buf to 0f
        }

        val tb0 = System.nanoTime()
        val maskArr = FloatArray(256 * 256)
        var ok = false
        val maskerSess = ensureMaskerLocked(maskerId) ?: return null to 0f

        if (maskerId == "xseg_1") {
            val xs = maskerSess
            xsegInputBuf256.clear()
            // The session declares what it accepts; asking it is the only safe source. The
            // 128 crop assumed XSeg was fully convolutional at any size, which is false: its
            // input is fixed at 256, and feeding 128 produced ORT_INVALID_ARGUMENT on every
            // mask call, breaking occlusion in the Studio swap as well.
            val declaredSize = run {
                val n = xs.inputNames.firstOrNull() ?: return@run 256
                val inf = xs.inputInfo[n]?.info as? TensorInfo ?: return@run 256
                val dims = inf.shape
                val h = dims.getOrNull(2) ?: 256L
                val w = dims.getOrNull(3) ?: 256L
                if (h in 32..1024 && w in 32..1024) h.toInt() else 256
            }
            if (XSEG_INPUT_SIZE != declaredSize) {
                appCtx?.let { AppLogger.log(it, "XSEG", "ignoring XSEG_INPUT_SIZE=$XSEG_INPUT_SIZE; model wants $declaredSize") }
            }
            val xsegSize = declaredSize
            if (NativeEngine.nativeWarpAlignedFace(dstBmp, dstKps5, xsegSize, 6, xsegInputBuf256, null)) {
                xsegInputBuf256.rewind()
                val inName = xs.inputNames.firstOrNull() ?: "in_face:0"
                val info = xs.inputInfo[inName]?.info as? TensorInfo
                val isNhwc = info != null && info.shape.size == 4 && info.shape[1] == xsegSize.toLong()
                val tensor = if (isNhwc) {
                    // Transpose NCHW -> NHWC [1, S, S, 3]
                    val plane = xsegSize * xsegSize
                    val nchw = FloatArray(3 * plane)
                    xsegInputBuf256.asFloatBuffer().get(nchw)
                    val nhwc = FloatArray(3 * plane)
                    for (p in 0 until plane) {
                        nhwc[p * 3 + 0] = nchw[p]
                        nhwc[p * 3 + 1] = nchw[plane + p]
                        nhwc[p * 3 + 2] = nchw[plane * 2 + p]
                    }
                    createFloatOrFp16Tensor(
                        ortEnv, xs, inName, FloatBuffer.wrap(nhwc),
                        longArrayOf(1, xsegSize.toLong(), xsegSize.toLong(), 3)
                    )
                } else {
                    createFloatOrFp16Tensor(
                        ortEnv, xs, inName, xsegInputBuf256.asFloatBuffer(),
                        longArrayOf(1, 3, xsegSize.toLong(), xsegSize.toLong())
                    )
                }
                tensor.use { xt ->
                    xs.run(mapOf(inName to xt)).use { xRes ->
                        val src = FloatArray(xsegSize * xsegSize)
                        readTensorAsFloats(xRes[0] as OnnxTensor, src, src.size)
                        for (i in src.indices) src[i] = src[i].coerceIn(0f, 1f)
                        resampleMaskSquare(src, xsegSize, maskArr)
                        ok = true
                    }
                }
            }
        } else {
            val bis = maskerSess
            run {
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
                            reduceFaceClassLogits2x(logitsArr, 512, 512, maskArr)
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
        val swapperId = resolveSwapper(preferredSwapper) ?: return null
        if (!ensureSwapperLocked(swapperId)) return null
        val ortEnv = env ?: return null
        val arc = if (identityBlend < 0.99f) ensureArcLocked() else arcSession

        val baseEmb = if (rawNormSourceEmb != null && rawNormSourceEmb.size == 512) {
            when (swapperId) {
                "hyperswap_1a" -> l2Normalize(rawNormSourceEmb)
                "simswap_256" -> crossSimSession?.let { convertAndNormalizeLocked(ortEnv, it, rawNormSourceEmb) } ?: l2Normalize(rawNormSourceEmb)
                else -> crossHifiSession?.let { convertAndNormalizeLocked(ortEnv, it, rawNormSourceEmb) } ?: l2Normalize(rawNormSourceEmb)
            }
        } else {
            val rawCached = cachedRawNormEmb ?: return null
            when (swapperId) {
                "hyperswap_1a" -> rawCached
                "simswap_256" -> cachedSimEmb ?: crossSimSession?.let { convertAndNormalizeLocked(ortEnv, it, rawCached).also { c -> cachedSimEmb = c } }
                else -> cachedHifiEmb ?: crossHifiSession?.let { convertAndNormalizeLocked(ortEnv, it, rawCached).also { c -> cachedHifiEmb = c } }
            }
        } ?: return null

        lastSourceEmb = baseEmb
        lastBlendedEmb = null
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
                    .also { lastBlendedEmb = it }
            } else baseEmb
        } else baseEmb

        val t0 = System.nanoTime()
        val mats12 = FloatArray(12)
        // Stage timings. One total number has been unable to say where the time goes, and
        // three separate explanations have been wrong. These measure each part of one patch
        // so the next report names the stage instead of being another guess.
        var warpMs = 0.0
        var prepMs = 0.0
        var runMs = 0.0
        var readMs = 0.0

        when (swapperId) {
            "hyperswap_1a" -> {
                val hyper = hyperSession ?: return null
                swapTargetBuf256.clear()
                val tw = System.nanoTime()
                if (!NativeEngine.nativeWarpAlignedFace(dstBmp, dstKps5, 256, 2, swapTargetBuf256, mats12)) return null
                warpMs = (System.nanoTime() - tw) / 1_000_000.0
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

        lastStages = mapOf(
            "warp" to warpMs,
            "prep" to prepMs,
            "run" to runMs,
            "read" to readMs,
            "swapTotal" to swapMs.toDouble(),
            "mask" to maskMs.toDouble(),
            "swapper" to swapperId,
            "masker" to preferredMasker
        )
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

    fun runSwapPatch(
        dstBmp: Bitmap,
        dstKps5: FloatArray,
        identityBlend: Float = 1.0f,
        useOcclusionMask: Boolean = true,
        preferredSwapper: String = "auto",
        preferredMasker: String = "auto"
    ): NeuralSwapPatch? = synchronized(lock) {
        val swapperId = resolveSwapper(preferredSwapper) ?: return null
        if (!ensureSwapperLocked(swapperId)) return null
        val ortEnv = env ?: return null
        val arc = if (identityBlend < 0.99f) ensureArcLocked() else arcSession

        val rawCached = cachedRawNormEmb ?: return null
        val baseEmb = when (swapperId) {
            "hyperswap_1a" -> rawCached
            "simswap_256" -> cachedSimEmb ?: crossSimSession?.let { convertAndNormalizeLocked(ortEnv, it, rawCached).also { c -> cachedSimEmb = c } }
            else -> cachedHifiEmb ?: crossHifiSession?.let { convertAndNormalizeLocked(ortEnv, it, rawCached).also { c -> cachedHifiEmb = c } }
        } ?: return null

        lastSourceEmb = baseEmb
        lastBlendedEmb = null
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
                    .also { lastBlendedEmb = it }
            } else baseEmb
        } else baseEmb

        val t0 = System.nanoTime()
        val mats12 = FloatArray(12)
        // Stage timings, same reason as in the raw-embedding path above.
        var warpMs = 0.0
        var prepMs = 0.0
        var runMs = 0.0
        var readMs = 0.0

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
                        val trun = System.nanoTime()
                        hyper.run(mapOf(tgtName to tTensor, srcName to sTensor)).use { res ->
                            runMs = (System.nanoTime() - trun) / 1_000_000.0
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
                        val trun = System.nanoTime()
                        sim.run(mapOf(tgtName to tTensor, srcName to sTensor)).use { res ->
                            runMs = (System.nanoTime() - trun) / 1_000_000.0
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
                // Build 122: this branch was never timed, so every stage read 0 and the self-test
                // wrongly said "the model is not the bottleneck".
                val tw = System.nanoTime()
                if (!NativeEngine.nativeWarpAlignedFace(dstBmp, dstKps5, 256, 1, swapTargetBuf256, mats12)) {
                    return null
                }
                warpMs = (System.nanoTime() - tw) / 1_000_000.0
                swapTargetBuf256.rewind()
                val names = hifi.inputNames
                val tgtName = names.firstOrNull { it.contains("target", true) } ?: "target"
                val srcName = names.firstOrNull { it.contains("source", true) } ?: "source"
                val tt = createFloatOrFp16Tensor(ortEnv, hifi, tgtName, swapTargetBuf256.asFloatBuffer(), longArrayOf(1, 3, 256, 256))
                val st = createFloatOrFp16Tensor(ortEnv, hifi, srcName, FloatBuffer.wrap(activeEmb), longArrayOf(1, 512))
                tt.use { tTensor ->
                    st.use { sTensor ->
                        val trun = System.nanoTime()
                        hifi.run(mapOf(tgtName to tTensor, srcName to sTensor)).use { res ->
                            runMs = (System.nanoTime() - trun) / 1_000_000.0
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

        lastStages = mapOf(
            "warp" to warpMs,
            "run" to runMs,
            "swapTotal" to swapMs.toDouble(),
            "mask" to maskMs.toDouble(),
            "swapper" to swapperId,
            "masker" to preferredMasker
        )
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
        val restorerId = resolveRestorer(preferredRestorer) ?: return 0f
        val session = ensureRestorerLocked(restorerId) ?: return 0f
        val ortEnv = env ?: return 0f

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
        val span = ensureSlotLocked("span_x4", spanSession, lastThreadCount)?.also { spanSession = it } ?: return null
        val ortEnv = env ?: return null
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

        closeSlotLocked("span_x4")
        return Bitmap.createBitmap(outPixels, outW, outH, Bitmap.Config.ARGB_8888)
    }

    fun release() = synchronized(lock) {
        cachedSourceKey = 0L
        cachedRawNormEmb = null
        cachedHifiEmb = null
        cachedSimEmb = null
        cachedOccKey = 0L
        cachedOccMask256 = null
        hasValidOccBuf = false
        closeAllSessionsLocked()
    }
}
