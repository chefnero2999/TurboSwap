package com.neroturbo.swap

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.neroturbo.swap.engine.AppLogger
import com.neroturbo.swap.engine.AppSettings
import com.neroturbo.swap.engine.AudioMixOptions
import com.neroturbo.swap.engine.GenerateOptions
import com.neroturbo.swap.engine.ModelHubManager
import com.neroturbo.swap.engine.NativeEngine
import com.neroturbo.swap.engine.NeuralFaceEngine
import com.neroturbo.swap.engine.PersonaVault
import com.neroturbo.swap.engine.SwapController
import com.neroturbo.swap.engine.VaultManager
import com.neroturbo.swap.engine.VaultSecurity
import com.neroturbo.swap.engine.VideoSwapEngine
import com.neroturbo.swap.engine.VideoSwapOptions
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

class MainActivity : FlutterActivity() {

    companion object {
        private const val CHANNEL = "com.neroturbo.swap/engine"
        private const val MODEL_EVENTS = "com.neroturbo.swap/model_events"
        private const val VIDEO_EVENTS = "com.neroturbo.swap/video_events"
        private const val REQ_PICK_IMAGE = 7001
        private const val REQ_PICK_ONNX = 7002
        private const val REQ_PICK_VIDEO = 7003
        private const val REQ_PICK_AUDIO = 7004
        private const val REQ_PICK_TSVAULT = 7005
        private const val REQ_PICK_EXTRA_VIDEO = 7006
    }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var pendingImageResult: MethodChannel.Result? = null
    private var pendingImageRole: String = "target"
    private var pendingReplaceSingle: Boolean = false
    private var pendingOnnxResult: MethodChannel.Result? = null
    private var pendingOnnxSlotId: String? = null
    private var pendingVideoResult: MethodChannel.Result? = null
    private var pendingExtraVideoResult: MethodChannel.Result? = null
    private var pendingAudioResult: MethodChannel.Result? = null
    private var pendingVaultImportResult: MethodChannel.Result? = null
    private var pendingVaultImportPass: String = ""

    private var pendingShortcutTab: Int? = null
    private var pendingSharedUri: Uri? = null
    private var pendingSharedMime: String? = null

    private fun captureLaunchIntent(intent: Intent?) {
        if (intent == null) return
        val tabStr = intent.getStringExtra("turboswap_tab")
        val tabInt = tabStr?.toIntOrNull() ?: intent.getIntExtra("turboswap_tab", -1)
        if (tabInt in 0..5) pendingShortcutTab = tabInt

        if (intent.action == Intent.ACTION_SEND) {
            val mime = intent.type ?: ""
            @Suppress("DEPRECATION")
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (uri != null) {
                pendingSharedUri = uri
                pendingSharedMime = mime
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureLaunchIntent(intent)
    }

    private fun parseGenerateOptions(call: MethodCall): GenerateOptions {
        val weightsRaw = call.argument<List<Double>>("sourceWeights") ?: emptyList()
        return GenerateOptions(
            hdRestore = call.argument<Boolean>("hdRestore") ?: true,
            keepOcclusion = call.argument<Boolean>("keepOcclusion") ?: true,
            identityBlend = (call.argument<Double>("identityBlend") ?: 1.0).toFloat(),
            skinMatch = (call.argument<Double>("skinMatch") ?: 0.94).toFloat(),
            relight = (call.argument<Double>("relight") ?: 0.85).toFloat(),
            feather = (call.argument<Double>("feather") ?: 0.78).toFloat(),
            antiMosaic = (call.argument<Double>("antiMosaic") ?: 0.65).toFloat(),
            restoreStrength = (call.argument<Double>("restoreStrength") ?: 0.72).toFloat(),
            swapAllFaces = call.argument<Boolean>("swapAllFaces") ?: false,
            upscale4x = call.argument<Boolean>("upscale4x") ?: false,
            maskExpand = (call.argument<Double>("maskExpand") ?: 0.0).toFloat(),
            gazePreserve = (call.argument<Double>("gazePreserve") ?: 0.0).toFloat(),
            sourceWeights = weightsRaw.map { it.toFloat() }
        )
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        captureLaunchIntent(intent)

        flutterEngine.platformViewsController.registry.registerViewFactory(
            "turboswap/inline_video",
            InlineVideoViewFactory(flutterEngine.dartExecutor.binaryMessenger)
        )

        EventChannel(flutterEngine.dartExecutor.binaryMessenger, MODEL_EVENTS).setStreamHandler(
            object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                    ModelHubManager.eventSink = { payload ->
                        mainHandler.post { events?.success(payload) }
                    }
                }
                override fun onCancel(arguments: Any?) { ModelHubManager.eventSink = null }
            }
        )

        EventChannel(flutterEngine.dartExecutor.binaryMessenger, VIDEO_EVENTS).setStreamHandler(
            object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                    VideoSwapEngine.eventSink = { payload ->
                        mainHandler.post { events?.success(payload) }
                    }
                }
                override fun onCancel(arguments: Any?) { VideoSwapEngine.eventSink = null }
            }
        )

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "warmUp" -> {
                    uiScope.launch {
                        try {
                            val hw = SwapController.warmUp(applicationContext)
                            val settings = AppSettings.load(applicationContext)
                            result.success(
                                mapOf(
                                    "supported" to hw.isFullySupported,
                                    "apiLevel" to hw.apiLevel,
                                    "ramGb" to hw.ramGb.toDouble(),
                                    "ramMb" to hw.ramTotalMb,
                                    "chipset" to hw.chipset.label,
                                    "socLabel" to hw.socLabel,
                                    "gpuProfile" to hw.gpuProfile,
                                    "coreModelsReady" to ModelHubManager.areCoreModelsReady(applicationContext),
                                    "capabilities" to NeuralFaceEngine.activeCapabilities(),
                                    "settings" to settings.toMap(),
                                    "studio" to SwapController.getStudioSnapshot(),
                                    "versionName" to BuildConfig.VERSION_NAME,
                                    "versionCode" to BuildConfig.VERSION_CODE
                                )
                            )
                        } catch (t: Throwable) {
                            result.error("WARMUP_ERR", t.message, null)
                        }
                    }
                }

                "consumePendingLaunch" -> {
                    val tab = pendingShortcutTab
                    val sUri = pendingSharedUri
                    val sMime = pendingSharedMime
                    pendingShortcutTab = null
                    pendingSharedUri = null
                    pendingSharedMime = null
                    if (sUri != null) {
                        uiScope.launch {
                            try {
                                if (sMime?.startsWith("video/") == true) {
                                    val vid = VideoSwapEngine.inspectVideo(applicationContext, sUri)
                                    result.success(mapOf("tab" to 1, "sharedType" to "video", "video" to vid))
                                } else {
                                    val snap = SwapController.addTargetsFromUris(applicationContext, listOf(sUri), false)
                                    result.success(mapOf("tab" to 0, "sharedType" to "image", "studio" to snap))
                                }
                            } catch (_: Throwable) {
                                result.success(mapOf("tab" to tab))
                            }
                        }
                    } else {
                        result.success(mapOf("tab" to tab))
                    }
                }

                "getSettings" -> result.success(AppSettings.load(applicationContext).toMap())

                "updateSettings" -> {
                    val patch = (call.arguments as? Map<*, *>)?.entries
                        ?.mapNotNull { (k, v) -> (k as? String)?.let { it to v } }
                        ?.toMap() ?: emptyMap()
                    result.success(AppSettings.update(applicationContext, patch).toMap())
                }

                "clearPreviewCache" -> {
                    result.success(mapOf("freedBytes" to ModelHubManager.clearPreviewCache(applicationContext)))
                }

                "getDynamicSeedColor" -> {
                    val colorInt: Int? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        try { getColor(android.R.color.system_accent1_500) } catch (_: Throwable) { null }
                    } else null
                    result.success(colorInt)
                }

                "pickAndAnalyzeImage" -> {
                    if (pendingImageResult != null) {
                        result.error("BUSY", "Picker already open", null); return@setMethodCallHandler
                    }
                    pendingImageRole = call.argument<String>("role") ?: "target"
                    val allowMultiple = call.argument<Boolean>("multiple") ?: true
                    pendingReplaceSingle = call.argument<Boolean>("replace") ?: false
                    pendingImageResult = result
                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                            type = "image/*"
                            if (allowMultiple) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 16)
                        }
                    } else {
                        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "image/*"
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple)
                        }
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, REQ_PICK_IMAGE)
                }

                "pasteClipboardImage" -> {
                    val role = call.argument<String>("role") ?: "target"
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val item = cm.primaryClip?.getItemAt(0)
                    val uri = item?.uri
                    if (uri == null) {
                        result.success(mapOf("ok" to false, "error" to "No image found on clipboard"))
                        return@setMethodCallHandler
                    }
                    uiScope.launch {
                        try {
                            val snap = when (role) {
                                "source" -> SwapController.addSourcesFromUris(applicationContext, listOf(uri), false, false)
                                "video_source" -> VideoSwapEngine.addVideoSourcesFromUris(applicationContext, listOf(uri), false)
                                else -> SwapController.addTargetsFromUris(applicationContext, listOf(uri), false)
                            }
                            result.success(mapOf("ok" to true, "snapshot" to snap))
                        } catch (t: Throwable) {
                            result.success(mapOf("ok" to false, "error" to (t.message ?: "Clipboard paste failed")))
                        }
                    }
                }

                "removeItem" -> {
                    val role = call.argument<String>("role") ?: "target"
                    val index = call.argument<Int>("index") ?: 0
                    uiScope.launch {
                        val snap = when (role) {
                            "source" -> SwapController.removeSourceAt(index, isSide = false)
                            "side" -> SwapController.removeSourceAt(index, isSide = true)
                            else -> SwapController.removeTargetAt(index)
                        }
                        result.success(snap)
                    }
                }

                "clearTarget" -> {
                    val index = call.argument<Int>("index") ?: -1
                    result.success(SwapController.clearTarget(applicationContext, index))
                }

                "undoClearTarget" -> result.success(SwapController.undoClearTarget())

                "selectTargetIndex" -> {
                    val index = call.argument<Int>("index") ?: 0
                    uiScope.launch { result.success(SwapController.selectTargetIndex(index)) }
                }

                "selectFace" -> {
                    val role = call.argument<String>("role") ?: "target"
                    val faceIdx = call.argument<Int>("index") ?: 0
                    val itemIdx = call.argument<Int>("itemIndex") ?: 0
                    uiScope.launch {
                        val res = if (role == "source") SwapController.selectSourceFace(itemIdx, faceIdx)
                        else SwapController.selectTargetFace(faceIdx)
                        result.success(res)
                    }
                }

                "applyManualRescue" -> {
                    val ptsList = call.argument<List<Double>>("points") ?: emptyList()
                    val yawHint = (call.argument<Double>("yawHint") ?: 0.0).toFloat()
                    val arr = FloatArray(ptsList.size) { i -> ptsList[i].toFloat() }
                    uiScope.launch { result.success(SwapController.applyManualRescue(arr, yawHint)) }
                }

                "generate" -> {
                    val opts = parseGenerateOptions(call)
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    uiScope.launch {
                        try { result.success(SwapController.generatePreview(applicationContext, opts, targetIdx)) }
                        catch (t: Throwable) { result.success(mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName))) }
                    }
                }

                "generate3UpSwapperGrid" -> {
                    val opts = parseGenerateOptions(call)
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    uiScope.launch {
                        try { result.success(SwapController.generate3UpSwapperGrid(applicationContext, opts, targetIdx)) }
                        catch (t: Throwable) { result.success(mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName))) }
                    }
                }

                "autoCrossSwap" -> {
                    val opts = parseGenerateOptions(call)
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    uiScope.launch {
                        try { result.success(SwapController.autoCrossSwapFaces(applicationContext, opts, targetIdx)) }
                        catch (t: Throwable) { result.success(mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName))) }
                    }
                }

                "chainTargetFromResult" -> {
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    uiScope.launch {
                        result.success(SwapController.chainTargetFromResult(applicationContext, targetIdx))
                    }
                }

                "applyStudioProGrade" -> {
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    val raw = call.argument<List<Double>>("params") ?: emptyList()
                    val arr = FloatArray(24) { i -> raw.getOrElse(i) { 0.0 }.toFloat() }
                    uiScope.launch {
                        result.success(SwapController.applyStudioProGrade(applicationContext, targetIdx, arr))
                    }
                }

                "applyStudioBrushStroke" -> {
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    val cx = (call.argument<Double>("cxNorm") ?: 0.5).toFloat()
                    val cy = (call.argument<Double>("cyNorm") ?: 0.5).toFloat()
                    val rad = (call.argument<Double>("radiusPx") ?: 32.0).toFloat()
                    val mode = call.argument<Int>("mode") ?: 0
                    val str = (call.argument<Double>("strength") ?: 0.85).toFloat()
                    uiScope.launch {
                        result.success(SwapController.applyStudioBrushStroke(applicationContext, targetIdx, cx, cy, rad, mode, str))
                    }
                }

                "exportStudioArtifact" -> {
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    val kind = call.argument<String>("kind") ?: "collage_2x"
                    uiScope.launch {
                        val res = SwapController.exportStudioArtifact(applicationContext, targetIdx, kind)
                        if (res["ok"] == true) {
                            val path = res["path"] as String
                            val file = File(path)
                            val uri = VaultManager.getShareUri(applicationContext, file)
                            val mime = when {
                                path.endsWith(".mp4") -> "video/mp4"
                                path.endsWith(".zip") -> "application/zip"
                                path.endsWith(".png") -> "image/png"
                                else -> "image/jpeg"
                            }
                            try {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = mime
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                startActivity(Intent.createChooser(intent, "Share Export"))
                            } catch (_: Throwable) {}
                        }
                        result.success(res)
                    }
                }

                "generateBatch" -> {
                    val opts = parseGenerateOptions(call)
                    val batchMode = call.argument<String>("batchMode") ?: "fused"
                    uiScope.launch {
                        try { result.success(SwapController.generateBatch(applicationContext, opts, batchMode)) }
                        catch (t: Throwable) { result.success(mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName))) }
                    }
                }

                "saveFullRes" -> {
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    val overridePath = call.argument<String>("overridePath")
                    uiScope.launch {
                        try { result.success(SwapController.saveTargetToGallery(applicationContext, targetIdx, overridePath)) }
                        catch (t: Throwable) { result.success(mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName))) }
                    }
                }

                "saveAllToGallery" -> {
                    val batchMode = call.argument<String>("batchMode") ?: "fused"
                    uiScope.launch {
                        try { result.success(SwapController.saveAllToGallery(applicationContext, batchMode)) }
                        catch (t: Throwable) { result.success(mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName))) }
                    }
                }

                "clearAll" -> result.success(SwapController.clearAll(applicationContext))

                "getModelsStatus" -> {
                    result.success(ModelHubManager.getStatusSnapshot(applicationContext) + mapOf("capabilities" to NeuralFaceEngine.activeCapabilities()))
                }

                "startDownload" -> {
                    ModelHubManager.startDownload(applicationContext, call.argument<List<String>>("ids") ?: emptyList())
                    result.success(true)
                }

                "downloadModelBundle" -> {
                    val packId = call.argument<String>("packId") ?: "starter"
                    result.success(ModelHubManager.downloadBundle(applicationContext, packId))
                }

                "verifyModelIntegrity" -> {
                    val id = call.argument<String>("id") ?: ""
                    uiScope.launch(Dispatchers.IO) {
                        val out = ModelHubManager.verifyModelIntegrity(applicationContext, id)
                        withContext(Dispatchers.Main.immediate) { result.success(out) }
                    }
                }

                "runModelBenchmark" -> {
                    uiScope.launch(Dispatchers.Default) {
                        val out = NeuralFaceEngine.runQuickBenchmark(applicationContext)
                        withContext(Dispatchers.Main.immediate) { result.success(out) }
                    }
                }

                "cancelDownload" -> {
                    ModelHubManager.cancelDownload(call.argument<String>("id"))
                    result.success(true)
                }

                "deleteModel" -> result.success(ModelHubManager.deleteModel(applicationContext, call.argument<String>("id") ?: ""))

                "setMirrorUrl" -> {
                    ModelHubManager.setMirrorUrl(applicationContext, call.argument<String>("url") ?: "")
                    result.success(true)
                }

                "importOnnxFile" -> {
                    if (pendingOnnxResult != null) { result.error("BUSY", "File picker already open", null); return@setMethodCallHandler }
                    pendingOnnxSlotId = call.argument<String>("slotId")
                    pendingOnnxResult = result
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                    }, REQ_PICK_ONNX)
                }

                "pickVideo" -> {
                    if (pendingVideoResult != null) { result.error("BUSY", "Video picker already open", null); return@setMethodCallHandler }
                    pendingVideoResult = result
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "video/*"
                    }, REQ_PICK_VIDEO)
                }

                "addExtraVideoClip" -> {
                    if (pendingExtraVideoResult != null) { result.error("BUSY", "Video picker already open", null); return@setMethodCallHandler }
                    pendingExtraVideoResult = result
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "video/*"
                    }, REQ_PICK_EXTRA_VIDEO)
                }

                "clearExtraVideoClips" -> result.success(VideoSwapEngine.clearExtraClips())

                "sendVideoFrameToStudio" -> {
                    val ms = (call.argument<Number>("timeMs") ?: 0).toLong()
                    uiScope.launch { result.success(VideoSwapEngine.sendFrameToStudio(applicationContext, ms)) }
                }

                "pickBgmAudio" -> {
                    if (pendingAudioResult != null) { result.error("BUSY", "Audio picker already open", null); return@setMethodCallHandler }
                    pendingAudioResult = result
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "audio/*"
                    }, REQ_PICK_AUDIO)
                }

                "clearVideo" -> result.success(VideoSwapEngine.clearVideo())
                "undoClearVideo" -> result.success(VideoSwapEngine.undoClearVideo())
                "clearVideoSources" -> result.success(VideoSwapEngine.clearVideoSources())
                "removeVideoSource" -> result.success(VideoSwapEngine.removeVideoSource(call.argument<String>("id") ?: ""))

                "extractVideoFrameThumb" -> {
                    val ms = (call.argument<Number>("timeMs") ?: 0).toLong()
                    uiScope.launch { result.success(VideoSwapEngine.extractFrameThumbnail(applicationContext, ms)) }
                }

                "getVideoWaveform" -> {
                    val bars = call.argument<Int>("bars") ?: 100
                    uiScope.launch { result.success(VideoSwapEngine.getWaveformPeaks(applicationContext, bars)) }
                }

                "setVideoRuntimeFlags" -> {
                    VideoSwapEngine.setRuntimeFlags(
                        livePreview = call.argument<Boolean>("livePreview"),
                        showMetrics = call.argument<Boolean>("showMetrics"),
                        faceRecMetric = call.argument<Boolean>("faceRecMetric")
                    )
                    result.success(true)
                }

                "getVideoStatus" -> result.success(VideoSwapEngine.getStatusSnapshot())

                "startVideoSwap" -> {
                    val gradeRaw = call.argument<List<Double>>("gradeParams") ?: emptyList()
                    val gradeArr = FloatArray(24) { i -> gradeRaw.getOrElse(i) { 0.0 }.toFloat() }
                    val opts = VideoSwapOptions(
                        mode = call.argument<String>("mode") ?: "adaptive_neural",
                        keyframeInterval = call.argument<Int>("keyframeInterval") ?: 3,
                        maxResolution = call.argument<Int>("maxResolution") ?: 720,
                        fpsCap = call.argument<Int>("fpsCap") ?: 0,
                        trimStartMs = (call.argument<Number>("trimStartMs") ?: 0).toLong(),
                        trimEndMs = (call.argument<Number>("trimEndMs") ?: 0).toLong(),
                        keepOcclusion = call.argument<Boolean>("keepOcclusion") ?: false,
                        hdRestore256 = call.argument<Boolean>("hdRestore256") ?: false,
                        livePreview = call.argument<Boolean>("livePreview") ?: true,
                        showMetrics = call.argument<Boolean>("showMetrics") ?: true,
                        faceRecMetric = call.argument<Boolean>("faceRecMetric") ?: false,
                        keepPartialOnCancel = call.argument<Boolean>("keepPartialOnCancel") ?: true,
                        identityBlend = (call.argument<Double>("identityBlend") ?: 1.0).toFloat(),
                        skinMatch = (call.argument<Double>("skinMatch") ?: 0.94).toFloat(),
                        relight = (call.argument<Double>("relight") ?: 0.85).toFloat(),
                        feather = (call.argument<Double>("feather") ?: 0.78).toFloat(),
                        antiMosaic = (call.argument<Double>("antiMosaic") ?: 0.65).toFloat(),
                        editorOnlyNoSwap = call.argument<Boolean>("editorOnlyNoSwap") ?: false,
                        previewSnippet2s = call.argument<Boolean>("previewSnippet2s") ?: false,
                        speed = (call.argument<Double>("speed") ?: 1.0).toFloat(),
                        speedRampCurve = call.argument<String>("speedRampCurve") ?: "flat",
                        aspectRatio = call.argument<String>("aspectRatio") ?: "orig",
                        faceAutoZoom = call.argument<Boolean>("faceAutoZoom") ?: false,
                        blurredPad = call.argument<Boolean>("blurredPad") ?: true,
                        rotateDeg = call.argument<Int>("rotateDeg") ?: 0,
                        flipH = call.argument<Boolean>("flipH") ?: false,
                        flipV = call.argument<Boolean>("flipV") ?: false,
                        cutSegmentsJson = call.argument<String>("cutSegmentsJson") ?: "",
                        freezeAtMs = (call.argument<Number>("freezeAtMs") ?: -1).toLong(),
                        freezeHoldMs = (call.argument<Number>("freezeHoldMs") ?: 0).toLong(),
                        dualFaceMode = call.argument<String>("dualFaceMode") ?: "single",
                        morphCurve = call.argument<String>("morphCurve") ?: "linear",
                        splitScreenBeforeAfter = call.argument<Boolean>("splitScreenBeforeAfter") ?: false,
                        exportFormat = call.argument<String>("exportFormat") ?: "mp4",
                        maskExpand = (call.argument<Double>("maskExpand") ?: 0.0).toFloat(),
                        opticalFlowTracking = call.argument<Boolean>("opticalFlowTracking") ?: true,
                        temporalOccReuse = call.argument<Boolean>("temporalOccReuse") ?: true,
                        fast4TapShader = call.argument<Boolean>("fast4TapShader") ?: true,
                        gradeParams24 = gradeArr,
                        vhsRetro = (call.argument<Double>("vhsRetro") ?: 0.0).toFloat(),
                        halation = (call.argument<Double>("halation") ?: 0.0).toFloat(),
                        glitchFx = (call.argument<Double>("glitchFx") ?: 0.0).toFloat(),
                        kenBurnsZoom = (call.argument<Double>("kenBurnsZoom") ?: 0.0).toFloat(),
                        playbackMode = call.argument<String>("playbackMode") ?: "normal",
                        captionText = call.argument<String>("captionText") ?: "",
                        captionPosition = call.argument<String>("captionPosition") ?: "bottom",
                        watermarkEnabled = call.argument<Boolean>("watermarkEnabled") ?: false,
                        privacyBlurBystanders = call.argument<Boolean>("privacyBlurBystanders") ?: false,
                        portraitBokeh = call.argument<Boolean>("portraitBokeh") ?: false,
                        bokehStrength = (call.argument<Double>("bokehStrength") ?: 0.65).toFloat(),
                        identityReLock = call.argument<Boolean>("identityReLock") ?: true,
                        audioMix = AudioMixOptions(
                            originalVolume = (call.argument<Double>("origAudioVol") ?: 1.0).toFloat(),
                            bgmUri = call.argument<String>("bgmUri"),
                            bgmVolume = (call.argument<Double>("bgmVol") ?: 0.35).toFloat(),
                            autoDucking = call.argument<Boolean>("autoDucking") ?: true,
                            speed = (call.argument<Double>("speed") ?: 1.0).toFloat(),
                            eqBass = (call.argument<Double>("eqBass") ?: 0.0).toFloat(),
                            eqMid = (call.argument<Double>("eqMid") ?: 0.0).toFloat(),
                            eqTreble = (call.argument<Double>("eqTreble") ?: 0.0).toFloat(),
                            voiceFx = call.argument<String>("voiceFx") ?: "none"
                        )
                    )
                    result.success(VideoSwapEngine.startVideoSwap(applicationContext, opts))
                }

                "cancelVideoSwap" -> { VideoSwapEngine.cancelProcessing(); result.success(true) }
                "saveVideoToGallery" -> uiScope.launch { result.success(VideoSwapEngine.saveVideoToGallery(applicationContext)) }

                "playOutputVideo" -> {
                    val outFile = VideoSwapEngine.lastOutputFile
                    if (outFile == null || !outFile.exists()) {
                        result.success(mapOf("ok" to false, "error" to "No rendered video yet")); return@setMethodCallHandler
                    }
                    try {
                        val contentUri = FileProvider.getUriForFile(applicationContext, "${BuildConfig.APPLICATION_ID}.fileprovider", outFile)
                        val mime = if (outFile.name.endsWith(".gif")) "image/gif" else "video/mp4"
                        startActivity(Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(contentUri, mime)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        })
                        result.success(mapOf("ok" to true))
                    } catch (t: Throwable) {
                        result.success(mapOf("ok" to false, "error" to (t.message ?: "No viewer found")))
                    }
                }

                // --- App-Only Gallery Vault + Folders/Favorites/Trash/PDF/AES/Biometric ---
                "getVaultItems" -> {
                    uiScope.launch(Dispatchers.IO) {
                        val payload = mapOf(
                            "items" to VaultManager.listItems(applicationContext),
                            "totalBytes" to VaultManager.totalBytes(applicationContext)
                        )
                        withContext(Dispatchers.Main.immediate) { result.success(payload) }
                    }
                }

                "setVaultFavorite" -> result.success(VaultManager.setFavorite(applicationContext, call.argument<String>("id") ?: "", call.argument<Boolean>("favorite") ?: false))
                "moveVaultFolder" -> result.success(VaultManager.moveToFolder(applicationContext, call.argument<String>("id") ?: "", call.argument<String>("folder") ?: "Default"))
                "renameVaultItem" -> result.success(VaultManager.renameAndTag(applicationContext, call.argument<String>("id") ?: "", call.argument<String>("title"), call.argument<String>("tags")))
                "setVaultTrashed" -> result.success(VaultManager.setTrashed(applicationContext, call.argument<String>("id") ?: "", call.argument<Boolean>("trashed") ?: true))
                "emptyVaultTrash" -> result.success(VaultManager.emptyTrash(applicationContext))
                "deleteVaultItem" -> result.success(VaultManager.deleteItem(applicationContext, call.argument<String>("id") ?: ""))
                "clearVault" -> result.success(mapOf("freedBytes" to VaultManager.clearAll(applicationContext)))

                "exportVaultPdfLookbook" -> {
                    uiScope.launch(Dispatchers.IO) {
                        val outPdf = File(File(cacheDir, "exports").apply { mkdirs() }, "TurboSwap_Lookbook_${System.currentTimeMillis()}.pdf")
                        val items = VaultManager.listRawItems(applicationContext).filter { !it.trashed }
                        val ok = VaultSecurity.exportPdfLookbook(items, outPdf)
                        withContext(Dispatchers.Main.immediate) {
                            if (ok) {
                                try {
                                    val uri = VaultManager.getShareUri(applicationContext, outPdf)
                                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                        type = "application/pdf"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }, "Share PDF Lookbook"))
                                } catch (_: Throwable) {}
                                result.success(mapOf("ok" to true, "path" to outPdf.absolutePath))
                            } else result.success(mapOf("ok" to false, "error" to "No photos in Vault to build Lookbook"))
                        }
                    }
                }

                "exportEncryptedVault" -> {
                    val pass = call.argument<String>("passphrase") ?: ""
                    uiScope.launch(Dispatchers.IO) {
                        val outFile = File(File(cacheDir, "exports").apply { mkdirs() }, "TurboSwap_Backup_${System.currentTimeMillis()}.tsvault")
                        val items = VaultManager.listRawItems(applicationContext).filter { !it.trashed }
                        val ok = VaultSecurity.exportEncryptedVault(items, pass, outFile)
                        withContext(Dispatchers.Main.immediate) {
                            if (ok) {
                                try {
                                    val uri = VaultManager.getShareUri(applicationContext, outFile)
                                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                        type = "application/octet-stream"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }, "Save Encrypted .tsvault"))
                                } catch (_: Throwable) {}
                                result.success(mapOf("ok" to true, "path" to outFile.absolutePath))
                            } else result.success(mapOf("ok" to false, "error" to "Passphrase >= 4 chars & non-empty Vault required"))
                        }
                    }
                }

                "importEncryptedVault" -> {
                    if (pendingVaultImportResult != null) { result.error("BUSY", "Picker busy", null); return@setMethodCallHandler }
                    pendingVaultImportPass = call.argument<String>("passphrase") ?: ""
                    pendingVaultImportResult = result
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                    }, REQ_PICK_TSVAULT)
                }

                "setVaultPin" -> {
                    val pin = call.argument<String>("pin") ?: ""
                    val hash = if (pin.isBlank()) "" else VaultSecurity.hashPin(pin)
                    AppSettings.update(applicationContext, mapOf("vaultPinHash" to hash))
                    result.success(true)
                }

                "verifyVaultPin" -> {
                    val pin = call.argument<String>("pin") ?: ""
                    val stored = AppSettings.load(applicationContext).vaultPinHash
                    result.success(VaultSecurity.verifyPin(pin, stored))
                }

                "authenticateBiometric" -> {
                    try {
                        val bm = getSystemService(Context.BIOMETRIC_SERVICE) as BiometricManager
                        val canAuth = bm.canAuthenticate(
                            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                        )
                        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
                            result.success(mapOf("ok" to false, "error" to "Biometric/Device Lock not enrolled"))
                            return@setMethodCallHandler
                        }
                        val prompt = BiometricPrompt.Builder(this)
                            .setTitle("Unlock TurboSwap Vault")
                            .setSubtitle("Verify identity to view private creations")
                            .setAllowedAuthenticators(
                                BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                            )
                            .build()
                        prompt.authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) {
                                result.success(mapOf("ok" to true))
                            }
                            override fun onAuthenticationError(code: Int, err: CharSequence?) {
                                result.success(mapOf("ok" to false, "error" to (err?.toString() ?: "Auth cancelled")))
                            }
                        })
                    } catch (t: Throwable) {
                        result.success(mapOf("ok" to false, "error" to (t.message ?: "Biometric unavailable")))
                    }
                }

                "exportVaultToGallery" -> {
                    val id = call.argument<String>("id") ?: ""
                    uiScope.launch(Dispatchers.IO) {
                        val out = VaultManager.exportToAndroidGallery(applicationContext, id)
                        withContext(Dispatchers.Main.immediate) { result.success(out) }
                    }
                }

                "playVaultVideo" -> {
                    val id = call.argument<String>("id") ?: ""
                    val item = VaultManager.getItem(applicationContext, id)
                    val file = item?.let { File(it.filePath) }
                    if (file == null || !file.exists()) {
                        result.success(mapOf("ok" to false, "error" to "File missing")); return@setMethodCallHandler
                    }
                    try {
                        val uri = VaultManager.getShareUri(applicationContext, file)
                        val mime = if (item.type == "gif") "image/gif" else "video/mp4"
                        startActivity(Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, mime); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        })
                        result.success(mapOf("ok" to true))
                    } catch (t: Throwable) {
                        result.success(mapOf("ok" to false, "error" to (t.message ?: "No player found")))
                    }
                }

                "shareVaultItem" -> {
                    val id = call.argument<String>("id") ?: ""
                    val item = VaultManager.getItem(applicationContext, id)
                    val file = item?.let { File(it.filePath) }
                    if (file == null || !file.exists()) {
                        result.success(mapOf("ok" to false, "error" to "File missing")); return@setMethodCallHandler
                    }
                    try {
                        val uri = VaultManager.getShareUri(applicationContext, file)
                        val mime = when (item.type) { "video" -> "video/mp4"; "gif" -> "image/gif"; else -> "image/jpeg" }
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = mime; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }, "Share via"))
                        result.success(mapOf("ok" to true))
                    } catch (t: Throwable) {
                        result.success(mapOf("ok" to false, "error" to (t.message ?: "Share failed")))
                    }
                }

                "sendVaultPhotoToStudio" -> {
                    val id = call.argument<String>("id") ?: ""
                    val item = VaultManager.getItem(applicationContext, id)
                    val file = item?.let { File(it.filePath) }
                    if (file == null || !file.exists() || item.type != "photo") {
                        result.success(mapOf("ok" to false, "error" to "Photo not found")); return@setMethodCallHandler
                    }
                    uiScope.launch {
                        val snap = SwapController.addTargetsFromUris(applicationContext, listOf(Uri.fromFile(file)), false)
                        result.success(mapOf("ok" to true, "snapshot" to snap))
                    }
                }

                "sendVaultVideoToEditor" -> {
                    val id = call.argument<String>("id") ?: ""
                    val item = VaultManager.getItem(applicationContext, id)
                    val file = item?.let { File(it.filePath) }
                    if (file == null || !file.exists() || item.type != "video") {
                        result.success(mapOf("ok" to false, "error" to "Video not found")); return@setMethodCallHandler
                    }
                    uiScope.launch {
                        val info = VideoSwapEngine.inspectVideo(applicationContext, Uri.fromFile(file))
                        result.success(info + mapOf("ok" to (info["ready"] == true)))
                    }
                }

                "exportVaultZip" -> {
                    val idsRaw = call.argument<List<*>>("ids") ?: emptyList<Any>()
                    val ids = idsRaw.mapNotNull { it?.toString() }
                    uiScope.launch(Dispatchers.IO) {
                        val outZip = File(File(cacheDir, "exports").apply { mkdirs() }, "TurboSwap_Vault_${System.currentTimeMillis()}.zip")
                        val count = VaultManager.exportZipArchive(applicationContext, ids, outZip)
                        withContext(Dispatchers.Main.immediate) {
                            if (count > 0 && outZip.exists()) {
                                try {
                                    val uri = VaultManager.getShareUri(applicationContext, outZip)
                                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                        type = "application/zip"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }, "Share Vault Archive ($count items)"))
                                } catch (_: Throwable) {}
                                result.success(mapOf("ok" to true, "count" to count, "path" to outZip.absolutePath))
                            } else {
                                result.success(mapOf("ok" to false, "error" to "No files available to zip"))
                            }
                        }
                    }
                }

                "enhanceActiveTarget" -> {
                    val strength = (call.argument<Double>("restoreStrength") ?: 0.72).toFloat()
                    val upscale4x = call.argument<Boolean>("upscale4x") ?: false
                    uiScope.launch {
                        try { result.success(SwapController.enhanceActiveTarget(applicationContext, strength, upscale4x)) }
                        catch (t: Throwable) { result.success(mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName))) }
                    }
                }

                "listPersonas" -> result.success(PersonaVault.listPersonas(applicationContext).map { it.toMap() })
                "savePersona" -> {
                    val name = call.argument<String>("name") ?: "Persona"
                    uiScope.launch(Dispatchers.Default) {
                        val out = SwapController.saveCurrentPersona(applicationContext, name)
                        withContext(Dispatchers.Main.immediate) { result.success(out) }
                    }
                }
                "applyPersona" -> {
                    val id = call.argument<String>("id")
                    uiScope.launch(Dispatchers.Default) {
                        val snap = SwapController.applyPersona(applicationContext, id)
                        withContext(Dispatchers.Main.immediate) { result.success(snap) }
                    }
                }
                "deletePersona" -> result.success(PersonaVault.deletePersona(applicationContext, call.argument<String>("id") ?: ""))
                "assignFacePersona" -> result.success(
                    SwapController.assignFacePersona(
                        call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex,
                        call.argument<Int>("faceIndex") ?: 0,
                        call.argument<String>("personaId")
                    )
                )

                "shareStudioResult" -> {
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    val mode = call.argument<String>("mode") ?: "card"
                    uiScope.launch(Dispatchers.IO) {
                        val slot = SwapController.targetItems.getOrNull(targetIdx)
                        val file = if (mode == "card") SwapController.createComparisonCardFile(applicationContext, targetIdx)
                        else slot?.resultPath?.let { File(it) }
                        if (file == null || !file.exists()) {
                            withContext(Dispatchers.Main.immediate) { result.success(mapOf("ok" to false, "error" to "Generate a swap first")) }
                            return@launch
                        }
                        val uri = VaultManager.getShareUri(applicationContext, file)
                        withContext(Dispatchers.Main.immediate) {
                            try {
                                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                    type = "image/jpeg"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }, "Share TurboSwap"))
                                result.success(mapOf("ok" to true))
                            } catch (t: Throwable) {
                                result.success(mapOf("ok" to false, "error" to (t.message ?: "Share failed")))
                            }
                        }
                    }
                }

                "getAboutInfo" -> {
                    uiScope.launch {
                        val entries = withContext(Dispatchers.IO) {
                            try {
                                val json = assets.open("changelog.json").bufferedReader().use { it.readText() }
                                val arr = JSONArray(json)
                                List(arr.length()) { i ->
                                    val o = arr.getJSONObject(i)
                                    mapOf(
                                        "version" to o.optString("version"),
                                        "build" to o.optInt("build"),
                                        "date" to o.optString("date"),
                                        "title" to o.optString("title"),
                                        "notes" to o.optString("notes")
                                    )
                                }
                            } catch (_: Throwable) { emptyList<Map<String, Any>>() }
                        }
                        val hw = SwapController.lastHardwareReport
                        result.success(
                            mapOf(
                                "versionName" to BuildConfig.VERSION_NAME,
                                "versionCode" to BuildConfig.VERSION_CODE,
                                "chipset" to (hw?.chipset?.label ?: "Unknown"),
                                "socLabel" to (hw?.socLabel ?: "Unknown"),
                                "gpuProfile" to (hw?.gpuProfile ?: "Unknown"),
                                "ramGb" to (hw?.ramGb?.toDouble() ?: 0.0),
                                "ramMb" to (hw?.ramTotalMb ?: 0L),
                                "ramSupported" to (hw?.ramSupported ?: true),
                                "apiLevel" to (hw?.apiLevel ?: Build.VERSION.SDK_INT),
                                "osSupported" to (hw?.osSupported ?: true),
                                "executionMode" to NeuralFaceEngine.executionModeLabel,
                                "capabilities" to NeuralFaceEngine.activeCapabilities(),
                                "devEmail" to AppSettings.load(applicationContext).devEmail,
                                "changelog" to entries
                            )
                        )
                    }
                }

                "getDebugLogs" -> {
                    uiScope.launch(Dispatchers.IO) {
                        val txt = AppLogger.readRecent(applicationContext, 250)
                        val bytes = AppLogger.sizeBytes(applicationContext)
                        val enabled = AppSettings.isDebugLoggingEnabled(applicationContext)
                        withContext(Dispatchers.Main.immediate) {
                            result.success(mapOf("logs" to txt, "sizeBytes" to bytes, "enabled" to enabled))
                        }
                    }
                }

                "clearDebugLogs" -> {
                    AppLogger.clear(applicationContext)
                    result.success(true)
                }

                "exportBugReport" -> {
                    val category = call.argument<String>("category") ?: "General Bug"
                    val description = call.argument<String>("description") ?: ""
                    val includeLogs = call.argument<Boolean>("includeLogs") ?: true
                    val devEmail = (call.argument<String>("email") ?: AppSettings.load(applicationContext).devEmail).trim()
                    uiScope.launch(Dispatchers.IO) {
                        val reportFile = AppLogger.createBugReportFile(applicationContext, category, description, includeLogs)
                        withContext(Dispatchers.Main.immediate) {
                            try {
                                val uri = VaultManager.getShareUri(applicationContext, reportFile)
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    if (devEmail.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(devEmail))
                                    putExtra(Intent.EXTRA_SUBJECT, "[TurboSwap v${BuildConfig.VERSION_NAME}] $category")
                                    putExtra(
                                        Intent.EXTRA_TEXT,
                                        "Category: $category\n\n$description\n\n(Diagnostic report attached: ${reportFile.name})"
                                    )
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                startActivity(Intent.createChooser(sendIntent, "Send Bug Report"))
                                result.success(mapOf("ok" to true, "path" to reportFile.absolutePath))
                            } catch (t: Throwable) {
                                result.success(mapOf("ok" to false, "error" to (t.message ?: "No email/share app found"), "path" to reportFile.absolutePath))
                            }
                        }
                    }
                }

                else -> result.notImplemented()
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == REQ_PICK_IMAGE) {
            val res = pendingImageResult ?: return
            pendingImageResult = null
            val uris = mutableListOf<Uri>()
            if (resultCode == Activity.RESULT_OK && data != null) {
                val clip = data.clipData
                if (clip != null && clip.itemCount > 0) {
                    for (i in 0 until clip.itemCount) clip.getItemAt(i)?.uri?.let { uris.add(it) }
                } else data.data?.let { uris.add(it) }
            }
            if (uris.isEmpty()) { res.success(mapOf("cancelled" to true)); return }
            val role = pendingImageRole
            val replace = pendingReplaceSingle
            uiScope.launch {
                try {
                    val out = when (role) {
                        "source" -> SwapController.addSourcesFromUris(applicationContext, uris, false, replace)
                        "side" -> SwapController.addSourcesFromUris(applicationContext, uris, true, replace)
                        "video_source" -> VideoSwapEngine.addVideoSourcesFromUris(applicationContext, uris, replace)
                        else -> SwapController.addTargetsFromUris(applicationContext, uris, replace)
                    }
                    res.success(out + mapOf("cancelled" to false))
                } catch (t: Throwable) {
                    res.success(mapOf("cancelled" to false, "ready" to false, "error" to (t.message ?: "Decode error")))
                }
            }
            return
        }

        if (requestCode == REQ_PICK_VIDEO) {
            val res = pendingVideoResult ?: return
            pendingVideoResult = null
            val uri: Uri? = if (resultCode == Activity.RESULT_OK) data?.data else null
            if (uri == null) { res.success(mapOf("cancelled" to true)); return }
            uiScope.launch {
                try {
                    val out = VideoSwapEngine.inspectVideo(applicationContext, uri)
                    res.success(out + mapOf("cancelled" to false))
                } catch (t: Throwable) {
                    res.success(mapOf("cancelled" to false, "ready" to false, "error" to (t.message ?: "Video read error")))
                }
            }
            return
        }

        if (requestCode == REQ_PICK_EXTRA_VIDEO) {
            val res = pendingExtraVideoResult ?: return
            pendingExtraVideoResult = null
            val uri: Uri? = if (resultCode == Activity.RESULT_OK) data?.data else null
            if (uri == null) { res.success(mapOf("cancelled" to true)); return }
            uiScope.launch {
                try {
                    val out = VideoSwapEngine.addExtraClip(applicationContext, uri)
                    res.success(out + mapOf("cancelled" to false))
                } catch (t: Throwable) {
                    res.success(mapOf("cancelled" to false, "ready" to false, "error" to (t.message ?: "Clip read error")))
                }
            }
            return
        }

        if (requestCode == REQ_PICK_AUDIO) {
            val res = pendingAudioResult ?: return
            pendingAudioResult = null
            val uri: Uri? = if (resultCode == Activity.RESULT_OK) data?.data else null
            if (uri == null) { res.success(mapOf("cancelled" to true)); return }
            res.success(mapOf("cancelled" to false, "uri" to uri.toString()))
            return
        }

        if (requestCode == REQ_PICK_TSVAULT) {
            val res = pendingVaultImportResult ?: return
            pendingVaultImportResult = null
            val pass = pendingVaultImportPass
            val uri: Uri? = if (resultCode == Activity.RESULT_OK) data?.data else null
            if (uri == null) { res.success(mapOf("ok" to false, "cancelled" to true)); return }
            uiScope.launch(Dispatchers.IO) {
                val tmp = File(cacheDir, "import_vault_${System.currentTimeMillis()}.tsvault")
                try {
                    contentResolver.openInputStream(uri)?.use { inp -> tmp.outputStream().use { out -> inp.copyTo(out) } }
                    val cnt = VaultSecurity.importEncryptedVault(applicationContext, tmp, pass)
                    withContext(Dispatchers.Main.immediate) {
                        res.success(mapOf("ok" to (cnt >= 0), "importedCount" to cnt, "error" to if (cnt < 0) "Wrong passphrase or corrupt .tsvault" else ""))
                    }
                } catch (t: Throwable) {
                    withContext(Dispatchers.Main.immediate) { res.success(mapOf("ok" to false, "error" to (t.message ?: "Import failed"))) }
                } finally {
                    try { tmp.delete() } catch (_: Throwable) {}
                }
            }
            return
        }

        if (requestCode == REQ_PICK_ONNX) {
            val res = pendingOnnxResult ?: return
            pendingOnnxResult = null
            val slotId = pendingOnnxSlotId
            pendingOnnxSlotId = null
            val uri: Uri? = if (resultCode == Activity.RESULT_OK) data?.data else null
            if (uri == null) { res.success(mapOf("cancelled" to true)); return }
            uiScope.launch(Dispatchers.IO) {
                val out = ModelHubManager.importLocalModel(applicationContext, uri, slotId)
                withContext(Dispatchers.Main.immediate) { res.success(out + mapOf("cancelled" to false)) }
            }
        }
    }

    override fun onDestroy() {
        uiScope.cancel()
        if (isFinishing) {
            try {
                VideoSwapEngine.cancelProcessing()
                ModelHubManager.cancelDownload(null)
                NeuralFaceEngine.release()
                NativeEngine.nativeReleaseEngine()
            } catch (_: Throwable) {}
        }
        super.onDestroy()
    }
}
