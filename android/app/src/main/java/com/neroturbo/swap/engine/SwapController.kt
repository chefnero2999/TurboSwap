package com.neroturbo.swap.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class SwapTuningParams(
    val skinMatch: Float = 0.94f,
    val relight: Float = 0.85f,
    val sharpness: Float = 1.0f,
    val feather: Float = 0.78f,
    val occlusion: Float = 0.85f,
    val poreTransfer: Float = 0.22f,
    val antiMosaic: Float = 0.65f
)

data class GenerateOptions(
    val hdRestore: Boolean = true,
    val keepOcclusion: Boolean = true,
    val identityBlend: Float = 1.0f,
    val skinMatch: Float = 0.94f,
    val relight: Float = 0.85f,
    val feather: Float = 0.78f,
    val antiMosaic: Float = 0.65f,
    val restoreStrength: Float = 0.72f,
    val swapAllFaces: Boolean = false,
    val upscale4x: Boolean = false,
    val maskExpand: Float = 0.0f,
    val gazePreserve: Float = 0.0f,
    val sourceWeights: List<Float> = emptyList()
)

data class SwapTelemetry(
    val mlKitMs: Float = 0f,
    val arcFaceMs: Float = 0f,
    val swapMs: Float = 0f,
    val maskMs: Float = 0f,
    val restoreMs: Float = 0f,
    val blendMs: Float = 0f,
    val encodeMs: Float = 0f,
    val totalMs: Float = 0f,
    val usedGpu: Boolean = false,
    val swapperId: String = "hififace",
    val executionMode: String = ""
) {
    fun toMap(): Map<String, Any> = mapOf(
        "mlKitMs" to mlKitMs.toDouble(),
        "arcFaceMs" to arcFaceMs.toDouble(),
        "hifiMs" to swapMs.toDouble(),
        "swapMs" to swapMs.toDouble(),
        "bisenetMs" to maskMs.toDouble(),
        "maskMs" to maskMs.toDouble(),
        "gpenMs" to restoreMs.toDouble(),
        "restoreMs" to restoreMs.toDouble(),
        "blendMs" to blendMs.toDouble(),
        "encodeMs" to encodeMs.toDouble(),
        "totalMs" to totalMs.toDouble(),
        "usedGpu" to usedGpu,
        "swapperId" to swapperId,
        "executionMode" to executionMode
    )
}

data class SourceSlot(
    val id: String,
    val uri: Uri,
    val previewPath: String,
    val bitmap: Bitmap,
    var lmResult: HybridLandmarkResult,
    var selectedFaceIdx: Int = 0
) {
    val activeAnchors: DetectedFaceAnchors?
        get() = lmResult.allFaces.getOrNull(selectedFaceIdx) ?: lmResult.allFaces.firstOrNull()

    val kps5: FloatArray?
        get() = activeAnchors?.kps5 ?: lmResult.kps5
}

data class TargetSlot(
    val id: String,
    val uri: Uri,
    val previewPath: String,
    val bitmap: Bitmap,
    var lmResult: HybridLandmarkResult,
    var selectedFaceIdx: Int = 0,
    var kps5: FloatArray? = null,
    var targetReady: Boolean = false,
    var needsManualRescue: Boolean = false,
    var confidence: Float = 0f,
    var visibleRatio: Float = 0f,
    var analyzeMs: Float = 0f,
    var resultBitmap: Bitmap? = null,
    var rawSwapBitmap: Bitmap? = null,
    var resultPath: String? = null,
    val facePersonaMap: MutableMap<Int, String> = mutableMapOf()
)

object SwapController {

    private const val MAX_EXPORT_SIDE = 4096

    val sourceItems = mutableListOf<SourceSlot>()
    val sideItems = mutableListOf<SourceSlot>()
    val targetItems = mutableListOf<TargetSlot>()

    @Volatile var activeTargetIndex: Int = 0
    @Volatile var activePersonaId: String? = null
    @Volatile var activePersonaName: String? = null
    @Volatile var lastOptions: GenerateOptions = GenerateOptions()
    @Volatile var lastHardwareReport: HardwareReport? = null

    private var clearedTargetsBackup: List<TargetSlot> = emptyList()
    private var clearedActiveIdxBackup: Int = 0

    private var seqCounter = 0L
    private fun nextId(prefix: String): String = "${prefix}_${++seqCounter}_${System.currentTimeMillis()}"

    suspend fun warmUp(context: Context): HardwareReport = withContext(Dispatchers.Default) {
        try {
            SecurityGuard.verify(context)
        } catch (_: Throwable) {}
        val gpu = try {
            NativeEngine.nativeInitEngine()
            NativeEngine.nativeGetGpuProfile()
        } catch (t: Throwable) {
            "Native Init Fallback (${t.javaClass.simpleName})"
        }
        try {
            NeuralFaceEngine.init(context)
        } catch (_: Throwable) {
        }
        try {
            ModelHubManager.clearTransientVideoScratch(context)
        } catch (_: Throwable) {}
        val report = HardwareGuard.inspect(context, gpu)
        lastHardwareReport = report
        report
    }

    fun trimHeavyBitmaps() {
        for (i in targetItems.indices) {
            val t = targetItems[i]
            t.rawSwapBitmap?.let {
                if (!it.isRecycled && it !== t.resultBitmap) {
                    try { it.recycle() } catch (_: Throwable) {}
                }
            }
            t.rawSwapBitmap = null
            if (i != activeTargetIndex && !t.resultPath.isNullOrBlank() && File(t.resultPath!!).exists()) {
                t.resultBitmap?.let {
                    if (!it.isRecycled && it !== t.bitmap) {
                        try { it.recycle() } catch (_: Throwable) {}
                    }
                }
                t.resultBitmap = null
            }
        }
    }

    private fun resolveResultBitmap(slot: TargetSlot): Bitmap {
        slot.resultBitmap?.let { if (!it.isRecycled) return it }
        val rp = slot.resultPath
        if (!rp.isNullOrBlank() && File(rp).exists()) {
            BitmapFactory.decodeFile(rp)?.let {
                slot.resultBitmap = it
                return it
            }
        }
        return slot.bitmap
    }

    private fun buildPhotoMetaMap(
        kind: String,
        options: GenerateOptions,
        settings: AppSettingsData,
        tel: SwapTelemetry,
        outW: Int,
        outH: Int,
        maskerUsed: String?,
        restorerUsed: String?
    ): Map<String, Any?> {
        return mapOf(
            "kind" to kind,
            "models" to mapOf(
                "swapper" to tel.swapperId,
                "masker" to (maskerUsed ?: "none"),
                "restorer" to (restorerUsed ?: "none"),
                "upscaler" to (if (options.upscale4x && NeuralFaceEngine.hasUpscaler) "span_x4" else "none"),
                "embedder" to "arcface",
                "executionMode" to tel.executionMode
            ),
            "tuning" to mapOf(
                "identityBlend" to options.identityBlend.toDouble(),
                "skinMatch" to options.skinMatch.toDouble(),
                "relight" to options.relight.toDouble(),
                "feather" to options.feather.toDouble(),
                "antiMosaic" to options.antiMosaic.toDouble(),
                "restoreStrength" to options.restoreStrength.toDouble(),
                "maskExpand" to options.maskExpand.toDouble(),
                "gazePreserve" to options.gazePreserve.toDouble()
            ),
            "toggles" to mapOf(
                "hdRestore" to options.hdRestore,
                "keepOcclusion" to options.keepOcclusion,
                "swapAllFaces" to options.swapAllFaces,
                "upscale4x" to options.upscale4x
            ),
            "sourceInfo" to mapOf(
                "sourceCount" to sourceItems.size,
                "sideCount" to sideItems.size,
                "personaName" to (activePersonaName ?: "")
            ),
            "stats" to mapOf(
                "width" to outW,
                "height" to outH,
                "totalMs" to tel.totalMs.toDouble(),
                "swapMs" to tel.swapMs.toDouble(),
                "maskMs" to tel.maskMs.toDouble(),
                "restoreMs" to tel.restoreMs.toDouble(),
                "blendMs" to tel.blendMs.toDouble(),
                "usedGpu" to tel.usedGpu,
                "onnxThreads" to settings.onnxThreads,
                "exportFormat" to settings.exportFormat
            )
        )
    }

    suspend fun decodeBitmap(context: Context, uri: Uri, maxSide: Int): Bitmap =
        withContext(Dispatchers.IO) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                val w = info.size.width
                val h = info.size.height
                val longest = max(w, h)
                if (longest > maxSide) {
                    val scale = maxSide.toFloat() / longest.toFloat()
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(64),
                        (h * scale).roundToInt().coerceAtLeast(64)
                    )
                }
            }.let { bmp ->
                if (bmp.config == Bitmap.Config.ARGB_8888) bmp
                else bmp.copy(Bitmap.Config.ARGB_8888, false)
            }
        }

    private fun writePreviewJpeg(context: Context, bmp: Bitmap, filename: String): String {
        val dir = File(context.cacheDir, "previews").apply { mkdirs() }
        val file = File(dir, filename)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
            out.flush()
        }
        return file.absolutePath
    }

    private fun serializeFaces(faces: List<DetectedFaceAnchors>, selectedIdx: Int): List<Map<String, Any>> =
        faces.map { f ->
            mapOf(
                "index" to f.faceIndex,
                "selected" to (f.faceIndex == selectedIdx),
                "left" to f.normBox.left.toDouble(),
                "top" to f.normBox.top.toDouble(),
                "right" to f.normBox.right.toDouble(),
                "bottom" to f.normBox.bottom.toDouble(),
                "confidence" to f.confidence.toDouble()
            )
        }

    fun getStudioSnapshot(): Map<String, Any?> {
        val sourcesJson = sourceItems.mapIndexed { i, s ->
            mapOf(
                "id" to s.id,
                "index" to i,
                "path" to s.previewPath,
                "width" to s.bitmap.width,
                "height" to s.bitmap.height,
                "selectedFaceIndex" to s.selectedFaceIdx,
                "faces" to serializeFaces(s.lmResult.allFaces, s.selectedFaceIdx),
                "ready" to (s.kps5 != null)
            )
        }
        val sidesJson = sideItems.mapIndexed { i, s ->
            mapOf(
                "id" to s.id,
                "index" to i,
                "path" to s.previewPath,
                "width" to s.bitmap.width,
                "height" to s.bitmap.height,
                "ready" to (s.kps5 != null)
            )
        }
        val targetsJson = targetItems.mapIndexed { i, t ->
            val batchStatus = when {
                t.resultPath != null -> "swapped"
                t.needsManualRescue -> "rescue"
                t.targetReady -> "ready"
                else -> "pending"
            }
            mapOf(
                "id" to t.id,
                "index" to i,
                "path" to t.previewPath,
                "resultPath" to t.resultPath,
                "width" to t.bitmap.width,
                "height" to t.bitmap.height,
                "selectedFaceIndex" to t.selectedFaceIdx,
                "faces" to serializeFaces(t.lmResult.allFaces, t.selectedFaceIdx),
                "facePersonas" to t.facePersonaMap.mapKeys { it.key.toString() },
                "ready" to t.targetReady,
                "needsManualRescue" to t.needsManualRescue,
                "batchStatus" to batchStatus,
                "confidence" to t.confidence.toDouble(),
                "visibleRatio" to t.visibleRatio.toDouble()
            )
        }
        return mapOf(
            "sources" to sourcesJson,
            "sides" to sidesJson,
            "targets" to targetsJson,
            "activeTargetIndex" to activeTargetIndex.coerceIn(0, (targetItems.size - 1).coerceAtLeast(0)),
            "activePersonaId" to activePersonaId,
            "activePersonaName" to activePersonaName,
            "srcReady" to (sourceItems.any { it.kps5 != null } || activePersonaId != null),
            "targetReady" to (targetItems.getOrNull(activeTargetIndex)?.targetReady == true),
            "neuralReady" to NeuralFaceEngine.isReady
        )
    }

    suspend fun addSourcesFromUris(
        context: Context,
        uris: List<Uri>,
        isSide: Boolean,
        replaceFirstIfSingle: Boolean = false
    ): Map<String, Any?> = withContext(Dispatchers.Default) {
        val maxSide = AppSettings.load(context).previewMaxSide
        val t0 = System.nanoTime()

        if (replaceFirstIfSingle && uris.size == 1) {
            if (isSide) sideItems.clear() else sourceItems.clear()
        }
        activePersonaId = null
        activePersonaName = null

        for (uri in uris) {
            val bmp = decodeBitmap(context, uri, maxSide)
            val lm = HybridLandmarkBridge.detectAnchors(bmp, 0)
            val id = nextId(if (isSide) "side" else "src")
            val preview = writePreviewJpeg(context, bmp, "$id.jpg")
            val slot = SourceSlot(id = id, uri = uri, previewPath = preview, bitmap = bmp, lmResult = lm, selectedFaceIdx = 0)
            if (isSide) sideItems.add(slot) else sourceItems.add(slot)
        }

        val prep = prepareFusedSourceInternal()
        val totalMs = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()
        getStudioSnapshot() + mapOf(
            "analyzeMs" to totalMs.toDouble(),
            "arcFaceMs" to NeuralFaceEngine.lastArcFaceMs.toDouble(),
            "ready" to prep
        )
    }

    suspend fun removeSourceAt(index: Int, isSide: Boolean): Map<String, Any?> = withContext(Dispatchers.Default) {
        val list = if (isSide) sideItems else sourceItems
        if (index in list.indices) {
            list.removeAt(index)
            prepareFusedSourceInternal()
        }
        getStudioSnapshot()
    }

    suspend fun selectSourceFace(sourceIndex: Int, faceIndex: Int): Map<String, Any?> = withContext(Dispatchers.Default) {
        val slot = sourceItems.getOrNull(sourceIndex) ?: return@withContext getStudioSnapshot()
        slot.selectedFaceIdx = if (slot.lmResult.allFaces.isNotEmpty()) {
            faceIndex.coerceIn(0, slot.lmResult.allFaces.lastIndex)
        } else 0
        slot.lmResult = HybridLandmarkBridge.detectAnchors(slot.bitmap, slot.selectedFaceIdx)
        prepareFusedSourceInternal()
        getStudioSnapshot()
    }

    private fun prepareFusedSourceInternal(singleSourceIndex: Int? = null, context: Context? = null): Boolean {
        val pid = activePersonaId
        if (pid != null && singleSourceIndex == null && context != null && NeuralFaceEngine.isReady) {
            val emb = PersonaVault.getEmbedding(context, pid)
            if (emb != null && NeuralFaceEngine.prepareEmbeddingDirectly(emb)) {
                return true
            }
        }
        val activeSources = if (singleSourceIndex != null && singleSourceIndex in sourceItems.indices) {
            listOf(sourceItems[singleSourceIndex])
        } else {
            sourceItems
        }
        val main = activeSources.firstOrNull() ?: return false
        val side = sideItems.firstOrNull()

        val res = NativeEngine.nativePrepareSource(
            main.bitmap,
            main.lmResult.packed103x3,
            main.lmResult.confidence,
            side?.bitmap,
            side?.lmResult?.packed103x3,
            side?.lmResult?.confidence ?: 0f
        )

        val frontalPairs = activeSources.mapNotNull { s -> s.kps5?.let { s.bitmap to it } }
        val sidePairs = sideItems.mapNotNull { s -> s.kps5?.let { s.bitmap to it } }
        val neuralOk = if (NeuralFaceEngine.isReady && frontalPairs.isNotEmpty()) {
            NeuralFaceEngine.prepareMultiSourceEmbedding(frontalPairs, sidePairs)
        } else false

        return neuralOk || res[0] > 0.5f
    }

    suspend fun addTargetsFromUris(
        context: Context,
        uris: List<Uri>,
        replaceExisting: Boolean = false
    ): Map<String, Any?> = withContext(Dispatchers.Default) {
        val maxSide = AppSettings.load(context).previewMaxSide
        if (replaceExisting && uris.size == 1) {
            targetItems.clear()
        }
        val startIdx = targetItems.size
        for (uri in uris) {
            val bmp = decodeBitmap(context, uri, maxSide)
            val id = nextId("tgt")
            val preview = writePreviewJpeg(context, bmp, "$id.jpg")
            val slot = TargetSlot(
                id = id,
                uri = uri,
                previewPath = preview,
                bitmap = bmp,
                lmResult = HybridLandmarkResult(null, null, 0f, emptyList())
            )
            analyzeTargetSlotInternal(slot, 0, manualActive = false)
            targetItems.add(slot)
        }
        if (targetItems.isNotEmpty()) {
            activeTargetIndex = if (replaceExisting) 0 else startIdx.coerceIn(0, targetItems.lastIndex)
        }
        getStudioSnapshot()
    }

    suspend fun selectTargetIndex(index: Int): Map<String, Any?> = withContext(Dispatchers.Default) {
        if (index in targetItems.indices) {
            activeTargetIndex = index
            val slot = targetItems[index]
            // Ensure native engine target projection matches active target
            NativeEngine.nativePrepareTarget(
                slot.bitmap,
                slot.lmResult.packed103x3,
                slot.lmResult.confidence,
                false,
                null,
                null,
                0f
            )
        }
        getStudioSnapshot()
    }

    suspend fun removeTargetAt(index: Int): Map<String, Any?> = withContext(Dispatchers.Default) {
        if (index in targetItems.indices) {
            targetItems.removeAt(index)
            activeTargetIndex = activeTargetIndex.coerceIn(0, (targetItems.size - 1).coerceAtLeast(0))
        }
        getStudioSnapshot()
    }

    suspend fun selectTargetFace(faceIndex: Int): Map<String, Any?> = withContext(Dispatchers.Default) {
        val slot = targetItems.getOrNull(activeTargetIndex) ?: return@withContext getStudioSnapshot()
        analyzeTargetSlotInternal(slot, faceIndex, manualActive = false)
        getStudioSnapshot()
    }

    suspend fun applyManualRescue(ptsNorm6: FloatArray, yawHint: Float): Map<String, Any?> =
        withContext(Dispatchers.Default) {
            val slot = targetItems.getOrNull(activeTargetIndex) ?: return@withContext getStudioSnapshot()
            if (ptsNorm6.size < 6) return@withContext getStudioSnapshot()
            val ids = intArrayOf(0, 7, 10)
            val pts = floatArrayOf(
                ptsNorm6[0] * slot.bitmap.width, ptsNorm6[1] * slot.bitmap.height,
                ptsNorm6[2] * slot.bitmap.width, ptsNorm6[3] * slot.bitmap.height,
                ptsNorm6[4] * slot.bitmap.width, ptsNorm6[5] * slot.bitmap.height
            )
            analyzeTargetSlotInternal(
                slot,
                slot.selectedFaceIdx,
                manualActive = true,
                rescueIds = ids,
                rescuePts = pts,
                yawHint = yawHint
            )
            getStudioSnapshot()
        }

    private suspend fun analyzeTargetSlotInternal(
        slot: TargetSlot,
        faceIdx: Int,
        manualActive: Boolean,
        rescueIds: IntArray? = null,
        rescuePts: FloatArray? = null,
        yawHint: Float = 0f
    ) {
        val t0 = System.nanoTime()
        val dstLm = if (manualActive) {
            slot.lmResult
        } else {
            HybridLandmarkBridge.detectAnchors(slot.bitmap, faceIdx, retrySmallTarget = true)
        }
        val mlMs = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()

        if (!manualActive) {
            slot.lmResult = dstLm
            slot.selectedFaceIdx = if (dstLm.allFaces.isNotEmpty()) {
                faceIdx.coerceIn(0, dstLm.allFaces.lastIndex)
            } else 0
        }

        val res = NativeEngine.nativePrepareTarget(
            slot.bitmap,
            dstLm.packed103x3,
            dstLm.confidence,
            manualActive,
            rescueIds,
            rescuePts,
            yawHint
        )

        var kps = dstLm.kps5
        if (kps == null && res[0] > 0.5f) {
            val projected = FloatArray(10)
            if (NativeEngine.nativeGetTargetKps5FromProjection(projected)) {
                kps = projected
            }
        }
        slot.kps5 = kps
        slot.targetReady = res[0] > 0.5f || kps != null
        slot.needsManualRescue = res[1] > 0.5f && kps == null
        slot.confidence = res[2].coerceAtLeast(dstLm.confidence)
        slot.visibleRatio = res[3]
        slot.analyzeMs = mlMs
    }

    private fun runSingleFaceOnBitmap(
        baseDstBmp: Bitmap,
        outBmp: Bitmap,
        targetKps5: FloatArray?,
        options: GenerateOptions,
        settings: AppSettingsData,
        mlKitMs: Float
    ): Pair<Boolean, SwapTelemetry> {
        val tStart = System.nanoTime()
        val tuning = SwapTuningParams(
            skinMatch = options.skinMatch,
            relight = options.relight,
            sharpness = if (options.hdRestore) 1.15f else 0.90f,
            feather = options.feather,
            occlusion = if (options.keepOcclusion) 0.88f else 0.25f,
            poreTransfer = if (options.hdRestore) 0.24f else 0.14f,
            antiMosaic = options.antiMosaic
        )

        if (NeuralFaceEngine.isReady && targetKps5 != null) {
            val effSwapper = NeuralFaceEngine.effectiveModelId(settings, isVideo = false, kind = "swapper")
            val effMasker = NeuralFaceEngine.effectiveModelId(settings, isVideo = false, kind = "masker")
            val effRestorer = NeuralFaceEngine.effectiveModelId(settings, isVideo = false, kind = "restorer")
            val patch = NeuralFaceEngine.runSwapPatch(
                dstBmp = baseDstBmp,
                dstKps5 = targetKps5,
                identityBlend = options.identityBlend,
                useOcclusionMask = options.keepOcclusion,
                preferredSwapper = effSwapper,
                preferredMasker = effMasker
            )
            if (patch != null) {
                val blendRes = NativeEngine.nativeBlendNeuralPatchEx(
                    baseDstBmp,
                    outBmp,
                    patch.patchRgbNchw,
                    patch.patchMask,
                    patch.occKeepMask,
                    patch.patchSize,
                    patch.mats12,
                    tuning.skinMatch,
                    tuning.relight,
                    tuning.sharpness,
                    tuning.feather,
                    tuning.occlusion,
                    tuning.poreTransfer,
                    tuning.antiMosaic,
                    options.maskExpand,
                    false,
                    0
                )
                if (blendRes[0] > 0.5f) {
                    var restoreMs = 0f
                    if (options.hdRestore && NeuralFaceEngine.hasRestorer) {
                        restoreMs = NeuralFaceEngine.runFaceRestore(
                            outBmp,
                            targetKps5,
                            options.restoreStrength.coerceIn(0f, 1f),
                            effRestorer
                        )
                    }
                    val totalMs = ((System.nanoTime() - tStart) / 1_000_000.0).toFloat()
                    return true to SwapTelemetry(
                        mlKitMs = mlKitMs,
                        arcFaceMs = NeuralFaceEngine.lastArcFaceMs,
                        swapMs = patch.swapMs,
                        maskMs = patch.maskMs,
                        restoreMs = restoreMs,
                        blendMs = blendRes[2],
                        totalMs = totalMs,
                        usedGpu = blendRes[1] > 0.5f,
                        swapperId = patch.swapperId,
                        executionMode = NeuralFaceEngine.executionModeLabel
                    )
                }
            }
        }

        // Geometric 3D fallback
        val res = NativeEngine.nativeGenerate(
            baseDstBmp,
            outBmp,
            tuning.skinMatch,
            tuning.relight,
            tuning.sharpness,
            tuning.feather,
            tuning.occlusion
        )
        val totalMs = ((System.nanoTime() - tStart) / 1_000_000.0).toFloat()
        return if (res[0] > 0.5f) {
            true to SwapTelemetry(
                mlKitMs = mlKitMs,
                blendMs = res[3],
                totalMs = totalMs,
                usedGpu = res[1] > 0.5f,
                swapperId = "geometric_3d",
                executionMode = "GLES 3.0 Geometric Fallback"
            )
        } else {
            false to SwapTelemetry()
        }
    }

    private fun runSwapOnTargetBitmap(
        dstBmp: Bitmap,
        faceKpsList: List<FloatArray>,
        options: GenerateOptions,
        settings: AppSettingsData,
        mlKitMs: Float
    ): Pair<Bitmap?, SwapTelemetry> {
        val t0 = System.nanoTime()
        if (faceKpsList.isEmpty()) {
            // Try fallback geometric swap if landmarks were manual
            val outBmp = dstBmp.copy(Bitmap.Config.ARGB_8888, true)
            val (ok, tel) = runSingleFaceOnBitmap(dstBmp, outBmp, null, options, settings, mlKitMs)
            return (if (ok) outBmp else null) to tel
        }

        var working = dstBmp.copy(Bitmap.Config.ARGB_8888, true)
        var lastTel = SwapTelemetry()
        var swapMsSum = 0f
        var maskMsSum = 0f
        var restoreMsSum = 0f
        var blendMsSum = 0f
        var usedGpu = false
        var swapperId = "hififace"

        for (kps in faceKpsList) {
            val outStep = Bitmap.createBitmap(working.width, working.height, Bitmap.Config.ARGB_8888)
            val (ok, tel) = runSingleFaceOnBitmap(working, outStep, kps, options, settings, mlKitMs)
            if (ok) {
                working = outStep
                lastTel = tel
                swapMsSum += tel.swapMs
                maskMsSum += tel.maskMs
                restoreMsSum += tel.restoreMs
                blendMsSum += tel.blendMs
                usedGpu = tel.usedGpu
                swapperId = tel.swapperId
            }
        }
        val totalMs = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()
        return working to lastTel.copy(
            swapMs = swapMsSum,
            maskMs = maskMsSum,
            restoreMs = restoreMsSum,
            blendMs = blendMsSum,
            totalMs = totalMs,
            usedGpu = usedGpu,
            swapperId = swapperId
        )
    }

    suspend fun generatePreview(
        context: Context,
        options: GenerateOptions,
        targetIndex: Int = activeTargetIndex,
        sourceIndexOverride: Int? = null
    ): Map<String, Any?> = withContext(Dispatchers.Default) {
        lastOptions = options
        val slot = targetItems.getOrNull(targetIndex)
            ?: return@withContext mapOf("ok" to false, "error" to "Pick a Target photo first")
        if (sourceItems.none { it.kps5 != null } && activePersonaId == null) {
            return@withContext mapOf("ok" to false, "error" to "Add a Source portrait or select a Saved Persona first")
        }
        if (!slot.targetReady) {
            return@withContext mapOf("ok" to false, "error" to "Target face could not be aligned")
        }

        val settings = AppSettings.load(context)
        if (options.sourceWeights.isNotEmpty() && sourceItems.size > 1 && sourceIndexOverride == null && activePersonaId == null) {
            val weighted = sourceItems.mapIndexedNotNull { idx, src ->
                val kps = src.kps5 ?: return@mapIndexedNotNull null
                val w = options.sourceWeights.getOrElse(idx) { 1.0f }.coerceAtLeast(0.05f)
                Triple(src.bitmap, kps, w)
            }
            if (!NeuralFaceEngine.prepareWeightedSourceEmbedding(weighted)) {
                prepareFusedSourceInternal(null, context)
            }
        } else {
            prepareFusedSourceInternal(sourceIndexOverride, context)
        }

        val (outBmp, tel) = if (options.swapAllFaces && slot.lmResult.allFaces.size > 1 && slot.facePersonaMap.isNotEmpty()) {
            // Per-face Persona assignment on group photo!
            val t0 = System.nanoTime()
            var working = slot.bitmap.copy(Bitmap.Config.ARGB_8888, true)
            var lastTel = SwapTelemetry()
            var swapMsSum = 0f; var maskMsSum = 0f; var restoreMsSum = 0f; var blendMsSum = 0f
            var usedGpu = false; var swapperId = "hififace"
            for (face in slot.lmResult.allFaces) {
                val kps = face.kps5 ?: continue
                val pId = slot.facePersonaMap[face.faceIndex]
                if (pId != null && NeuralFaceEngine.isReady) {
                    PersonaVault.getEmbedding(context, pId)?.let { NeuralFaceEngine.prepareEmbeddingDirectly(it) }
                } else {
                    prepareFusedSourceInternal(sourceIndexOverride, context)
                }
                val stepOut = Bitmap.createBitmap(working.width, working.height, Bitmap.Config.ARGB_8888)
                val (ok, fTel) = runSingleFaceOnBitmap(working, stepOut, kps, options, settings, slot.analyzeMs)
                if (ok) {
                    working = stepOut
                    lastTel = fTel
                    swapMsSum += fTel.swapMs; maskMsSum += fTel.maskMs
                    restoreMsSum += fTel.restoreMs; blendMsSum += fTel.blendMs
                    usedGpu = fTel.usedGpu; swapperId = fTel.swapperId
                }
            }
            val totalMs = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()
            working to lastTel.copy(
                swapMs = swapMsSum, maskMs = maskMsSum, restoreMs = restoreMsSum,
                blendMs = blendMsSum, totalMs = totalMs, usedGpu = usedGpu, swapperId = swapperId
            )
        } else {
            val faceKpsList = if (options.swapAllFaces && slot.lmResult.allFaces.size > 1) {
                slot.lmResult.allFaces.mapNotNull { it.kps5 }
            } else {
                listOfNotNull(slot.kps5)
            }
            runSwapOnTargetBitmap(slot.bitmap, faceKpsList, options, settings, slot.analyzeMs)
        }

        if (outBmp == null) {
            return@withContext mapOf("ok" to false, "error" to "Generation failed")
        }

        val tEnc = System.nanoTime()
        // Keep only 1 full-res result bitmap in RAM; clear rawSwapBitmap on other slots to save memory
        for (i in targetItems.indices) {
            if (i != targetIndex) {
                targetItems[i].rawSwapBitmap = null
            }
        }
        slot.rawSwapBitmap = null
        slot.resultBitmap = outBmp
        val resultPath = writePreviewJpeg(context, outBmp, "res_${targetIndex}_${System.currentTimeMillis()}.jpg")
        slot.resultPath = resultPath
        val encodeMs = ((System.nanoTime() - tEnc) / 1_000_000.0).toFloat()
        val finalTel = tel.copy(
            encodeMs = encodeMs,
            totalMs = tel.totalMs + encodeMs
        )

        val effMasker = if (options.keepOcclusion && NeuralFaceEngine.hasMasker) {
            NeuralFaceEngine.resolveMaskerId(NeuralFaceEngine.effectiveModelId(settings, false, "masker"))
        } else null
        val effRestorer = if (options.hdRestore && NeuralFaceEngine.hasRestorer) {
            NeuralFaceEngine.resolveRestorerId(NeuralFaceEngine.effectiveModelId(settings, false, "restorer"))
        } else null
        val metaMap = buildPhotoMetaMap(
            kind = "photo",
            options = options,
            settings = settings,
            tel = finalTel,
            outW = outBmp.width,
            outH = outBmp.height,
            maskerUsed = effMasker,
            restorerUsed = effRestorer
        )

        // Save automatically to app-only Gallery Vault (NOT Android Gallery)
        VaultManager.savePhotoToVault(
            context = context,
            resultBmp = outBmp,
            origPreviewFile = slot.previewPath,
            title = "Photo Swap (${outBmp.width}×${outBmp.height})",
            subtitle = "${finalTel.swapperId} · ${finalTel.totalMs.roundToInt()} ms",
            metaJson = JSONObject(metaMap).toString()
        )

        mapOf(
            "ok" to true,
            "targetIndex" to targetIndex,
            "resultPath" to resultPath,
            "width" to outBmp.width,
            "height" to outBmp.height,
            "telemetry" to finalTel.toMap(),
            "meta" to metaMap,
            "snapshot" to getStudioSnapshot()
        )
    }

    suspend fun enhanceActiveTarget(
        context: Context,
        restoreStrength: Float,
        upscale4x: Boolean
    ): Map<String, Any?> = withContext(Dispatchers.Default) {
        val slot = targetItems.getOrNull(activeTargetIndex)
            ?: return@withContext mapOf("ok" to false, "error" to "Pick a Target photo first")
        if (!NeuralFaceEngine.hasRestorer && !(upscale4x && NeuralFaceEngine.hasUpscaler)) {
            return@withContext mapOf("ok" to false, "error" to "Download a Restorer or Upscaler in Models Hub first")
        }
        val t0 = System.nanoTime()
        val settings = AppSettings.load(context)
        var working = resolveResultBitmap(slot).copy(Bitmap.Config.ARGB_8888, true)
        var restoreMs = 0f
        if (NeuralFaceEngine.hasRestorer) {
            val faces = if (slot.lmResult.allFaces.isNotEmpty()) {
                slot.lmResult.allFaces.mapNotNull { it.kps5 }
            } else listOfNotNull(slot.kps5)
            for (kps in faces) {
                restoreMs += NeuralFaceEngine.runFaceRestore(working, kps, restoreStrength.coerceIn(0f, 1f), settings.activeRestorer)
            }
        }
        if (upscale4x && NeuralFaceEngine.hasUpscaler) {
            NeuralFaceEngine.runSpanUpscale(working)?.let { working = it }
        }
        slot.resultBitmap = working
        val resultPath = writePreviewJpeg(context, working, "enh_${activeTargetIndex}_${System.currentTimeMillis()}.jpg")
        slot.resultPath = resultPath
        val totalMs = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()
        val tel = SwapTelemetry(
            restoreMs = restoreMs,
            totalMs = totalMs,
            swapperId = "enhance_only",
            executionMode = NeuralFaceEngine.executionModeLabel
        )
        val effRestorer = if (NeuralFaceEngine.hasRestorer) {
            NeuralFaceEngine.resolveRestorerId(settings.activeRestorer)
        } else null
        val enhOpts = lastOptions.copy(restoreStrength = restoreStrength, upscale4x = upscale4x, hdRestore = NeuralFaceEngine.hasRestorer)
        val metaMap = buildPhotoMetaMap("enhance", enhOpts, settings, tel, working.width, working.height, null, effRestorer)

        VaultManager.savePhotoToVault(
            context = context,
            resultBmp = working,
            origPreviewFile = slot.previewPath,
            title = if (upscale4x) "Enhance ×4 (${working.width}×${working.height})" else "HD Restore (${working.width}×${working.height})",
            subtitle = "Enhance-Only · ${totalMs.roundToInt()} ms",
            metaJson = JSONObject(metaMap).toString()
        )

        mapOf(
            "ok" to true,
            "targetIndex" to activeTargetIndex,
            "resultPath" to resultPath,
            "telemetry" to tel.toMap(),
            "meta" to metaMap,
            "snapshot" to getStudioSnapshot()
        )
    }

    fun assignFacePersona(targetIndex: Int, faceIndex: Int, personaId: String?): Map<String, Any?> {
        val slot = targetItems.getOrNull(targetIndex) ?: return getStudioSnapshot()
        if (personaId.isNullOrBlank()) {
            slot.facePersonaMap.remove(faceIndex)
        } else {
            slot.facePersonaMap[faceIndex] = personaId
        }
        return getStudioSnapshot()
    }

    fun saveCurrentPersona(context: Context, name: String): Map<String, Any?> {
        if (!prepareFusedSourceInternal(null, context)) {
            return mapOf("ok" to false, "error" to "Add at least 1 Source portrait with a detected face first")
        }
        val emb = NeuralFaceEngine.getRawEmbeddingCopy()
            ?: return mapOf("ok" to false, "error" to "Install ArcFace model in Models Hub to save Personas")
        val avatar = sourceItems.firstOrNull()?.bitmap
        val p = PersonaVault.savePersona(context, name, avatar, sourceItems.size + sideItems.size, emb)
        return mapOf("ok" to true, "persona" to p.toMap())
    }

    fun applyPersona(context: Context, personaId: String?): Map<String, Any?> {
        if (personaId.isNullOrBlank()) {
            activePersonaId = null
            activePersonaName = null
            prepareFusedSourceInternal(null, context)
            return getStudioSnapshot()
        }
        val p = PersonaVault.listPersonas(context).firstOrNull { it.id == personaId }
            ?: return getStudioSnapshot()
        activePersonaId = p.id
        activePersonaName = p.name
        NeuralFaceEngine.prepareEmbeddingDirectly(p.embedding512)
        return getStudioSnapshot()
    }

    fun createComparisonCardFile(context: Context, targetIndex: Int = activeTargetIndex): File? {
        val slot = targetItems.getOrNull(targetIndex) ?: return null
        if (slot.resultPath.isNullOrBlank() && slot.resultBitmap == null) return null
        val resBmp = resolveResultBitmap(slot)
        val origBmp = slot.bitmap
        val targetH = minOf(1080, max(origBmp.height, resBmp.height))
        val origW = (origBmp.width * (targetH.toFloat() / origBmp.height)).roundToInt().coerceAtLeast(64)
        val resW = (resBmp.width * (targetH.toFloat() / resBmp.height)).roundToInt().coerceAtLeast(64)
        val gap = 8
        val footerH = 44
        val card = Bitmap.createBitmap(origW + resW + gap, targetH + footerH, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(card)
        c.drawColor(android.graphics.Color.parseColor("#0B0F19"))
        val oScaled = Bitmap.createScaledBitmap(origBmp, origW, targetH, true)
        val rScaled = Bitmap.createScaledBitmap(resBmp, resW, targetH, true)
        c.drawBitmap(oScaled, 0f, 0f, null)
        c.drawBitmap(rScaled, (origW + gap).toFloat(), 0f, null)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#00E5CC")
            textSize = 22f
            isFakeBoldText = true
        }
        c.drawText("BEFORE", 16f, targetH + 29f, paint)
        c.drawText("AFTER · TURBOSWAP", (origW + gap + 16).toFloat(), targetH + 29f, paint)
        val dir = File(context.cacheDir, "previews").apply { mkdirs() }
        val file = File(dir, "compare_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { out -> card.compress(Bitmap.CompressFormat.JPEG, 92, out) }
        return file
    }

    suspend fun generateBatch(
        context: Context,
        options: GenerateOptions,
        batchMode: String // "fused" | "oneToOne"
    ): Map<String, Any?> = withContext(Dispatchers.Default) {
        lastOptions = options
        if (sourceItems.none { it.kps5 != null } && activePersonaId == null) {
            return@withContext mapOf("ok" to false, "error" to "Add at least one Source portrait or Persona first")
        }
        if (targetItems.isEmpty()) {
            return@withContext mapOf("ok" to false, "error" to "Add Target portraits to batch queue first")
        }

        val tBatch = System.nanoTime()
        var succeeded = 0
        var lastTel: Map<String, Any>? = null
        var lastMeta: Map<String, Any?>? = null

        for (i in targetItems.indices) {
            val srcOverride = if (batchMode == "oneToOne" && sourceItems.isNotEmpty()) {
                i % sourceItems.size
            } else null
            val res = generatePreview(context, options, targetIndex = i, sourceIndexOverride = srcOverride)
            if (res["ok"] == true) {
                succeeded++
                @Suppress("UNCHECKED_CAST")
                lastTel = res["telemetry"] as? Map<String, Any>
                @Suppress("UNCHECKED_CAST")
                lastMeta = res["meta"] as? Map<String, Any?>
            }
        }
        val batchMs = ((System.nanoTime() - tBatch) / 1_000_000.0).toFloat()
        mapOf(
            "ok" to (succeeded > 0),
            "processed" to succeeded,
            "total" to targetItems.size,
            "batchMs" to batchMs.toDouble(),
            "telemetry" to lastTel,
            "meta" to lastMeta,
            "snapshot" to getStudioSnapshot()
        )
    }

    suspend fun saveTargetToGallery(
        context: Context,
        targetIndex: Int = activeTargetIndex,
        overrideResultPath: String? = null
    ): Map<String, Any?> = withContext(Dispatchers.Default) {
        val slot = targetItems.getOrNull(targetIndex)
            ?: return@withContext mapOf("ok" to false, "error" to "No active target")
        val settings = AppSettings.load(context)

        val resolvedExportBmp: Bitmap = (if (!overrideResultPath.isNullOrBlank() && overrideResultPath != slot.resultPath) {
            val f = File(overrideResultPath)
            if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.absolutePath) else null
        } else null) ?: run {
            if (slot.resultPath.isNullOrBlank() && slot.resultBitmap == null) {
                return@withContext mapOf("ok" to false, "error" to "Generate a swap first")
            }
            var bmp = resolveResultBitmap(slot)

            val fullDst = decodeBitmap(context, slot.uri, MAX_EXPORT_SIDE)
            if (fullDst.width > slot.bitmap.width || fullDst.height > slot.bitmap.height) {
                val sx = fullDst.width.toFloat() / slot.bitmap.width.toFloat()
                val sy = fullDst.height.toFloat() / slot.bitmap.height.toFloat()
                val scaledFaceKps = if (lastOptions.swapAllFaces && slot.lmResult.allFaces.size > 1) {
                    slot.lmResult.allFaces.mapNotNull { f ->
                        f.kps5?.let { k -> FloatArray(10) { i -> if (i % 2 == 0) k[i] * sx else k[i] * sy } }
                    }
                } else {
                    listOfNotNull(slot.kps5?.let { k ->
                        FloatArray(10) { i -> if (i % 2 == 0) k[i] * sx else k[i] * sy }
                    })
                }
                if (scaledFaceKps.isNotEmpty() && NeuralFaceEngine.isReady) {
                    val (fullOut, _) = runSwapOnTargetBitmap(fullDst, scaledFaceKps, lastOptions, settings, 0f)
                    if (fullOut != null) bmp = fullOut
                }
            }
            bmp
        }

        var finalBmp: Bitmap = resolvedExportBmp

        if (lastOptions.upscale4x && NeuralFaceEngine.hasUpscaler) {
            NeuralFaceEngine.runSpanUpscale(finalBmp)?.let { finalBmp = it }
        }

        val saved = saveBitmapToMediaStore(context, finalBmp, settings)
        mapOf(
            "ok" to saved,
            "width" to finalBmp.width,
            "height" to finalBmp.height,
            "error" to if (saved) "" else "MediaStore write failed"
        )
    }

    suspend fun saveAllToGallery(context: Context, batchMode: String): Map<String, Any?> =
        withContext(Dispatchers.Default) {
            if (targetItems.isEmpty()) {
                return@withContext mapOf("ok" to false, "error" to "Target queue is empty")
            }
            var savedCount = 0
            for (i in targetItems.indices) {
                if (targetItems[i].resultPath == null && targetItems[i].resultBitmap == null) {
                    val srcOverride = if (batchMode == "oneToOne" && sourceItems.isNotEmpty()) i % sourceItems.size else null
                    generatePreview(context, lastOptions, targetIndex = i, sourceIndexOverride = srcOverride)
                }
                if (targetItems[i].resultPath != null || targetItems[i].resultBitmap != null) {
                    val res = saveTargetToGallery(context, targetIndex = i)
                    if (res["ok"] == true) savedCount++
                }
            }
            mapOf(
                "ok" to (savedCount > 0),
                "savedCount" to savedCount,
                "total" to targetItems.size
            )
        }

    fun clearTarget(context: Context, index: Int): Map<String, Any?> {
        if (index < 0) {
            if (targetItems.isNotEmpty()) {
                clearedTargetsBackup = targetItems.toList()
                clearedActiveIdxBackup = activeTargetIndex
            }
            targetItems.clear()
            activeTargetIndex = 0
        } else if (index in targetItems.indices) {
            clearedTargetsBackup = targetItems.toList()
            clearedActiveIdxBackup = activeTargetIndex
            targetItems.removeAt(index)
            activeTargetIndex = activeTargetIndex.coerceIn(0, (targetItems.size - 1).coerceAtLeast(0))
        }
        return getStudioSnapshot()
    }

    fun undoClearTarget(): Map<String, Any?> {
        if (clearedTargetsBackup.isNotEmpty()) {
            targetItems.clear()
            targetItems.addAll(clearedTargetsBackup)
            activeTargetIndex = clearedActiveIdxBackup.coerceIn(0, (targetItems.size - 1).coerceAtLeast(0))
            clearedTargetsBackup = emptyList()
        }
        return getStudioSnapshot()
    }

    suspend fun generate3UpSwapperGrid(
        context: Context,
        options: GenerateOptions,
        targetIndex: Int = activeTargetIndex
    ): Map<String, Any?> = withContext(Dispatchers.Default) {
        val slot = targetItems.getOrNull(targetIndex)
            ?: return@withContext mapOf("ok" to false, "error" to "Pick a Target photo first")
        if (!prepareFusedSourceInternal(null, context)) {
            return@withContext mapOf("ok" to false, "error" to "Add at least 1 Source photo first")
        }
        val settings = AppSettings.load(context)
        val effMasker = NeuralFaceEngine.effectiveModelId(settings, isVideo = false, kind = "masker")
        val effRestorer = NeuralFaceEngine.effectiveModelId(settings, isVideo = false, kind = "restorer")

        val installed = listOf("hififace", "hyperswap_1a", "simswap_256")
            .filter { ModelHubManager.resolveInstalledFile(context, it) != null }
        val candidates = (installed + listOf("geometric_3d")).distinct().take(3)
        val panelBmps = mutableListOf<Bitmap>()
        val panelLabels = mutableListOf<String>()
        val panelPaths = mutableListOf<String>()
        val panelTimes = mutableListOf<Double>()

        val kps = slot.kps5
        for (modelId in candidates) {
            val t0 = System.nanoTime()
            val outBmp = slot.bitmap.copy(Bitmap.Config.ARGB_8888, true)
            var label = modelId
            var ok = false
            if (modelId != "geometric_3d" && NeuralFaceEngine.isReady && kps != null) {
                val patch = NeuralFaceEngine.runSwapPatch(
                    dstBmp = slot.bitmap,
                    dstKps5 = kps,
                    identityBlend = options.identityBlend,
                    useOcclusionMask = options.keepOcclusion,
                    preferredSwapper = modelId,
                    preferredMasker = effMasker
                )
                if (patch != null) {
                    val br = NativeEngine.nativeBlendNeuralPatchEx(
                        slot.bitmap, outBmp, patch.patchRgbNchw, patch.patchMask, patch.occKeepMask,
                        patch.patchSize, patch.mats12, options.skinMatch, options.relight,
                        if (options.hdRestore) 1.15f else 0.90f, options.feather,
                        if (options.keepOcclusion) 0.88f else 0.25f, 0.22f,
                        options.antiMosaic, options.maskExpand, false, 0
                    )
                    if (br[0] > 0.5f) {
                        if (options.hdRestore && NeuralFaceEngine.hasRestorer) {
                            NeuralFaceEngine.runFaceRestore(outBmp, kps, options.restoreStrength, effRestorer)
                        }
                        ok = true
                        label = when (modelId) {
                            "hififace" -> "HiFiFace 256"
                            "hyperswap_1a" -> "HyperSwap 1A"
                            "simswap_256" -> "SimSwap 256"
                            else -> modelId.uppercase()
                        }
                    }
                }
            }
            if (!ok) {
                NativeEngine.nativePrepareTarget(
                    slot.bitmap, slot.lmResult.packed103x3, slot.lmResult.confidence, false, null, null, 0f
                )
                NativeEngine.nativeGenerate(
                    slot.bitmap, outBmp, options.skinMatch, options.relight, 1.0f, options.feather, 0.82f
                )
                label = "Geometric 3D"
            }
            val ms = (System.nanoTime() - t0) / 1_000_000.0
            val pPath = writePreviewJpeg(context, outBmp, "3up_${modelId}_${System.currentTimeMillis()}.jpg")
            panelBmps.add(outBmp)
            panelLabels.add(label)
            panelPaths.add(pPath)
            panelTimes.add(ms)
        }

        // Compose 3-column labeled comparison sheet
        val cellH = minOf(720, slot.bitmap.height)
        val cellW = (slot.bitmap.width * (cellH.toFloat() / slot.bitmap.height.coerceAtLeast(1))).roundToInt().coerceAtLeast(120)
        val pad = 8
        val footerH = 44
        val totalW = cellW * panelBmps.size + pad * (panelBmps.size + 1)
        val gridBmp = Bitmap.createBitmap(totalW, cellH + footerH, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(gridBmp)
        c.drawColor(android.graphics.Color.parseColor("#0B0F19"))
        val txtP = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#00E5CC")
            textSize = 20f
            isFakeBoldText = true
        }
        for (i in panelBmps.indices) {
            val x = pad + i * (cellW + pad)
            val scaled = Bitmap.createScaledBitmap(panelBmps[i], cellW, cellH, true)
            c.drawBitmap(scaled, x.toFloat(), 0f, null)
            scaled.recycle()
            c.drawText("${panelLabels[i]} · ${panelTimes[i].roundToInt()}ms", x + 10f, cellH + 30f, txtP)
        }
        val gridPath = writePreviewJpeg(context, gridBmp, "3up_grid_${System.currentTimeMillis()}.jpg")
        gridBmp.recycle()
        panelBmps.forEach { it.recycle() }

        mapOf(
            "ok" to true,
            "gridPath" to gridPath,
            "panelPaths" to panelPaths,
            "panelLabels" to panelLabels,
            "panelTimesMs" to panelTimes
        )
    }

    suspend fun autoCrossSwapFaces(
        context: Context,
        options: GenerateOptions,
        targetIndex: Int = activeTargetIndex
    ): Map<String, Any?> = withContext(Dispatchers.Default) {
        val slot = targetItems.getOrNull(targetIndex)
            ?: return@withContext mapOf("ok" to false, "error" to "Pick a Target photo first")
        val faces = slot.lmResult.allFaces.filter { it.kps5 != null }
        if (faces.size < 2) {
            return@withContext mapOf("ok" to false, "error" to "Need at least 2 detected faces in Target for Cross-Swap (1↔2)")
        }
        if (!NeuralFaceEngine.isReady) {
            return@withContext mapOf("ok" to false, "error" to "Install neural models in Models Hub for Cross-Swap")
        }
        val t0 = System.nanoTime()
        val settings = AppSettings.load(context)
        val effSwapper = NeuralFaceEngine.effectiveModelId(settings, isVideo = false, kind = "swapper")
        val effMasker = NeuralFaceEngine.effectiveModelId(settings, isVideo = false, kind = "masker")
        val effRestorer = NeuralFaceEngine.effectiveModelId(settings, isVideo = false, kind = "restorer")

        val kps0 = faces[0].kps5!!
        val kps1 = faces[1].kps5!!
        val emb0 = NeuralFaceEngine.extractNormalizedEmbedding(slot.bitmap, kps0)
            ?: return@withContext mapOf("ok" to false, "error" to "Could not extract Face 1 identity")
        val emb1 = NeuralFaceEngine.extractNormalizedEmbedding(slot.bitmap, kps1)
            ?: return@withContext mapOf("ok" to false, "error" to "Could not extract Face 2 identity")

        var working = slot.bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val pairs = listOf(kps0 to emb1, kps1 to emb0)
        for ((kps, emb) in pairs) {
            val patch = NeuralFaceEngine.runSwapPatchWithRawEmbedding(
                working, kps, emb, options.identityBlend, options.keepOcclusion, false, effSwapper, effMasker
            ) ?: continue
            val stepOut = Bitmap.createBitmap(working.width, working.height, Bitmap.Config.ARGB_8888)
            val br = NativeEngine.nativeBlendNeuralPatchEx(
                working, stepOut, patch.patchRgbNchw, patch.patchMask, patch.occKeepMask, patch.patchSize, patch.mats12,
                options.skinMatch, options.relight, if (options.hdRestore) 1.12f else 0.9f, options.feather,
                if (options.keepOcclusion) 0.88f else 0.25f, 0.22f, options.antiMosaic, options.maskExpand, false, 0
            )
            if (br[0] > 0.5f) {
                if (options.hdRestore && NeuralFaceEngine.hasRestorer) {
                    NeuralFaceEngine.runFaceRestore(stepOut, kps, options.restoreStrength, effRestorer)
                }
                working = stepOut
            }
        }
        slot.rawSwapBitmap = null
        slot.resultBitmap = working
        val resultPath = writePreviewJpeg(context, working, "xswap_${targetIndex}_${System.currentTimeMillis()}.jpg")
        slot.resultPath = resultPath
        val totalMs = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()
        val xTel = SwapTelemetry(totalMs = totalMs, swapperId = "cross_swap_1_2", executionMode = NeuralFaceEngine.executionModeLabel)
        val metaMap = buildPhotoMetaMap(
            kind = "cross_swap",
            options = options,
            settings = settings,
            tel = xTel,
            outW = working.width,
            outH = working.height,
            maskerUsed = if (options.keepOcclusion && NeuralFaceEngine.hasMasker) NeuralFaceEngine.resolveMaskerId(effMasker) else null,
            restorerUsed = if (options.hdRestore && NeuralFaceEngine.hasRestorer) NeuralFaceEngine.resolveRestorerId(effRestorer) else null
        )

        VaultManager.savePhotoToVault(
            context, working, slot.previewPath,
            "Cross-Swap 1↔2 (${working.width}×${working.height})",
            "Auto Cross-Swap · ${totalMs.roundToInt()} ms",
            metaJson = JSONObject(metaMap).toString()
        )
        mapOf(
            "ok" to true,
            "targetIndex" to targetIndex,
            "resultPath" to resultPath,
            "telemetry" to xTel.toMap(),
            "meta" to metaMap,
            "snapshot" to getStudioSnapshot()
        )
    }

    suspend fun chainTargetFromResult(context: Context, targetIndex: Int = activeTargetIndex): Map<String, Any?> =
        withContext(Dispatchers.Default) {
            val slot = targetItems.getOrNull(targetIndex)
                ?: return@withContext mapOf("ok" to false, "error" to "No active target")
            val cur = resolveResultBitmap(slot)
            if (slot.resultPath.isNullOrBlank() && slot.resultBitmap == null) {
                return@withContext mapOf("ok" to false, "error" to "Generate a swap first before chaining")
            }
            val newPath = writePreviewJpeg(context, cur, "chain_tgt_${targetIndex}_${System.currentTimeMillis()}.jpg")
            val lm = HybridLandmarkBridge.detectAnchors(cur)
            val newSlot = TargetSlot(
                id = nextId("tgt"),
                uri = slot.uri,
                previewPath = newPath,
                bitmap = cur.copy(Bitmap.Config.ARGB_8888, false),
                lmResult = lm,
                selectedFaceIdx = 0
            )
            analyzeTargetSlotInternal(newSlot, 0, manualActive = false)
            targetItems[targetIndex] = newSlot
            mapOf("ok" to true, "snapshot" to getStudioSnapshot())
        }

    suspend fun applyStudioProGrade(
        context: Context,
        targetIndex: Int,
        params24: FloatArray
    ): Map<String, Any?> = withContext(Dispatchers.Default) {
        val slot = targetItems.getOrNull(targetIndex)
            ?: return@withContext mapOf("ok" to false, "error" to "No active target")
        val base = slot.rawSwapBitmap ?: resolveResultBitmap(slot)
        val work = base.copy(Bitmap.Config.ARGB_8888, true)
        NativeEngine.nativeApplyProGrade(work, params24, slot.kps5, 0.25f, (System.currentTimeMillis() and 0xffff).toInt())
        slot.resultBitmap = work
        val resultPath = writePreviewJpeg(context, work, "grade_${targetIndex}_${System.currentTimeMillis()}.jpg")
        slot.resultPath = resultPath
        mapOf("ok" to true, "resultPath" to resultPath, "snapshot" to getStudioSnapshot())
    }

    suspend fun applyStudioBrushStroke(
        context: Context,
        targetIndex: Int,
        cxNorm: Float,
        cyNorm: Float,
        radiusPx: Float,
        mode: Int,
        strength: Float
    ): Map<String, Any?> = withContext(Dispatchers.Default) {
        val slot = targetItems.getOrNull(targetIndex)
            ?: return@withContext mapOf("ok" to false, "error" to "No active target")
        val cur = resolveResultBitmap(slot).copy(Bitmap.Config.ARGB_8888, true)
        NativeEngine.nativeApplyBrushStroke(cur, slot.bitmap, cxNorm, cyNorm, radiusPx, mode, strength)
        slot.resultBitmap = cur
        val resultPath = writePreviewJpeg(context, cur, "brush_${targetIndex}_${System.currentTimeMillis()}.jpg")
        slot.resultPath = resultPath
        mapOf("ok" to true, "resultPath" to resultPath, "snapshot" to getStudioSnapshot())
    }

    suspend fun exportStudioArtifact(
        context: Context,
        targetIndex: Int,
        kind: String
    ): Map<String, Any?> = withContext(Dispatchers.IO) {
        val slot = targetItems.getOrNull(targetIndex)
            ?: return@withContext mapOf("ok" to false, "error" to "No active target")
        val resBmp = slot.resultBitmap ?: slot.bitmap
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val ts = System.currentTimeMillis()
        val outFile = when (kind) {
            "avatar" -> File(dir, "avatar_$ts.png").also { StudioExporter.exportAvatarOrPassport(resBmp, slot.kps5, false, it) }
            "passport" -> File(dir, "passport_$ts.png").also { StudioExporter.exportAvatarOrPassport(resBmp, slot.kps5, true, it) }
            "collage_2x" -> File(dir, "collage_2x_$ts.jpg").also { StudioExporter.exportCollage(slot.bitmap, resBmp, false, it) }
            "collage_2x2" -> File(dir, "collage_2x2_$ts.jpg").also { StudioExporter.exportCollage(slot.bitmap, resBmp, true, it) }
            "sticker_png" -> File(dir, "sticker_$ts.png").also { StudioExporter.exportStickerPng(resBmp, slot.kps5, it) }
            "wipe_mp4" -> File(dir, "wipe_$ts.mp4").also { StudioExporter.exportWipeRevealMp4(slot.bitmap, resBmp, it) }
            "contact_sheet" -> {
                val bmps = targetItems.mapNotNull { it.resultBitmap ?: it.bitmap }
                File(dir, "contact_sheet_$ts.jpg").also { StudioExporter.exportBatchContactSheet(bmps, it) }
            }
            "batch_zip" -> {
                val files = targetItems.mapNotNull { it.resultPath?.let(::File) }
                File(dir, "turboswap_batch_$ts.zip").also { StudioExporter.exportBatchZip(files, it) }
            }
            else -> return@withContext mapOf("ok" to false, "error" to "Unknown export kind: $kind")
        }
        if (!outFile.exists() || outFile.length() < 100L) {
            return@withContext mapOf("ok" to false, "error" to "Artifact export failed")
        }
        mapOf("ok" to true, "path" to outFile.absolutePath, "kind" to kind, "bytes" to outFile.length())
    }

    fun clearAll(context: Context): Map<String, Any?> {
        sourceItems.clear()
        sideItems.clear()
        targetItems.clear()
        activeTargetIndex = 0
        activePersonaId = null
        activePersonaName = null
        ModelHubManager.clearPreviewCache(context)
        return getStudioSnapshot()
    }

    private suspend fun saveBitmapToMediaStore(
        context: Context,
        bmp: Bitmap,
        settings: AppSettingsData
    ): Boolean = withContext(Dispatchers.IO) {
        val isJpeg = settings.exportFormat == "jpeg"
        val ext = if (isJpeg) "jpg" else "png"
        val mime = if (isJpeg) "image/jpeg" else "image/png"
        val filename = "TurboSwap_${System.currentTimeMillis()}.$ext"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/TurboSwap")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return@withContext false
        try {
            resolver.openOutputStream(uri)?.use { stream ->
                if (isJpeg) {
                    bmp.compress(Bitmap.CompressFormat.JPEG, settings.exportJpegQuality, stream)
                } else {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, stream)
                }
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } catch (_: Exception) {
            resolver.delete(uri, null, null)
            false
        }
    }
}
