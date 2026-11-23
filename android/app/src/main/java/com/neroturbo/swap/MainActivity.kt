package com.neroturbo.swap

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.neroturbo.swap.engine.AppSettings
import com.neroturbo.swap.engine.GenerateOptions
import com.neroturbo.swap.engine.ModelHubManager
import com.neroturbo.swap.engine.NativeEngine
import com.neroturbo.swap.engine.NeuralFaceEngine
import com.neroturbo.swap.engine.PersonaVault
import com.neroturbo.swap.engine.SwapController
import com.neroturbo.swap.engine.VaultManager
import com.neroturbo.swap.engine.VideoSwapEngine
import java.io.File
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

class MainActivity : FlutterActivity() {

    companion object {
        private const val CHANNEL = "com.neroturbo.swap/engine"
        private const val MODEL_EVENTS = "com.neroturbo.swap/model_events"
        private const val VIDEO_EVENTS = "com.neroturbo.swap/video_events"
        private const val REQ_PICK_IMAGE = 7001
        private const val REQ_PICK_ONNX = 7002
        private const val REQ_PICK_VIDEO = 7003
    }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var pendingImageResult: MethodChannel.Result? = null
    private var pendingImageRole: String = "target" // "source", "side", "target", "video_source"
    private var pendingReplaceSingle: Boolean = false
    private var pendingOnnxResult: MethodChannel.Result? = null
    private var pendingOnnxSlotId: String? = null
    private var pendingVideoResult: MethodChannel.Result? = null

    private fun parseGenerateOptions(call: io.flutter.plugin.common.MethodCall): GenerateOptions {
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
            upscale4x = call.argument<Boolean>("upscale4x") ?: false
        )
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        EventChannel(flutterEngine.dartExecutor.binaryMessenger, MODEL_EVENTS).setStreamHandler(
            object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                    ModelHubManager.eventSink = { payload ->
                        mainHandler.post { events?.success(payload) }
                    }
                }

                override fun onCancel(arguments: Any?) {
                    ModelHubManager.eventSink = null
                }
            }
        )

        EventChannel(flutterEngine.dartExecutor.binaryMessenger, VIDEO_EVENTS).setStreamHandler(
            object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                    VideoSwapEngine.eventSink = { payload ->
                        mainHandler.post { events?.success(payload) }
                    }
                }

                override fun onCancel(arguments: Any?) {
                    VideoSwapEngine.eventSink = null
                }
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

                "getSettings" -> {
                    result.success(AppSettings.load(applicationContext).toMap())
                }

                "updateSettings" -> {
                    val patch = call.arguments as? Map<String, Any?> ?: emptyMap()
                    val updated = AppSettings.update(applicationContext, patch)
                    result.success(updated.toMap())
                }

                "clearPreviewCache" -> {
                    val freed = ModelHubManager.clearPreviewCache(applicationContext)
                    result.success(mapOf("freedBytes" to freed))
                }

                "getDynamicSeedColor" -> {
                    val colorInt: Int? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        try {
                            getColor(android.R.color.system_accent1_500)
                        } catch (_: Throwable) {
                            null
                        }
                    } else {
                        null
                    }
                    result.success(colorInt)
                }

                "pickAndAnalyzeImage" -> {
                    if (pendingImageResult != null) {
                        result.error("BUSY", "Picker already open", null)
                        return@setMethodCallHandler
                    }
                    pendingImageRole = call.argument<String>("role") ?: "target"
                    val allowMultiple = call.argument<Boolean>("multiple") ?: true
                    pendingReplaceSingle = call.argument<Boolean>("replace") ?: false
                    pendingImageResult = result

                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                            type = "image/*"
                            if (allowMultiple) {
                                putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 16)
                            }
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

                "selectTargetIndex" -> {
                    val index = call.argument<Int>("index") ?: 0
                    uiScope.launch {
                        result.success(SwapController.selectTargetIndex(index))
                    }
                }

                "selectFace" -> {
                    val role = call.argument<String>("role") ?: "target"
                    val faceIdx = call.argument<Int>("index") ?: 0
                    val itemIdx = call.argument<Int>("itemIndex") ?: 0
                    uiScope.launch {
                        val res = if (role == "source") {
                            SwapController.selectSourceFace(itemIdx, faceIdx)
                        } else {
                            SwapController.selectTargetFace(faceIdx)
                        }
                        result.success(res)
                    }
                }

                "applyManualRescue" -> {
                    val ptsList = call.argument<List<Double>>("points") ?: emptyList()
                    val yawHint = (call.argument<Double>("yawHint") ?: 0.0).toFloat()
                    val arr = FloatArray(ptsList.size) { i -> ptsList[i].toFloat() }
                    uiScope.launch {
                        result.success(SwapController.applyManualRescue(arr, yawHint))
                    }
                }

                "generate" -> {
                    val opts = parseGenerateOptions(call)
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    uiScope.launch {
                        try {
                            result.success(SwapController.generatePreview(applicationContext, opts, targetIdx))
                        } catch (t: Throwable) {
                            result.success(mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName)))
                        }
                    }
                }

                "generateBatch" -> {
                    val opts = parseGenerateOptions(call)
                    val batchMode = call.argument<String>("batchMode") ?: "fused"
                    uiScope.launch {
                        try {
                            result.success(SwapController.generateBatch(applicationContext, opts, batchMode))
                        } catch (t: Throwable) {
                            result.success(mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName)))
                        }
                    }
                }

                "saveFullRes" -> {
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    val overridePath = call.argument<String>("overridePath")
                    uiScope.launch {
                        try {
                            result.success(
                                SwapController.saveTargetToGallery(applicationContext, targetIdx, overridePath)
                            )
                        } catch (t: Throwable) {
                            result.success(mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName)))
                        }
                    }
                }

                "saveAllToGallery" -> {
                    val batchMode = call.argument<String>("batchMode") ?: "fused"
                    uiScope.launch {
                        try {
                            result.success(SwapController.saveAllToGallery(applicationContext, batchMode))
                        } catch (t: Throwable) {
                            result.success(mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName)))
                        }
                    }
                }

                "clearAll" -> {
                    result.success(SwapController.clearAll(applicationContext))
                }

                "getModelsStatus" -> {
                    result.success(
                        ModelHubManager.getStatusSnapshot(applicationContext) + mapOf(
                            "capabilities" to NeuralFaceEngine.activeCapabilities()
                        )
                    )
                }

                "startDownload" -> {
                    val ids = call.argument<List<String>>("ids") ?: emptyList()
                    ModelHubManager.startDownload(applicationContext, ids)
                    result.success(true)
                }

                "cancelDownload" -> {
                    val id = call.argument<String>("id")
                    ModelHubManager.cancelDownload(id)
                    result.success(true)
                }

                "deleteModel" -> {
                    val id = call.argument<String>("id") ?: ""
                    result.success(ModelHubManager.deleteModel(applicationContext, id))
                }

                "setMirrorUrl" -> {
                    val url = call.argument<String>("url") ?: ""
                    ModelHubManager.setMirrorUrl(applicationContext, url)
                    result.success(true)
                }

                "importOnnxFile" -> {
                    if (pendingOnnxResult != null) {
                        result.error("BUSY", "File picker already open", null)
                        return@setMethodCallHandler
                    }
                    pendingOnnxSlotId = call.argument<String>("slotId")
                    pendingOnnxResult = result
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, REQ_PICK_ONNX)
                }

                "pickVideo" -> {
                    if (pendingVideoResult != null) {
                        result.error("BUSY", "Video picker already open", null)
                        return@setMethodCallHandler
                    }
                    pendingVideoResult = result
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "video/*"
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, REQ_PICK_VIDEO)
                }

                "clearVideoSources" -> {
                    result.success(VideoSwapEngine.clearVideoSources())
                }

                "removeVideoSource" -> {
                    val id = call.argument<String>("id") ?: ""
                    result.success(VideoSwapEngine.removeVideoSource(id))
                }

                "setVideoRuntimeFlags" -> {
                    VideoSwapEngine.setRuntimeFlags(
                        livePreview = call.argument<Boolean>("livePreview"),
                        showMetrics = call.argument<Boolean>("showMetrics"),
                        faceRecMetric = call.argument<Boolean>("faceRecMetric")
                    )
                    result.success(true)
                }

                "getVideoStatus" -> {
                    result.success(VideoSwapEngine.getStatusSnapshot())
                }

                "startVideoSwap" -> {
                    val opts = com.neroturbo.swap.engine.VideoSwapOptions(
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
                        antiMosaic = (call.argument<Double>("antiMosaic") ?: 0.65).toFloat()
                    )
                    result.success(VideoSwapEngine.startVideoSwap(applicationContext, opts))
                }

                "cancelVideoSwap" -> {
                    VideoSwapEngine.cancelProcessing()
                    result.success(true)
                }

                "saveVideoToGallery" -> {
                    uiScope.launch {
                        result.success(VideoSwapEngine.saveVideoToGallery(applicationContext))
                    }
                }

                "playOutputVideo" -> {
                    val outFile = VideoSwapEngine.lastOutputFile
                    if (outFile == null || !outFile.exists()) {
                        result.success(mapOf("ok" to false, "error" to "No rendered video yet"))
                        return@setMethodCallHandler
                    }
                    try {
                        val contentUri = FileProvider.getUriForFile(
                            applicationContext,
                            "${BuildConfig.APPLICATION_ID}.fileprovider",
                            outFile
                        )
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(contentUri, "video/mp4")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(intent)
                        result.success(mapOf("ok" to true))
                    } catch (t: Throwable) {
                        result.success(mapOf("ok" to false, "error" to (t.message ?: "No video player found")))
                    }
                }

                // --- App-Only Gallery Vault ---
                "getVaultItems" -> {
                    uiScope.launch(Dispatchers.IO) {
                        val payload = mapOf(
                            "items" to VaultManager.listItems(applicationContext),
                            "totalBytes" to VaultManager.totalBytes(applicationContext)
                        )
                        withContext(Dispatchers.Main.immediate) { result.success(payload) }
                    }
                }

                "deleteVaultItem" -> {
                    val id = call.argument<String>("id") ?: ""
                    result.success(VaultManager.deleteItem(applicationContext, id))
                }

                "clearVault" -> {
                    val freed = VaultManager.clearAll(applicationContext)
                    result.success(mapOf("freedBytes" to freed))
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
                        result.success(mapOf("ok" to false, "error" to "Video file missing"))
                        return@setMethodCallHandler
                    }
                    try {
                        val uri = VaultManager.getShareUri(applicationContext, file)
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "video/mp4")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(intent)
                        result.success(mapOf("ok" to true))
                    } catch (t: Throwable) {
                        result.success(mapOf("ok" to false, "error" to (t.message ?: "No video player found")))
                    }
                }

                "shareVaultItem" -> {
                    val id = call.argument<String>("id") ?: ""
                    val item = VaultManager.getItem(applicationContext, id)
                    val file = item?.let { File(it.filePath) }
                    if (file == null || !file.exists()) {
                        result.success(mapOf("ok" to false, "error" to "File missing"))
                        return@setMethodCallHandler
                    }
                    try {
                        val uri = VaultManager.getShareUri(applicationContext, file)
                        val mime = if (item.type == "video") "video/mp4" else "image/jpeg"
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = mime
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(intent, "Share via"))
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
                        result.success(mapOf("ok" to false, "error" to "Photo not found"))
                        return@setMethodCallHandler
                    }
                    uiScope.launch {
                        val snap = SwapController.addTargetsFromUris(
                            applicationContext,
                            listOf(Uri.fromFile(file)),
                            replaceExisting = false
                        )
                        result.success(mapOf("ok" to true, "snapshot" to snap))
                    }
                }

                // --- Studio Upgrades: Enhance-Only, Personas, Group Face Assignment & Comparison Share ---
                "enhanceActiveTarget" -> {
                    val strength = (call.argument<Double>("restoreStrength") ?: 0.72).toFloat()
                    val upscale4x = call.argument<Boolean>("upscale4x") ?: false
                    uiScope.launch {
                        try {
                            result.success(SwapController.enhanceActiveTarget(applicationContext, strength, upscale4x))
                        } catch (t: Throwable) {
                            result.success(mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName)))
                        }
                    }
                }

                "listPersonas" -> {
                    result.success(PersonaVault.listPersonas(applicationContext).map { it.toMap() })
                }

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

                "deletePersona" -> {
                    val id = call.argument<String>("id") ?: ""
                    result.success(PersonaVault.deletePersona(applicationContext, id))
                }

                "assignFacePersona" -> {
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    val faceIdx = call.argument<Int>("faceIndex") ?: 0
                    val personaId = call.argument<String>("personaId")
                    result.success(SwapController.assignFacePersona(targetIdx, faceIdx, personaId))
                }

                "shareStudioResult" -> {
                    val targetIdx = call.argument<Int>("targetIndex") ?: SwapController.activeTargetIndex
                    val mode = call.argument<String>("mode") ?: "card" // "card" | "result"
                    uiScope.launch(Dispatchers.IO) {
                        val slot = SwapController.targetItems.getOrNull(targetIdx)
                        val file = if (mode == "card") {
                            SwapController.createComparisonCardFile(applicationContext, targetIdx)
                        } else {
                            slot?.resultPath?.let { File(it) }
                        }
                        if (file == null || !file.exists()) {
                            withContext(Dispatchers.Main.immediate) {
                                result.success(mapOf("ok" to false, "error" to "Generate a swap first"))
                            }
                            return@launch
                        }
                        val uri = VaultManager.getShareUri(applicationContext, file)
                        withContext(Dispatchers.Main.immediate) {
                            try {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "image/jpeg"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                startActivity(Intent.createChooser(intent, "Share TurboSwap"))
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
                            } catch (_: Throwable) {
                                emptyList<Map<String, Any>>()
                            }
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
                                "changelog" to entries
                            )
                        )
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
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i)?.uri?.let { uris.add(it) }
                    }
                } else {
                    data.data?.let { uris.add(it) }
                }
            }
            if (uris.isEmpty()) {
                res.success(mapOf("cancelled" to true))
                return
            }
            val role = pendingImageRole
            val replace = pendingReplaceSingle
            uiScope.launch {
                try {
                    val out = when (role) {
                        "source" -> SwapController.addSourcesFromUris(applicationContext, uris, isSide = false, replaceFirstIfSingle = replace)
                        "side" -> SwapController.addSourcesFromUris(applicationContext, uris, isSide = true, replaceFirstIfSingle = replace)
                        "video_source" -> VideoSwapEngine.addVideoSourcesFromUris(applicationContext, uris, replaceExisting = replace)
                        else -> SwapController.addTargetsFromUris(applicationContext, uris, replaceExisting = replace)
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
            if (uri == null) {
                res.success(mapOf("cancelled" to true))
                return
            }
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

        if (requestCode == REQ_PICK_ONNX) {
            val res = pendingOnnxResult ?: return
            pendingOnnxResult = null
            val slotId = pendingOnnxSlotId
            pendingOnnxSlotId = null
            val uri: Uri? = if (resultCode == Activity.RESULT_OK) data?.data else null
            if (uri == null) {
                res.success(mapOf("cancelled" to true))
                return
            }
            uiScope.launch(Dispatchers.IO) {
                val out = ModelHubManager.importLocalModel(applicationContext, uri, slotId)
                withContext(Dispatchers.Main.immediate) {
                    res.success(out + mapOf("cancelled" to false))
                }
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
            } catch (_: Throwable) {
            }
        }
        super.onDestroy()
    }
}
