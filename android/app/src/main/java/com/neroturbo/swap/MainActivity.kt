package com.neroturbo.swap

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.WindowManager
import androidx.core.content.FileProvider
import com.neroturbo.swap.engine.AppLogger
import com.neroturbo.swap.engine.AppSettings
import com.neroturbo.swap.engine.AudioMixOptions
import com.neroturbo.swap.engine.GenerateOptions
import com.neroturbo.swap.engine.LabDrift
import com.neroturbo.swap.engine.LabPreflight
import com.neroturbo.swap.engine.LabProbe
import com.neroturbo.swap.engine.frameFromUri
import com.neroturbo.swap.engine.MaskInspector
import com.neroturbo.swap.engine.IdentityBlendLab
import com.neroturbo.swap.engine.BenchmarkLog
import com.neroturbo.swap.engine.ModelHubManager
import com.neroturbo.swap.engine.NativeEngine
import com.neroturbo.swap.engine.NeuralFaceEngine
import com.neroturbo.swap.engine.PersonaVault
import com.neroturbo.swap.engine.SecurityGuard
import com.neroturbo.swap.engine.SwapController
import com.neroturbo.swap.engine.VaultManager
import com.neroturbo.swap.engine.VaultSecurity
import com.neroturbo.swap.engine.VideoSwapEngine
import com.neroturbo.swap.engine.VideoSwapOptions
import com.neroturbo.swap.v2.V2MaskCrop
import com.neroturbo.swap.v2.V2SelectionStore
import com.neroturbo.swap.v2.V2ExperimentalRender
import com.neroturbo.swap.v2.V2RenderFailure
import com.neroturbo.swap.v2.V2ModelManager
import com.neroturbo.swap.v2.V2ProtectionModel
import com.neroturbo.swap.v2.V2ResultStore
import com.neroturbo.swap.v2.V2PhotoExport
import com.neroturbo.swap.v2.V2VideoInfo
import com.neroturbo.swap.v2.V2VideoDecoder
import com.neroturbo.swap.v2.V2VideoPreview
import com.neroturbo.swap.v2.V2StageInspector
import com.neroturbo.swap.v2.V2RenderNotification
import com.neroturbo.swap.v2.V2VideoJob
import com.neroturbo.swap.v2.V2RenderClock
import com.neroturbo.swap.v2.V2VideoStage
import com.neroturbo.swap.v2.V2RenderReport
import com.neroturbo.swap.v2.V2DevicePerformance
import com.neroturbo.swap.v2.V2ReportHistory
import com.neroturbo.swap.v2.V2ReportHistoryPolicy
import com.neroturbo.swap.v2.V2StopRequest
import com.neroturbo.swap.v2.V2LivePreview
import com.neroturbo.swap.v2.V2PrivateVideo
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

class MainActivity : FlutterFragmentActivity() {

    companion object {
        private const val CHANNEL = "com.neroturbo.swap/engine"
        private const val MODEL_EVENTS = "com.neroturbo.swap/model_events"
        private const val VIDEO_EVENTS = "com.neroturbo.swap/video_events"
        private const val V2_CHANNEL = "com.neroturbo.swap/v2"
        private const val REQ_PICK_V2_IMAGE = 7007
        private const val REQ_PICK_V2_VIDEO = 7008
        private const val REQ_PICK_V2_SOURCES = 7009
        private const val REQ_IMPORT_V2_MODELS = 7020
        private const val REQ_EXPORT_V2_MODELS = 7021
        private const val REQ_IMPORT_V2_PROTECTION = 7022
        private const val REQ_PICK_IMAGE = 7001
        private const val REQ_PICK_ONNX = 7002
        private const val REQ_PICK_VIDEO = 7003
        private const val REQ_PICK_AUDIO = 7004
        private const val REQ_PICK_TSVAULT = 7005
        private const val REQ_PICK_EXTRA_VIDEO = 7006
    }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Wrong-PIN bookkeeping. Process-scoped on purpose: it slows a person at the screen.
     *  A rooted attacker reading the settings file is a separate threat this does not fix. */
    private var vaultFailures = 0
    private var vaultRetryAfterMs = 0L
    private var vaultBiometricResult: MethodChannel.Result? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val v2SelectionStore by lazy { V2SelectionStore(applicationContext) }
    private val v2ResultStore = V2ResultStore()
    private var pendingV2Result: MethodChannel.Result? = null
    private var pendingV2SourcesResult: MethodChannel.Result? = null
    private var pendingV2ArchiveResult: MethodChannel.Result? = null
    private var pendingV2ProtectionResult: MethodChannel.Result? = null
    private var pendingV2Role = "source"
    private var v2PickerBusy = false
    private var v2CheckBusy = false
    private var v2RenderBusy = false
    private var v2DownloadBusy = false
    private var v2DownloadJob: kotlinx.coroutines.Job? = null
    private var pendingV2VideoResult: MethodChannel.Result? = null
    private var v2VideoUri: Uri? = null
    private var v2VideoInfo: V2VideoInfo? = null
    private var v2VideoOutput: V2PrivateVideo? = null
    private var v2VideoVaultId: String? = null
    private var v2VideoReport: Map<String, Any?>? = null
    @Volatile private var v2FailureReportPersisted: Boolean? = null
    private suspend fun rememberV2Failure(report: Map<String, Any?>): Boolean = withContext(NonCancellable + Dispatchers.IO) {
        try { V2ReportHistory.record(applicationContext, report); true }
        catch (_: Exception) { false }
        catch (_: OutOfMemoryError) { false }
    }
    private var v2LivePreview: V2LivePreview? = null
    private var v2VideoJob: kotlinx.coroutines.Job? = null
    private var v2StopRequest: V2StopRequest? = null
    private var v2PreviewBusy = false
    private val v2RenderNotification by lazy { V2RenderNotification(applicationContext) }
    @Volatile private var v2VideoProgress: Map<String, Any?> = emptyMap()
    private val v2RenderClock = V2RenderClock()
    private var v2CancelDuringSave = false
    // Build 121: a PURE cancel discards the partial. Without this the cooperative stop
    // (v2StopRequest) is shared with stop-and-save, so both paths ended up as
    // "partial = true" and a cancelled render was kept in Gallery.
    private var v2DiscardPartial = false
    private fun stopV2RenderClock(): Long = v2RenderClock.stop(android.os.SystemClock.elapsedRealtime()) ?: 0L

    /** Locked faces' ArcFace embeddings from a render call: up to 3 lists of 512 numbers. Empty = none. */
    private fun lockEmbeddingsArg(call: io.flutter.plugin.common.MethodCall): List<FloatArray> {
        val raw = call.argument<List<Any?>>("lockFaceEmbeddings")
        val fromList = raw?.mapNotNull { item ->
            (item as? List<*>)?.mapNotNull { (it as? Number)?.toFloat() }?.toFloatArray()?.takeIf { it.size == 512 }
        }?.take(3)
        if (!fromList.isNullOrEmpty()) return fromList
        // Single-face calls (one pick) still send lockFaceEmbedding alone.
        val single = call.argument<List<Double>>("lockFaceEmbedding")?.takeIf { it.size == 512 }
            ?.map { it.toFloat() }?.toFloatArray()
        return listOfNotNull(single)
    }

    /**
     * Build 121: keep the read grant alive across a process loss.
     *
     * Every picker here is ACTION_OPEN_DOCUMENT, which can hand out a persistable grant, but
     * nothing in this app ever called takePersistableUriPermission - so if the activity was
     * destroyed mid-render the job lost access to its inputs. Read-only, wrapped: a provider
     * that does not offer a persistable grant must not break the picker.
     */
    private fun persistReadGrant(uri: Uri?) {
        if (uri == null) return
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        } catch (_: RuntimeException) {
        }
    }

    private fun clearV2VideoOutput() {
        v2VideoOutput?.close(); v2VideoOutput = null; v2VideoVaultId = null; v2VideoReport = null
        v2LivePreview?.close(); v2LivePreview = null
    }

    private suspend fun saveV2VideoToAppGallery(video: V2PrivateVideo): String {
        v2VideoVaultId?.let { return it }
        check(v2SelectionStore.isCurrent(video.sourceVersion)) { "V2 source changed" }
        // Freeze metadata before switching threads; Activity destruction can clear the field.
        val report = checkNotNull(v2VideoReport) { "V2 report missing" }
        val item = withContext(Dispatchers.IO) {
            VaultManager.saveV2VideoWithoutEviction(applicationContext, video.file,
                video.width, video.height, video.frames, video.outputDurationUs / 1000L,
                org.json.JSONObject(report).toString(), video.partial)
        }
        v2VideoVaultId = item.id
        v2VideoReport = item.parsedMeta()
        return item.id
    }
    private fun v2VideoSnapshot(): Map<String, Any?> {
        val info = v2VideoInfo
        val output = v2VideoOutput
        return mapOf("selected" to (v2VideoUri != null && info != null),
            "width" to info?.width, "height" to info?.height, "rotation" to info?.rotation,
            "inputUri" to v2VideoUri?.toString(),
            "outputPath" to output?.takeIf { v2SelectionStore.isCurrent(it.sourceVersion) && it.file.isFile }?.file?.absolutePath,
            "durationUs" to info?.durationUs, "hasAudio" to info?.hasAudio,
            "running" to (v2VideoJob != null), "progress" to (v2VideoProgress +
                (v2RenderClock.elapsed(android.os.SystemClock.elapsedRealtime())?.let { mapOf("elapsedMs" to it) } ?: emptyMap())),
            "outputReady" to (output != null && v2SelectionStore.isCurrent(output.sourceVersion)),
            "savedToAppGallery" to (v2VideoVaultId != null),
            "frames" to output?.frames, "swapped" to output?.swapped, "timingsMs" to output?.timingsMs,
            "trackingLost" to output?.trackingLost, "report" to v2VideoReport,
            "failureReportPersisted" to v2FailureReportPersisted,
            "livePreview" to if (v2VideoJob != null) v2LivePreview?.snapshot() else null)
    }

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
        // AppTab runs 0..7 (studio, video, v2, gallery, models, settings, lab, about).
        // This bound has been wrong twice: at 0..5 it dropped About, and at 0..6 it dropped
        // both Lab and About. Keep it in step with AppTab.count, or a shortcut goes nowhere.
        if (tabInt in 0..7) pendingShortcutTab = tabInt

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

    /** Tracks channel requests until they reply. Long-running jobs that reply early
     * still require their own active-job checks. This is cooperative, not a
     * memory reservation or protection against work outside these channels. */
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        if (v2VideoJob == null && v2VideoOutput == null) V2VideoJob.cleanupOldFiles(applicationContext)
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

        // Separate experimental V2 channel; it never calls the current engine.
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, V2_CHANNEL).setMethodCallHandler { call, originalResult ->
            val result = originalResult
            when (call.method) {
                "state" -> result.success(v2SelectionStore.snapshot())
                // Build 115 diagnostic. The dump machinery (V2FrameDiagnostics + the pipeline
                // listener) existed but no caller ever switched it on, so thirty builds of
                // "the source shows through" were diagnosed by guessing. This is the switch.
                // Hands the dumped PNGs to the system picker's share sheet so they can be sent
                // straight from the phone without adb. Diagnostic only.
                "shareBlendDump" -> {
                    val dir = java.io.File(filesDir, "blend_dump")
                    val frames = dir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
                    if (frames.isEmpty()) {
                        result.error("EMPTY", "No blend dump yet. Turn it on, run a render, then come back.", null)
                    } else {
                        try {
                            val uris = ArrayList<android.net.Uri>()
                            for (frameDir in frames) {
                                frameDir.listFiles()?.sortedBy { it.name }?.forEach { f ->
                                    val provider = androidx.core.content.FileProvider.getUriForFile(
                                        applicationContext, "$packageName.fileprovider", f)
                                    uris.add(provider)
                                }
                            }
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).apply {
                                type = "image/png"
                                putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris)
                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(android.content.Intent.createChooser(send, "Blend dump"))
                            result.success(mapOf("ok" to true, "files" to uris.size))
                        } catch (t: Throwable) {
                            result.error("SHARE", t.message ?: "Could not share the dump", null)
                        }
                    }
                }
                // Copies the dump PNGs somewhere he can open without any app cooperation:
                // Downloads/TurboSwapBlendDump. Sharing was too fiddly on a phone.
                "exportBlendDump" -> {
                    val dir = java.io.File(filesDir, "blend_dump")
                    val frames = dir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
                    if (frames.isEmpty()) {
                        result.error("EMPTY", "No blend dump yet. Turn it on, run a render, then come back.", null)
                    } else {
                        try {
                            val downloads = android.os.Environment.getExternalStoragePublicDirectory(
                                android.os.Environment.DIRECTORY_DOWNLOADS)
                            val target = java.io.File(downloads, "TurboSwapBlendDump")
                            target.mkdirs()
                            var copied = 0
                            for (frameDir in frames) {
                                val sub = java.io.File(target, frameDir.name).apply { mkdirs() }
                                frameDir.listFiles()?.forEach { f ->
                                    if (f.isFile) { f.copyTo(java.io.File(sub, f.name), overwrite = true); copied++ }
                                }
                            }
                            // Tell the gallery/files app to notice them.
                            val media = android.media.MediaScannerConnection.scanFile(
                                applicationContext, arrayOf(target.absolutePath), arrayOf("image/png"), null)
                            result.success(mapOf("ok" to true, "files" to copied,
                                "path" to target.absolutePath))
                        } catch (t: Throwable) {
                            result.error("EXPORT", t.message ?: "Could not copy the dump", null)
                        }
                    }
                }
                "blendDumpStatus" -> {
                    val dir = java.io.File(filesDir, "blend_dump")
                    val frames = dir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
                    result.success(mapOf(
                        "enabled" to AppSettings.v2BlendDumpEnabled(applicationContext),
                        "path" to dir.absolutePath,
                        "frames" to frames.map { frame ->
                            mapOf("name" to frame.name,
                                "files" to (frame.listFiles()?.map { it.name }?.sorted().orEmpty()))
                        }))
                }
                "setBlendDump" -> {
                    val enabled = call.argument<Boolean>("enabled") == true
                    AppSettings.setV2BlendDumpEnabled(applicationContext, enabled)
                    val dir = java.io.File(filesDir, "blend_dump")
                    if (!enabled) {
                        // Leaving old frames around would be mistaken for a fresh render.
                        dir.listFiles()?.forEach { f -> f.deleteRecursively() }
                    }
                    result.success(mapOf("ok" to true, "enabled" to enabled,
                        "path" to dir.absolutePath,
                        "existingFrames" to (dir.listFiles()?.size ?: 0)))
                }
                "modelStatus" -> result.success(V2ModelManager.snapshot(applicationContext) + mapOf("protectionPresent" to V2ProtectionModel.present(applicationContext)))
                "deleteProtectionModel" -> {
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy || v2PreviewBusy) result.error("BUSY", "A V2 operation is already in progress", null)
                    else if (V2ProtectionModel.delete(applicationContext)) result.success(mapOf("ok" to true))
                    else result.error("MODEL", "Could not remove the foreground model.", null)
                }
                "downloadProtectionModel" -> {
                    val settings = AppSettings.load(applicationContext)
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy || v2PreviewBusy) {
                        result.error("BUSY", "A V2 operation is already in progress", null)
                    } else if (settings.strictOfflineMode) {
                        result.error("OFFLINE", "Strict Offline is enabled. Turn it off to download a model.", null)
                    } else if (settings.wifiOnlyDownloads && !ModelHubManager.isWifiConnected(applicationContext)) {
                        result.error("WIFI", "Wi-Fi Only Downloads is enabled. Connect to Wi-Fi or change the setting.", null)
                    } else {
                        v2DownloadBusy = true
                        v2DownloadJob = uiScope.launch {
                            try {
                                V2ProtectionModel.download(applicationContext)
                                result.success(mapOf("ok" to true))
                            } catch (_: kotlinx.coroutines.CancellationException) {
                                result.success(mapOf("ok" to false, "cancelled" to true))
                            } catch (_: Exception) {
                                result.error("DOWNLOAD", "Foreground model download or verification failed. Check the connection and storage, then retry or import a permitted copy.", null)
                            } finally { v2DownloadBusy = false; v2DownloadJob = null }
                        }
                    }
                }
                "importProtectionModel" -> {
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy || v2PreviewBusy) {
                        result.error("BUSY", "A V2 operation is already in progress", null)
                    } else {
                        pendingV2ProtectionResult = result; v2PickerBusy = true
                        try {
                            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
                            @Suppress("DEPRECATION")
                            startActivityForResult(intent, REQ_IMPORT_V2_PROTECTION)
                        } catch (_: Exception) {
                            pendingV2ProtectionResult = null; v2PickerBusy = false
                            result.error("PICKER", "Could not open the file picker.", null)
                        }
                    }
                }
                "resetV2Images" -> {
                    // Wipes target and sources but keeps the imported video, so the user can
                    // swap faces without re-picking the clip. Refused mid-render because the
                    // render holds a captured version of these slots; clearing under it would
                    // fail the render at the next frame check with a confusing message.
                    if (v2RenderBusy) {
                        result.error("BUSY", "A render is running. Cancel it before clearing photos.", null)
                    } else {
                        try {
                            val snap = v2SelectionStore.clearAll()
                            result.success(mapOf("ok" to true, "state" to snap))
                        } catch (t: Throwable) {
                            result.error("RESET", t.message ?: "Could not clear the selected photos.", null)
                        }
                    }
                }
                "resetV2Video" -> {
                    if (v2RenderBusy) {
                        result.error("BUSY", "A render is running. Cancel it before removing the video.", null)
                    } else {
                        v2VideoUri = null
                        v2VideoInfo = null
                        v2VideoProgress = emptyMap()
                        v2VideoOutput?.close()
                        v2VideoOutput = null
                        v2VideoVaultId = null
                        v2VideoReport = null
                        v2RenderClock.clear()
                        result.success(mapOf("ok" to true, "state" to mapOf("selected" to false)))
                    }
                }
                "v2SelectionDetail" -> {
                    result.success(
                        mapOf(
                            "roles" to v2SelectionStore.occupiedRoles(),
                            "videoSelected" to (v2VideoUri != null && v2VideoInfo != null)
                        )
                    )
                }
                "recentFailureReports" -> uiScope.launch {
                    try { result.success(withContext(Dispatchers.IO) { V2ReportHistory.list(applicationContext) }) }
                    catch (_: Exception) { result.error("REPORT_HISTORY", "Could not read private failure reports.", null) }
                }
                "clearFailureReports" -> uiScope.launch {
                    try { withContext(Dispatchers.IO) { V2ReportHistory.clear(applicationContext) }; result.success(null) }
                    catch (_: Exception) { result.error("REPORT_HISTORY", "Could not clear private failure reports.", null) }
                }
                "installModels" -> {
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy) {
                        result.error("BUSY", "A V2 operation is already in progress", null)
                    } else {
                        val base = call.argument<String>("baseUrl") ?: V2ModelManager.DEFAULT_BASE
                        v2DownloadBusy = true
                        v2DownloadJob = uiScope.launch {
                            try {
                                V2ModelManager.install(applicationContext, base)
                                result.success(mapOf("ok" to true))
                            } catch (_: kotlinx.coroutines.CancellationException) {
                                result.success(mapOf("ok" to false, "cancelled" to true))
                            } catch (_: Exception) {
                                result.error("DOWNLOAD", "V2 model download failed. Check the HTTPS source, internet connection and available storage, then retry.", null)
                            } finally {
                                v2DownloadBusy = false
                                v2DownloadJob = null
                            }
                        }
                    }
                }
                // Deliberately no download path.
                //
                // This used to fetch a zip from an anonymous file host. That made the app the
                // redistributor of weights whose licences say "rights not verified", and it
                // pointed every user at one stranger's upload that could vanish. Import only:
                // the user supplies the archive, the app never ships or fetches model weights.
                // The method still exists so an older UI gets a clear answer instead of silence.
                "installModelPackage" -> {
                    result.error(
                        "IMPORT_ONLY",
                        "V2 models are imported, not downloaded. Use Import V2 ZIP.",
                        null
                    )
                }
                "importModelArchive", "exportModelArchive" -> {
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy || pendingV2ArchiveResult != null) {
                        result.error("BUSY", "A V2 operation is already in progress", null)
                    } else {
                        val exporting = call.method == "exportModelArchive"
                        pendingV2ArchiveResult = result
                        v2PickerBusy = true
                        try {
                            val intent = Intent(if (exporting) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = if (exporting) "application/zip" else "*/*"
                                if (exporting) putExtra(Intent.EXTRA_TITLE, "TurboSwap-V2-models.zip")
                            }
                            @Suppress("DEPRECATION")
                            startActivityForResult(intent, if (exporting) REQ_EXPORT_V2_MODELS else REQ_IMPORT_V2_MODELS)
                        } catch (_: Exception) {
                            pendingV2ArchiveResult = null; v2PickerBusy = false
                            result.error("PICKER", "Could not open the file picker.", null)
                        }
                    }
                }
                "writeModelSnapshot" -> {
                    uiScope.launch {
                        try {
                            val file = V2ModelManager.writeSnapshot(applicationContext)
                            result.success(
                                mapOf(
                                    "ok" to true,
                                    "path" to file.absolutePath,
                                    "bytes" to file.length()
                                )
                            )
                        } catch (e: Exception) {
                            result.error(
                                "SNAPSHOT",
                                e.message ?: "Could not write the model snapshot.",
                                null
                            )
                        }
                    }
                }
                "cancelModelDownload" -> {
                    v2DownloadJob?.cancel()
                    result.success(null)
                }
                "deleteModels" -> {
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy) result.error("BUSY", "A V2 operation is already in progress", null)
                    else { v2ResultStore.clear(); clearV2VideoOutput(); V2ModelManager.delete(applicationContext); result.success(V2ModelManager.snapshot(applicationContext)) }
                }
                "clear" -> {
                    val role = call.argument<String>("role")
                    if (role == null || !V2SelectionStore.validRole(role)) result.error("ARGUMENT", "Invalid V2 image role", null)
                    else if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy) result.error("BUSY", "A V2 operation is already in progress", null)
                    else { v2ResultStore.clear(); clearV2VideoOutput(); result.success(v2SelectionStore.clear(role)) }
                }
                "renderPreview" -> {
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy) {
                        result.error("BUSY", "A V2 operation is already in progress", null)
                    } else {
                        v2RenderBusy = true
                        v2ResultStore.clear()
                        uiScope.launch {
                            try {
                                val rendered = V2ExperimentalRender.run(applicationContext, v2SelectionStore, (call.argument<Number>("modelThreads")?.toInt() ?: 4).coerceIn(1, 8), call.argument<Boolean>("eyeGuard") == true)
                                check(v2ResultStore.publish(rendered.fullResult, v2SelectionStore::isCurrent)) { "Selection changed" }
                                result.success(rendered.payload)
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (_: OutOfMemoryError) {
                                result.error("MEMORY", "V2 ran out of memory. Try smaller photos or close other apps.", null)
                            } catch (e: V2RenderFailure) {
                                result.error("RENDER", "V2 failed during ${e.phase}. Check your selections, storage and memory. Combined source and target photos are limited to 12 megapixels.", null)
                            } catch (_: Exception) {
                                result.error("RENDER", "V2 could not render. Check your selections and available device storage and memory.", null)
                            } finally {
                                v2RenderBusy = false
                            }
                        }
                    }
                }
                "inspectPhotoStages" -> {
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy || v2PreviewBusy) {
                        result.error("BUSY", "A V2 operation is already in progress", null)
                    } else {
                        v2RenderBusy = true
                        uiScope.launch {
                            try {
                                result.success(V2StageInspector.inspect(applicationContext, v2SelectionStore, (call.argument<Number>("modelThreads")?.toInt() ?: 4).coerceIn(1, 8)))
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (_: OutOfMemoryError) {
                                result.error("MEMORY", "Not enough memory to inspect the photo. Try a smaller photo.", null)
                            } catch (_: Exception) {
                                result.error("INSPECT", "Could not inspect. Check V2 models and selections. Use at most four sources, a target under 4.2 megapixels and at most 12 megapixels combined.", null)
                            } finally { v2RenderBusy = false }
                        }
                    }
                }
                "savePhoto" -> {
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy) {
                        result.error("BUSY", "A V2 operation is already in progress", null)
                    } else {
                        val lease = v2ResultStore.acquire(v2SelectionStore::isCurrent)
                        if (lease == null) result.error("NO_RESULT", "Render a V2 photo before saving.", null)
                        else {
                            v2RenderBusy = true
                            uiScope.launch {
                                try {
                                    V2PhotoExport.save(applicationContext, lease, v2SelectionStore::isCurrent)
                                    result.success(mapOf("ok" to true))
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (_: OutOfMemoryError) {
                                    result.error("MEMORY", "Not enough memory to save this photo.", null)
                                } catch (_: Exception) {
                                    result.error("SAVE", "Could not save the V2 photo. Check storage and try again.", null)
                                } finally { lease.close(); v2RenderBusy = false }
                            }
                        }
                    }
                }
                "videoStatus" -> result.success(v2VideoSnapshot())
                "previewVideo" -> {
                    val uri = v2VideoUri
                    val info = v2VideoInfo
                    val timeUs = call.argument<Number>("timeUs")?.toLong() ?: 0L
                    if (uri == null || info == null) {
                        result.error("NO_VIDEO", "Choose a video first.", null)
                    } else if (v2PreviewBusy || v2PickerBusy || v2RenderBusy) {
                        result.error("BUSY", "V2 is busy.", null)
                    } else if (timeUs < 0L || (info.durationUs > 0L && timeUs > info.durationUs)) {
                        result.error("TIME", "Invalid preview position.", null)
                    } else {
                        v2PreviewBusy = true
                        uiScope.launch {
                            try {
                                val bytes = V2VideoPreview.frame(applicationContext, uri, info, timeUs)
                                if (v2VideoUri != uri) result.success(null) else result.success(bytes)
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: OutOfMemoryError) { result.error("MEMORY", "Not enough memory for a preview.", null) }
                            catch (_: Exception) { result.error("PREVIEW", "Input preview unavailable for this video.", null) }
                            finally { v2PreviewBusy = false }
                        }
                    }
                }
                "pickVideo" -> {
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy || v2PreviewBusy) {
                        result.error("BUSY", "A V2 operation is already in progress", null)
                    } else {
                        v2PickerBusy = true
                        pendingV2VideoResult = result
                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE); type = "video/*"
                        }
                        try {
                            @Suppress("DEPRECATION")
                            startActivityForResult(intent, REQ_PICK_V2_VIDEO)
                        } catch (_: Exception) {
                            pendingV2VideoResult = null; v2PickerBusy = false
                            result.error("PICKER", "Could not open the video picker", null)
                        }
                    }
                }
                "renderVideo" -> {
                    val uri = v2VideoUri
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy || v2PreviewBusy) {
                        result.error("BUSY", "A V2 operation is already in progress", null)
                    } else if (uri == null || v2VideoInfo == null) {
                        result.error("NO_VIDEO", "Choose a video first.", null)
                    } else if (call.argument<List<Double>>("lockFaceKps") != null && lockEmbeddingsArg(call).isEmpty()) {
                        result.error("LOCK_NO_IDENTITY", "Face lock needs the face picked again. Choose the face again.", null)
                    } else if (call.argument<Boolean>("protectForeground") == true && !V2ProtectionModel.present(applicationContext)) {
                        result.error("NO_PROTECTION_MODEL", "Import the supported foreground model or turn foreground protection off.", null)
                    } else if (call.argument<Boolean>("protectForeground") == true && call.argument<Boolean>("preserveTargetMouth") == true && call.argument<Boolean>("wideTargetMouth") == true) {
                        result.error("INCOMPATIBLE", "Foreground protection cannot yet be combined with wider target mouth. Turn one off.", null)
                    } else {
                        clearV2VideoOutput()
                        v2FailureReportPersisted = null
                        v2VideoProgress = mapOf("frames" to 0, "swapped" to 0, "fraction" to null, "phase" to "rendering", "elapsedMs" to 0L)
                        v2RenderBusy = true
                        val videoInfo = checkNotNull(v2VideoInfo)
                        val testClip = call.argument<Boolean>("testClip") == true
                        // Trim window. Clamped against the real duration so a stale slider
                        // position cannot ask for time the file does not contain.
                        val durationForTrim = videoInfo.durationUs
                        val rawTrimStartMs = (call.argument<Number>("trimStartMs")?.toLong() ?: 0L)
                            .coerceIn(0L, kotlin.math.max(0L, durationForTrim / 1000L - 400L))
                        val rawTrimLengthMs = (call.argument<Number>("trimLengthMs")?.toLong() ?: 0L)
                        val trimIsActive = rawTrimLengthMs in 400L until kotlin.math.max(400L, durationForTrim / 1000L)
                        val trimStartUs = rawTrimStartMs * 1000L
                        val trimDurationUs = if (trimIsActive) rawTrimLengthMs * 1000L else null
                        val lockFirstFace = call.argument<Boolean>("lockFirstFace") == true
                        // Picked face for the V2 lock (10 floats, frame-width units). Null = largest-face rule.
                        val v2LockSeed = call.argument<List<Double>>("lockFaceKps")?.takeIf { it.size >= 10 }?.map { it.toFloat() }?.toFloatArray()
                        // The picked face's ArcFace embedding (512). The hard lock swaps only faces that match it.
                        val v2LockEmb = lockEmbeddingsArg(call).firstOrNull()
                        val v2LockEmbs = lockEmbeddingsArg(call)
                        val allowReacquire = lockFirstFace && call.argument<Boolean>("allowReacquire") == true
                        val smoothLandmarks = call.argument<Boolean>("smoothLandmarks") == true
                        val recoverPartialLandmarks = call.argument<Boolean>("recoverPartialLandmarks") == true && !lockFirstFace
                        val fastDetector = call.argument<Boolean>("fastDetector") == true
                        val smallDetectorInput = call.argument<Boolean>("smallDetectorInput") == true
                        val preserveMaskGaps = call.argument<Boolean>("preserveMaskGaps") == true
                        val preserveTargetMouth = call.argument<Boolean>("preserveTargetMouth") == true
                        val wideTargetMouth = preserveTargetMouth && call.argument<Boolean>("wideTargetMouth") == true
                        // Mask crop: geometry only. Clamped here so a bad channel value cannot
                        // reach the compositor, and rejected loudly if the four sides would
                        // remove almost the whole face (V2MaskCrop refuses that).
                        val cropTop = (call.argument<Number>("cropTop")?.toFloat() ?: 0f).coerceIn(0f, 45f)
                        val cropBottom = (call.argument<Number>("cropBottom")?.toFloat() ?: 0f).coerceIn(0f, 45f)
                        val cropLeft = (call.argument<Number>("cropLeft")?.toFloat() ?: 0f).coerceIn(0f, 45f)
                        val cropRight = (call.argument<Number>("cropRight")?.toFloat() ?: 0f).coerceIn(0f, 45f)
                        if (!V2MaskCrop.isUsable(cropTop, cropBottom, cropLeft, cropRight)) {
                            v2RenderBusy = false
                            result.error("BAD_CROP", "The mask crop would remove almost the whole face. Pull one of the sliders back.", null)
                            return@setMethodCallHandler
                        }
                        // Build 114: the guard is OFF unless asked for. It used to default on,
                        // and the owner's report is that the band makes it worse - carrying the
                        // target's brows through a frame where the swap moved them reads as a
                        // hole in the new face. The switch still works both ways.
                        val eyeGuard = call.argument<Boolean>("eyeGuard") == true
                        val releaseVideoPreparation = call.argument<Boolean>("releaseVideoPreparation") == true
                        val protectForeground = call.argument<Boolean>("protectForeground") == true
                        val performance = if (call.argument<Boolean>("measurePerformance") == true) V2DevicePerformance.create(applicationContext) else null
                        val modelThreads = (call.argument<Number>("modelThreads")?.toInt() ?: 4).coerceIn(1, 8)
                        val sourceSnapshot = v2SelectionStore.snapshot()
                        val sourceCount = sourceSnapshot.keys.count { it != "target" }
                        val runId = java.util.UUID.randomUUID().toString()
                        @Suppress("DEPRECATION")
                        val appInfo = packageManager.getPackageInfo(packageName, 0)
                        val appVersion = "${appInfo.versionName ?: "unknown"}+${appInfo.longVersionCode}"
                        val startedAt = android.os.SystemClock.elapsedRealtime()
                        v2RenderClock.start(startedAt); v2CancelDuringSave = false; v2DiscardPartial = false
                        val stage = java.util.concurrent.atomic.AtomicReference(V2VideoStage.SETUP)
                        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            try { requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7010) } catch (_: RuntimeException) { }
                        }
                        v2RenderNotification.begin()
                        // Build 121: a real foreground service for the render, same one the Video
                        // tab uses. The notification alone is best-effort - the activity still
                        // owned the job, so a screen-off could suspend it.
                        try {
                            com.neroturbo.swap.engine.SwapForegroundService.start(
                                applicationContext, "V2 video render", "Processing video…")
                        } catch (_: RuntimeException) { }
                        val stopRequest = V2StopRequest()
                        val preview = if (call.argument<Boolean>("livePreview") != false) V2LivePreview() else null
                        v2LivePreview = preview
                        v2StopRequest = stopRequest
                        fun unfinishedReport(status: String): Map<String, Any> {
                            val state = v2VideoProgress
                            val frames = ((state["frames"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
                            val swapped = ((state["swapped"] as? Number)?.toInt() ?: 0).coerceIn(0, frames)
                            val rawTimes = state["timingsMs"] as? Map<*, *> ?: emptyMap<Any, Any>()
                            val times = rawTimes.entries.mapNotNull { (k, v) ->
                                if (k is String && v is Number) k to v.toLong() else null
                            }.toMap()
                            val rawCounts = state["detectorCounts"] as? Map<*, *> ?: emptyMap<Any, Any>()
                            val counts = rawCounts.entries.mapNotNull { (k, v) ->
                                if (k is String && v is Number) k to v.toLong() else null
                            }.toMap()
                            return V2RenderReport.completed(appVersion, runId, videoInfo.width, videoInfo.height,
                                videoInfo.rotation, videoInfo.durationUs / 1000L, videoInfo.hasAudio, sourceCount,
                                lockFirstFace, fastDetector, modelThreads, preserveMaskGaps, preserveTargetMouth,
                                frames, swapped, state["trackingLost"] == true,
                                android.os.SystemClock.elapsedRealtime() - startedAt, times,
                                previewEnabled = preview != null, previewUpdates = preview?.stats()?.first ?: 0,
                                previewWorkMs = preview?.stats()?.second ?: 0L, statusOverride = status,
                                inputCodec = videoInfo.codec, inputNominalFps = videoInfo.nominalFps,
                                previewFailures = preview?.failureCount() ?: 0, smallDetectorInput = smallDetectorInput, detectorCounts = counts, wideTargetMouth = wideTargetMouth, allowReacquire = allowReacquire, releaseVideoPreparation = releaseVideoPreparation, protectForeground = protectForeground, smoothLandmarks = smoothLandmarks, recoverPartialLandmarks = recoverPartialLandmarks, performance = performance?.summary())
                        }
                        var completedReportForSave: Map<String, Any?>? = null
                        // Assign the job before it can finish, including immediate setup failures.
                        v2VideoJob = uiScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                            try {
                                val protectionPath = if (protectForeground) V2ProtectionModel.verifiedPath(applicationContext) else null
                                val video = V2VideoJob.render(applicationContext, uri, v2SelectionStore, lockFirstFace, fastDetector, smallDetectorInput, modelThreads, preserveMaskGaps, preserveTargetMouth, stopRequest, preview, researchProtectionPath = protectionPath, wideTargetMouth = wideTargetMouth, releaseVideoPreparation = releaseVideoPreparation, smoothLandmarks = smoothLandmarks, recoverPartialLandmarks = recoverPartialLandmarks, allowReacquire = allowReacquire, testClipDurationUs = if (testClip) 5_000_000L else null,
                                        trimStartUs = trimStartUs,
                                        trimDurationUs = if (testClip) null else trimDurationUs,
                                    cropTop = cropTop, cropBottom = cropBottom, cropLeft = cropLeft, cropRight = cropRight,
                                    eyeGuard = eyeGuard,
                                    lockSeedWidthUnits = v2LockSeed,
                                    lockSeedEmbedding = v2LockEmb,
                                    lockSeedEmbeddings = v2LockEmbs,
                                    performance = performance, onStage = { stage.set(it) }) { frames, swapped, progress, trackingLost, timings, detectorCounts ->
                                    v2VideoProgress = mapOf("frames" to frames, "swapped" to swapped, "fraction" to progress,
                                        "phase" to "rendering", "trackingLost" to trackingLost, "timingsMs" to timings, "detectorCounts" to detectorCounts, "elapsedMs" to (android.os.SystemClock.elapsedRealtime() - startedAt))
                                    v2RenderNotification.update(frames, progress)
                                }
                                if (!v2SelectionStore.isCurrent(video.sourceVersion)) {
                                    video.close(); error("Source changed")
                                }
                                // Build 121: pure cancel discards. The cooperative stop that makes
                                // cancel land is the same one stop-and-save uses, so the render
                                // ends as `partial = true` either way - the intent flag set by the
                                // cancel branch is what separates the two here, at the result site.
                                if (v2DiscardPartial && video.partial) {
                                    video.close()
                                    v2VideoOutput = null
                                    val discardReport = unfinishedReport("Cancelled and discarded; counters are partial")
                                    v2VideoReport = discardReport
                                    v2FailureReportPersisted = try {
                                        rememberV2Failure(discardReport)
                                    } catch (_: Exception) { false }
                                    v2RenderNotification.finish("Render cancelled")
                                    result.success(mapOf("ok" to false, "cancelled" to true, "discarded" to true))
                                    return@launch
                                }
                                v2VideoOutput = video
                                val renderMs = stopV2RenderClock()
                                v2VideoReport = V2RenderReport.completed(appVersion, runId, videoInfo.width, videoInfo.height,
                                    videoInfo.rotation, videoInfo.durationUs / 1000L, videoInfo.hasAudio, sourceCount,
                                    lockFirstFace, fastDetector, modelThreads, preserveMaskGaps, preserveTargetMouth,
                                    video.frames, video.swapped, video.trackingLost, renderMs, video.timingsMs,
                                    video.partial, video.outputDurationUs / 1000L,
                                    preview != null, preview?.stats()?.first ?: 0, preview?.stats()?.second ?: 0L,
                                    inputCodec = videoInfo.codec, inputNominalFps = videoInfo.nominalFps,
                                    outputWidth = video.width, outputHeight = video.height, audioSamples = video.audioSamples,
                                    previewFailures = preview?.failureCount() ?: 0, smallDetectorInput = smallDetectorInput, detectorCounts = video.detectorCounts, wideTargetMouth = wideTargetMouth, allowReacquire = allowReacquire, testClip = video.testClip, releaseVideoPreparation = releaseVideoPreparation, protectForeground = protectForeground, smoothLandmarks = smoothLandmarks, recoverPartialLandmarks = recoverPartialLandmarks, performance = performance?.summary())
                                completedReportForSave = v2VideoReport
                                v2VideoProgress = mapOf("frames" to video.frames, "swapped" to video.swapped,
                                    "fraction" to 1.0, "phase" to "saving", "elapsedMs" to renderMs)
                                v2RenderNotification.update(video.frames, null, saving = true)
                                val saveStarted = android.os.SystemClock.elapsedRealtime()
                                val saveError = try {
                                    saveV2VideoToAppGallery(video)
                                    null
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (e: Exception) {
                                    if (e.message == "App Gallery is full") "App Gallery has reached its item limit. Remove an item from App Gallery and retry saving."
                                    else "App Gallery save could not be confirmed. Check the Gallery before retrying to avoid a duplicate."
                                }
                                if (saveError != null) {
                                    v2FailureReportPersisted = try {
                                        rememberV2Failure(V2ReportHistoryPolicy.saveFailure(checkNotNull(completedReportForSave)))
                                    } catch (_: Exception) { false }
                                }
                                v2VideoProgress = mapOf("frames" to video.frames, "swapped" to video.swapped,
                                    "fraction" to 1.0, "phase" to "finished", "elapsedMs" to renderMs,
                                    "saveMs" to (android.os.SystemClock.elapsedRealtime() - saveStarted))
                                v2RenderNotification.finish(if (saveError == null) "Saved to App Gallery" else "Save not confirmed; check App Gallery")
                                result.success(mapOf("ok" to true, "frames" to video.frames, "swapped" to video.swapped,
                                    "savedToAppGallery" to (saveError == null), "saveError" to saveError, "partial" to video.partial, "testClip" to video.testClip))
                            } catch (_: kotlinx.coroutines.CancellationException) {
                                // A cancellation during the atomic gallery transaction cannot prove
                                // whether the index committed; never claim the result was discarded.
                                stopV2RenderClock()
                                val saving = v2CancelDuringSave || v2VideoProgress["phase"] == "saving"
                                val report = if (saving && completedReportForSave != null)
                                    V2ReportHistoryPolicy.saveInterrupted(checkNotNull(completedReportForSave))
                                    else unfinishedReport("Cancelled and discarded; counters are partial")
                                v2VideoReport = report
                                v2FailureReportPersisted = rememberV2Failure(report)
                                v2RenderNotification.finish(if (saving) "Save interrupted; check App Gallery" else "Render cancelled")
                                result.success(mapOf("ok" to false, "cancelled" to true, "saveUncertain" to saving))
                            } catch (_: OutOfMemoryError) {
                                val report = unfinishedReport(stage.get().failureStatus(memory = true))
                                v2VideoReport = report
                                v2FailureReportPersisted = rememberV2Failure(report)
                                v2RenderNotification.finish("Render failed")
                                result.error("MEMORY", "V2 video ran out of memory. Try a smaller video and close other apps.", null)
                            } catch (e: Exception) {
                                val sourceLimit = e is IllegalArgumentException && e.message == "A V2 source photo exceeds the individual full-resolution memory limit"
                                val noAudio = e is IllegalStateException && e.message == "No audio samples overlap the rendered video"
                                val report = unfinishedReport(when {
                                    sourceLimit -> "Failed: a source photo exceeds the 12-megapixel per-photo limit"
                                    noAudio -> "Failed: no audio samples overlap rendered frames"
                                    else -> stage.get().failureStatus(memory = false)
                                })
                                v2VideoReport = report
                                v2FailureReportPersisted = rememberV2Failure(report)
                                v2RenderNotification.finish("Render failed")
                                when {
                                    e is V2ProtectionModel.InvalidModel -> result.error("PROTECTION_MODEL", "Foreground model verification failed. Re-import the supported model or turn protection off; no video was saved.", null)
                                    sourceLimit -> result.error("SOURCE_LIMIT", "A selected source photo exceeds 12 megapixels. Choose a smaller photo for this build.", null)
                                    noAudio -> result.error("AUDIO_RANGE", "No audio samples overlap the rendered frames. No video was saved; try rendering a longer segment.", null)
                                    else -> result.error("VIDEO", "V2 video could not be completed. Cause unknown; the codec, audio, rotation, color format, storage or source may be unsupported.", null)
                                }
                            } finally {
                            stopV2RenderClock(); v2RenderBusy = false; v2VideoJob = null
                            v2StopRequest = null; v2DiscardPartial = false
                            // Build 121: every exit path must drop the wake lock and the
                            // foreground service, not just the paths that call finish().
                            v2RenderNotification.releaseIfStillHeld()
                            com.neroturbo.swap.engine.SwapForegroundService.stop(applicationContext)
                        }
                        }
                        v2VideoJob?.start()
                    }
                }
                "stopAndSaveVideo" -> {
                    val frames = (v2VideoProgress["frames"] as? Number)?.toInt() ?: 0
                    if (v2VideoJob == null || v2VideoProgress["phase"] != "rendering") {
                        result.error("NOT_RENDERING", "No V2 render is currently running.", null)
                    } else if (frames < 2) {
                        result.error("TOO_EARLY", "Wait until at least two frames have been rendered before saving a partial video.", null)
                    } else {
                        v2StopRequest?.request()
                        result.success(null)
                    }
                }
                "cancelVideo" -> {
                    // Acknowledge immediately, but native codec/inference/IO cannot be forcibly
                    // interrupted safely. A save already committing may still reach Gallery.
                    val active = v2VideoJob != null
                    if (active) {
                        v2CancelDuringSave = v2VideoProgress["phase"] == "saving"
                        // Build 121: the cooperative stop is what every frame loop polls. Without
                        // this call a cancel only set a coroutine flag that the decoder dequeue,
                        // the encoder drain and the NonCancellable cleanup block never saw, so the
                        // button sat on "Cancelling..." until the render finished on its own.
                        v2StopRequest?.request()
                        // Pure cancel means discard. A cancel that lands during the save phase is
                        // still a save-interruption, not a discard - v2CancelDuringSave covers it.
                        v2DiscardPartial = !v2CancelDuringSave
                        v2VideoJob?.cancel()
                        // A single cancel() is a request, not a stop. Frame loops check
                        // ensureActive() between frames, but a decoder dequeue or an encoder
                        // drain can hold the coroutine for seconds, and anything caught inside
                        // the NonCancellable resource-cleanup block will not see the flag at all.
                        // Re-asserting on a short cadence costs nothing and is the difference
                        // between a cancel that lands and one that appears to do nothing.
                        uiScope.launch {
                            repeat(6) {
                                kotlinx.coroutines.delay(1200)
                                val job = v2VideoJob ?: return@launch
                                if (!job.isActive) return@launch
                                job.cancel()
                            }
                        }
                    }
                    result.success(
                        mapOf(
                            "requested" to active,
                            "saveUncertain" to v2CancelDuringSave,
                            "phase" to v2VideoProgress["phase"]
                        )
                    )
                }
                "saveVideo" -> {
                    val video = v2VideoOutput
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy) {
                        result.error("BUSY", "A V2 operation is already in progress", null)
                    } else if (video == null) {
                        result.error("NO_RESULT", "Render a V2 video before saving.", null)
                    } else {
                        v2RenderBusy = true
                        val reportBeforeRetry = v2VideoReport
                        uiScope.launch {
                            try {
                                saveV2VideoToAppGallery(video)
                                result.success(mapOf("ok" to true, "savedToAppGallery" to true))
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                v2FailureReportPersisted = try {
                                    rememberV2Failure(V2ReportHistoryPolicy.saveInterrupted(checkNotNull(reportBeforeRetry)))
                                } catch (_: Exception) { false }
                                throw e
                            } catch (e: Exception) {
                                v2FailureReportPersisted = try {
                                    rememberV2Failure(V2ReportHistoryPolicy.saveFailure(checkNotNull(reportBeforeRetry)))
                                } catch (_: Exception) { false }
                                val message = if (e.message == "App Gallery is full") "App Gallery has reached its item limit. Remove an item from App Gallery and retry saving."
                                    else "App Gallery save could not be confirmed. Check the Gallery before retrying to avoid a duplicate."
                                result.error("SAVE", message, null)
                            } finally { v2RenderBusy = false }
                        }
                    }
                }
                "pickSources" -> {
                    if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy || v2PreviewBusy) {
                        result.error("BUSY", "A V2 operation is already in progress", null)
                    } else {
                        v2PickerBusy = true
                        pendingV2SourcesResult = result
                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        }
                        try {
                            @Suppress("DEPRECATION")
                            startActivityForResult(intent, REQ_PICK_V2_SOURCES)
                        } catch (_: Exception) {
                            pendingV2SourcesResult = null; v2PickerBusy = false
                            result.error("PICKER", "Could not open the photo picker", null)
                        }
                    }
                }
                "pickImage" -> {
                    val role = call.argument<String>("role")
                    if (role == null || !V2SelectionStore.validRole(role)) {
                        result.error("ARGUMENT", "Invalid V2 image role", null)
                    } else if (v2PickerBusy || v2CheckBusy || v2RenderBusy || v2DownloadBusy) {
                        result.error("BUSY", "A V2 operation is already in progress", null)
                    } else {
                        v2PickerBusy = true
                        pendingV2Result = result
                        pendingV2Role = role
                        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            Intent(MediaStore.ACTION_PICK_IMAGES).apply { type = "image/*" }
                        } else {
                            Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*" }
                        }
                        try {
                            @Suppress("DEPRECATION")
                            startActivityForResult(intent, REQ_PICK_V2_IMAGE)
                        } catch (_: Exception) {
                            pendingV2Result = null
                            v2PickerBusy = false
                            result.error("PICKER", "Could not open the image picker", null)
                        }
                    }
                }
                else -> result.notImplemented()
            }
        }

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL).setMethodCallHandler { call, originalResult ->
            val result = originalResult
            when (call.method) {
                // ---- Lab tab -------------------------------------------------------------
                "runSelfTest" -> {
                    uiScope.launch {
                        try {
                            // benchmarkProviders blocks: it closes and reloads every session
                            // for three providers. On Main that froze the window long enough
                            // for Android to offer "close or wait".
                            //
                            // Each provider is isolated. A JVM-level throw is caught per tier
                            // inside benchmarkProviders, but a native fault is not catchable
                            // from Java at all - it would end the process. So the tiers run
                            // one at a time and the UI receives whatever completed, with the
                            // remaining tiers marked as not attempted rather than reported as
                            // passing. This is also why the provider order matters: CPU first,
                            // so an accelerator that faults cannot cost the CPU result.
                            val face = withContext(Dispatchers.IO) {
                                LabProbe.syntheticFace()
                            } ?: throw IllegalStateException("Could not build the test face.")

                            val rows = withContext(Dispatchers.IO) {
                                NeuralFaceEngine.benchmarkProviders(
                                    applicationContext, face.first, face.second
                                )
                            }
                            // Store before answering, so a crash on the UI side cannot lose
                            // the measurement. Failing to write the log must never fail the
                            // run itself.
                            val saved = withContext(Dispatchers.IO) {
                                runCatching {
                                    BenchmarkLog.append(applicationContext, rows)
                                }.getOrDefault(-1)
                            }
                            result.success(rows + mapOf("logCount" to saved))
                        } catch (_: OutOfMemoryError) {
                            result.error("MEMORY", "Not enough memory to run the self-test.", null)
                        } catch (t: Throwable) {
                            result.error("SELFTEST", t.message ?: "Self-test failed.", null)
                        }
                    }
                }
                "profileProviders" -> {
                    uiScope.launch {
                        try {
                            // Same isolated, off-main-thread treatment as runSelfTest: this
                            // rebuilds sessions for three providers and a native fault in an
                            // accelerator is not catchable from Java.
                            val face = withContext(Dispatchers.IO) {
                                LabProbe.syntheticFace()
                            } ?: throw IllegalStateException("Could not build the test face.")
                            val rows = withContext(Dispatchers.IO) {
                                NeuralFaceEngine.profileProviders(
                                    applicationContext, face.first, face.second
                                )
                            }
                            val lines = rows.map { row ->
                                val p = row["profiler"] as? Map<*, *>
                                if (p != null) {
                                    AppLogger.log(
                                        applicationContext, "PROFILER",
                                        "${row["tier"]}: ${p["summary"]}"
                                    )
                                } else {
                                    AppLogger.log(
                                        applicationContext, "PROFILER",
                                        "${row["tier"]}: ${row["error"] ?: "no trace"}"
                                    )
                                }
                                mapOf(
                                    "tier" to row["tier"],
                                    "ok" to row["ok"],
                                    "summary" to (p?.get("summary") ?: row["error"]),
                                    "providers" to (p?.get("providers") ?: emptyList<Any>())
                                )
                            }
                            result.success(mapOf("ok" to true, "rows" to lines))
                        } catch (t: Throwable) {
                            result.error("PROFILER", t.message ?: "Profiling failed.", null)
                        }
                    }
                }
                "labPreflight" -> {
                    uiScope.launch {
                        try {
                            val uriStr = call.argument<String>("uri")
                            val uri = if (uriStr.isNullOrBlank()) null else Uri.parse(uriStr)
                            val rawInfo = call.argument<String>("renderInfo")
                            val renderInfo = if (rawInfo.isNullOrBlank()) {
                                null
                            } else {
                                runCatching { org.json.JSONObject(rawInfo) }.getOrNull()
                            }
                            result.success(LabPreflight.run(applicationContext, uri, renderInfo))
                        } catch (t: Throwable) {
                            result.error("PREFLIGHT", t.message ?: "Preflight failed.", null)
                        }
                    }
                }
                "labDriftCapture" -> {
                    uiScope.launch {
                        try {
                            val label = call.argument<String>("label") ?: "snapshot"
                            val out = withContext(Dispatchers.IO) {
                                LabDrift.capture(applicationContext, label)
                            }
                            result.success(out)
                        } catch (t: Throwable) {
                            result.error("DRIFT", t.message ?: "Could not capture settings.", null)
                        }
                    }
                }
                "labDriftDiff" -> {
                    uiScope.launch {
                        try {
                            val path = call.argument<String>("path")
                            if (path.isNullOrBlank()) {
                                result.success(mapOf("ok" to false, "error" to "No snapshot file given."))
                            } else {
                                val out = withContext(Dispatchers.IO) {
                                    LabDrift.diff(applicationContext, path)
                                }
                                result.success(out)
                            }
                        } catch (t: Throwable) {
                            result.error("DRIFT", t.message ?: "Could not compare settings.", null)
                        }
                    }
                }
                "labDriftList" -> {
                    uiScope.launch {
                        try {
                            val rows = withContext(Dispatchers.IO) {
                                val dir = java.io.File(cacheDir, "exports")
                                (dir.listFiles() ?: emptyArray())
                                    .filter { it.name.startsWith("TurboSwap_Drift_") && it.isFile }
                                    .sortedByDescending { it.lastModified() }
                                    .take(20)
                                    .map {
                                        mapOf(
                                            "path" to it.absolutePath,
                                            "name" to it.name,
                                            "bytes" to it.length(),
                                            "modified" to it.lastModified()
                                        )
                                    }
                            }
                            result.success(mapOf("ok" to true, "snapshots" to rows))
                        } catch (t: Throwable) {
                            result.error("DRIFT", t.message ?: "Could not list snapshots.", null)
                        }
                    }
                }
                "labShareFile" -> {
                    uiScope.launch {
                        try {
                            val path = call.argument<String>("path")
                            val file = if (path.isNullOrBlank()) null else java.io.File(path)
                            if (file == null || !file.exists()) {
                                result.success(mapOf("ok" to false, "error" to "That file no longer exists."))
                            } else {
                                withContext(Dispatchers.Main.immediate) {
                                    try {
                                        // Same share machinery the bug reporter uses, so a Lab
                                        // file leaves the device the same way a bug report does.
                                        val uri = VaultManager.getShareUri(applicationContext, file)
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, "[TurboSwap v${BuildConfig.VERSION_NAME}] ${file.name}")
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        startActivity(Intent.createChooser(send, "Share Lab file"))
                                        result.success(mapOf("ok" to true))
                                    } catch (t: Throwable) {
                                        result.success(
                                            mapOf(
                                                "ok" to false,
                                                "error" to (t.message ?: "No share app found"),
                                                "path" to file.absolutePath
                                            )
                                        )
                                    }
                                }
                            }
                        } catch (t: Throwable) {
                            result.error("SHARE", t.message ?: "Could not share that file.", null)
                        }
                    }
                }
                "labDriftInert" -> {
                    uiScope.launch {
                        try {
                            val rows = LabDrift.inert(AppSettings.load(applicationContext))
                            result.success(mapOf("ok" to true, "rows" to rows))
                        } catch (t: Throwable) {
                            result.error("DRIFT", t.message ?: "Could not read settings.", null)
                        }
                    }
                }
                "inspectMask" -> {
                    uiScope.launch {
                        try {
                            val r = withContext(Dispatchers.IO) {
                                val uri = call.argument<String>("uri")
                                val frame = frameFromUri(
                                    applicationContext, uri,
                                    call.argument<Boolean>("isImage") ?: false
                                )
                                    ?: return@withContext null
                                MaskInspector.inspect(
                                    applicationContext, frame.first, frame.second,
                                    call.argument<String>("masker") ?: "auto"
                                )
                            }
                            if (r == null) {
                                result.error("FRAME", "Could not read a frame from that video.", null)
                            } else {
                                result.success(mapOf(
                                    "ok" to r.ok, "maskerId" to r.maskerId,
                                    "width" to r.width, "height" to r.height,
                                    "maskPng" to r.maskPng, "overlayPng" to r.overlayPng,
                                    "maskMs" to r.maskMs, "coverage" to r.coverage,
                                    "error" to r.error
                                ))
                            }
                        } catch (t: Throwable) {
                            result.error("MASK", t.message ?: "Mask inspection failed.", null)
                        }
                    }
                }
                "identityBlendLab" -> {
                    uiScope.launch {
                        try {
                            val out = withContext(Dispatchers.IO) {
                                val uri = call.argument<String>("uri")
                                val frame = frameFromUri(
                                    applicationContext, uri,
                                    call.argument<Boolean>("isImage") ?: false
                                )
                                    ?: return@withContext null
                                IdentityBlendLab.run(
                                    applicationContext, frame.first, frame.first, frame.second
                                )
                            }
                            if (out == null) {
                                result.error("FRAME", "Could not read a frame from that video.", null)
                            } else {
                                result.success(mapOf(
                                    "ok" to true,
                                    "samples" to out.map {
                                        mapOf(
                                            "weight" to it.weight.toDouble(),
                                            "score" to it.score,
                                            "swapMs" to it.swapMs,
                                            "swapperId" to it.swapperId
                                        )
                                    }
                                ))
                            }
                        } catch (t: Throwable) {
                            result.error("BLEND", t.message ?: "Blend lab failed.", null)
                        }
                    }
                }
                "probeProviders" -> {
                    uiScope.launch {
                        try {
                            val rows = withContext(Dispatchers.IO) {
                                NeuralFaceEngine.probeProviders(applicationContext)
                            }
                            result.success(mapOf("rows" to rows))
                        } catch (t: Throwable) {
                            result.error("PROBE", t.message ?: "Provider probe failed.", null)
                        }
                    }
                }
                "benchmarkLog" -> {
                    uiScope.launch {
                        try {
                            val rows = withContext(Dispatchers.IO) {
                                BenchmarkLog.read(applicationContext, limit = 50)
                            }
                            result.success(mapOf("ok" to true, "records" to rows))
                        } catch (t: Throwable) {
                            result.error("LOG", t.message ?: "Could not read the log.", null)
                        }
                    }
                }
                "clearBenchmarkLog" -> {
                    uiScope.launch {
                        try {
                            val ok = withContext(Dispatchers.IO) {
                                BenchmarkLog.clear(applicationContext)
                            }
                            result.success(ok)
                        } catch (t: Throwable) {
                            result.error("LOG", t.message ?: "Could not clear the log.", null)
                        }
                    }
                }
                "clearOrtCache" -> {
                    uiScope.launch {
                        try {
                            result.success(
                                withContext(Dispatchers.IO) {
                                    NeuralFaceEngine.clearOrtCache(applicationContext)
                                }
                            )
                        } catch (t: Throwable) {
                            result.error("CACHE", t.message ?: "Could not clear the cache.", null)
                        }
                    }
                }
                "reloadNeuralSessions" -> {
                    uiScope.launch {
                        try {
                            result.success(
                                withContext(Dispatchers.IO) {
                                    NeuralFaceEngine.reloadSessions(applicationContext)
                                }
                            )
                        } catch (t: Throwable) {
                            result.error("RELOAD", t.message ?: "Could not reopen sessions.", null)
                        }
                    }
                }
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
                    uiScope.launch(Dispatchers.IO) {
                        val updated = AppSettings.update(applicationContext, patch).toMap()
                        withContext(Dispatchers.Main.immediate) { result.success(updated) }
                    }
                }

                "setSecureScreen" -> {
                    val secure = call.argument<Boolean>("secure") ?: false
                    if (secure) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                    result.success(true)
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
                            // No EXTRA_PICK_IMAGES_MAX: the system picker's own limit applies.
                            // A hard 16 here was an arbitrary cap the owner kept hitting.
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
                    uiScope.launch(Dispatchers.IO) {
                        val snap = ModelHubManager.getStatusSnapshot(applicationContext) + mapOf("capabilities" to NeuralFaceEngine.activeCapabilities())
                        withContext(Dispatchers.Main.immediate) { result.success(snap) }
                    }
                }

                "startDownload" -> {
                    ModelHubManager.startDownload(applicationContext, call.argument<List<String>>("ids") ?: emptyList())
                    result.success(true)
                }

                "downloadModelBundle" -> {
                    val packId = call.argument<String>("packId") ?: "starter"
                    val settings = AppSettings.load(applicationContext)
                    if (settings.strictOfflineMode) {
                        result.success(mapOf("ok" to false, "error" to "Strict Offline Mode is ON — disable it in Settings to download models"))
                    } else if (settings.wifiOnlyDownloads && !ModelHubManager.isWifiConnected(applicationContext)) {
                        result.success(mapOf("ok" to false, "error" to "Wi-Fi Only Guard active — connect to Wi-Fi or disable in Settings"))
                    } else {
                        val queued = ModelHubManager.downloadBundle(applicationContext, packId)
                        result.success(mapOf("ok" to true, "queued" to queued))
                    }
                }

                "verifyModelIntegrity" -> {
                    val id = call.argument<String>("id") ?: ""
                    uiScope.launch(Dispatchers.IO) {
                        val out = ModelHubManager.verifyModelIntegrity(applicationContext, id)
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
                "removeVideoSideSource" -> result.success(VideoSwapEngine.removeVideoSideSource(call.argument<String>("id") ?: ""))
                "clearVideoSideSources" -> result.success(VideoSwapEngine.clearVideoSideSources())

                "probeVideoFaces" -> {
                    val ms = (call.argument<Number>("timeMs") ?: 0).toLong()
                    // "v2" probes the V2 tab's own video; anything else probes the Video tab target.
                    val src = if (call.argument<String>("source") == "v2") v2VideoUri else VideoSwapEngine.currentVideoUri()
                    uiScope.launch {
                        result.success(src?.let { VideoSwapEngine.probeFacesAt(applicationContext, it, ms) })
                    }
                }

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
                        context = applicationContext,
                        livePreview = call.argument<Boolean>("livePreview"),
                        showMetrics = call.argument<Boolean>("showMetrics"),
                        faceRecMetric = call.argument<Boolean>("faceRecMetric")
                    )
                    result.success(true)
                }

                "navigationRenderStatus" -> result.success(mapOf(
                    "videoRunning" to VideoSwapEngine.isRendering(),
                    "v2Running" to (v2VideoJob?.isActive == true),
                    "v2ModelsInstalled" to (V2ModelManager.snapshot(applicationContext)["installed"] == true)
                ))
                "getVideoStatus" -> result.success(VideoSwapEngine.getStatusSnapshot())

                "startVideoSwap" -> {
                    val gradeRaw = call.argument<List<Double>>("gradeParams") ?: emptyList()
                    val gradeArr = FloatArray(24) { i -> gradeRaw.getOrElse(i) { 0.0 }.toFloat() }
                    val opts = VideoSwapOptions(
                        mode = call.argument<String>("mode") ?: "adaptive_neural",
                        // Same cap as the Dart slider. A saved recipe or an older UI cannot
                        // push patch reuse past 6 frames from here either.
                        keyframeInterval = (call.argument<Int>("keyframeInterval") ?: 1).coerceIn(1, 6),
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
                        lockFaceEmbedding = call.argument<List<Double>>("lockFaceEmbedding")
                            ?.takeIf { it.size == 512 }?.map { it.toFloat() }?.toFloatArray(),
                        lockFaceEmbeddings = lockEmbeddingsArg(call).takeIf { it.isNotEmpty() },
                        lockFaceKps = call.argument<List<Double>>("lockFaceKps")
                            ?.takeIf { it.size >= 10 }?.map { it.toFloat() }?.toFloatArray(),
                        morphCurve = call.argument<String>("morphCurve") ?: "linear",
                        splitScreenBeforeAfter = call.argument<Boolean>("splitScreenBeforeAfter") ?: false,
                        exportFormat = call.argument<String>("exportFormat") ?: "mp4",
                        maskExpand = (call.argument<Double>("maskExpand") ?: 0.0).toFloat(),
                        temporalOccReuse = call.argument<Boolean>("temporalOccReuse") ?: false,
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
                        videoSwapper = call.argument<String>("videoSwapper")?.takeIf { it in setOf("auto", "hififace", "hyperswap_1a", "simswap_256") },
                        videoMasker = call.argument<String>("videoMasker")?.takeIf { it in setOf("auto", "xseg_1", "bisenet_r34", "bisenet") },
                        videoRestorer = call.argument<String>("videoRestorer")?.takeIf { it in setOf("auto", "gfpgan_14", "gpen_512", "gpen") },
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

                // --- App-Only Gallery Vault + Folders/Favorites/Trash/PDF/AES ---
                "storageOverview" -> {
                    uiScope.launch(Dispatchers.IO) {
                        fun directFileBytes(name: String): Long = java.io.File(filesDir, name)
                            .listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
                        fun dirBytes(name: String): Long = java.io.File(filesDir, name)
                            .walkTopDown().filter { it.isFile }.sumOf { it.length() }
                        val stat = android.os.StatFs(filesDir.absolutePath)
                        val overview = mapOf(
                            "galleryBytes" to VaultManager.totalBytes(applicationContext),
                            "modelBytes" to directFileBytes("onnx_models"),
                            "v2ModelBytes" to directFileBytes("v2_models"),
                            // Added for the storage report. cacheBytes is what the Clear button
                            // frees; logsBytes is the render log, which is the one category a
                            // user can usually reclaim; freeBytes/totalBytes are the device,
                            // not the app, and are read-only context.
                            "cacheBytes" to dirBytes("cache") + java.io.File(cacheDir, "").let { c ->
                                c.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
                            },
                            "logsBytes" to directFileBytes("logs") + directFileBytes("render_log"),
                            "freeBytes" to stat.availableBytes,
                            "totalBytes" to stat.totalBytes)
                        withContext(Dispatchers.Main.immediate) { result.success(overview) }
                    }
                }
                "getVaultItems" -> {
                    uiScope.launch(Dispatchers.IO) {
                        VaultManager.backfillV2Thumbnails(applicationContext)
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
                    // PBKDF2 at 32k iterations is tens of milliseconds of CPU. Doing that on
                    // the platform-channel thread would stall the UI, so it goes to IO.
                    uiScope.launch(Dispatchers.IO) {
                        val hash = if (pin.isBlank()) "" else VaultSecurity.hashPin(pin)
                        AppSettings.update(applicationContext, mapOf("vaultPinHash" to hash))
                        withContext(Dispatchers.Main.immediate) {
                            if (pin.isNotBlank()) { vaultFailures = 0; vaultRetryAfterMs = 0L }
                            result.success(true)
                        }
                    }
                }

                "isBiometricAvailable" -> {
                    val bm = applicationContext.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
                    val ok = bm?.canAuthenticate(
                        android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
                    ) == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS
                    result.success(ok)
                }

                "authenticateBiometric" -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                        result.success(false); return@setMethodCallHandler
                    }
                    if (!AppSettings.load(applicationContext).vaultBiometricLock) {
                        // Not enabled: never prompt, and never treat this as success. A caller
                        // that gets `false` falls back to the PIN, which is the point.
                        result.success(false); return@setMethodCallHandler
                    }
                    uiScope.launch(Dispatchers.Main.immediate) {
                        try {
                            val executor = androidx.core.content.ContextCompat.getMainExecutor(this@MainActivity)
                            val prompt = android.hardware.biometrics.BiometricPrompt.Builder(this@MainActivity)
                                .setTitle("Unlock Vault")
                                .setSubtitle("Fingerprint shortcut. Your PIN always works.")
                                .setNegativeButton("Use PIN", executor) { _, _ -> result.success(false) }
                                .setAllowedAuthenticators(
                                    android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
                                )
                                .build()
                            vaultBiometricResult = result
                            // No CryptoObject: nothing here is a key operation. This gates a
                            // screen, and the PIN remains the thing that actually protects data.
                            prompt.authenticate(
                                android.os.CancellationSignal(),
                                executor,
                                object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                                    override fun onAuthenticationSucceeded(res: android.hardware.biometrics.BiometricPrompt.AuthenticationResult) {
                                        val r = vaultBiometricResult ?: return
                                        vaultBiometricResult = null
                                        r.success(true)
                                    }
                                    override fun onAuthenticationError(code: Int, msg: CharSequence) {
                                        val r = vaultBiometricResult ?: return
                                        vaultBiometricResult = null
                                        r.success(false)
                                    }
                                    override fun onAuthenticationFailed() {
                                        // A single bad read: stay open, let them retry.
                                    }
                                }
                            )
                        } catch (t: Throwable) {
                            vaultBiometricResult = null
                            result.success(false)
                        }
                    }
                }

                "verifyVaultPin" -> {
                    val pin = call.argument<String>("pin") ?: ""
                    uiScope.launch(Dispatchers.IO) {
                        val now = System.currentTimeMillis()
                        // Delay ladder, never a lockout: 30s, 60s, 120s ... capped at 5 min.
                        // A permanent lock on data with no recovery path was rejected, so this
                        // slows a person at the screen without ever stranding the owner.
                        if (now < vaultRetryAfterMs) {
                            val waitS = ((vaultRetryAfterMs - now) / 1000).toInt()
                            withContext(Dispatchers.Main.immediate) {
                                result.success(mapOf("ok" to false, "waitSeconds" to waitS))
                            }
                            return@launch
                        }
                        val stored = AppSettings.load(applicationContext).vaultPinHash
                        // A blank stored hash means no PIN was ever set, which must never
                        // authenticate an empty field.
                        if (stored.isNotBlank() && VaultSecurity.verifyPin(pin, stored)) {
                            vaultFailures = 0
                            vaultRetryAfterMs = 0L
                            // Opportunistic migration: a legacy SHA-256 hash is upgraded the
                            // first time the owner gets the PIN right, so nobody has to
                            // re-enter a PIN they already know.
                            if (VaultSecurity.isLegacy(stored)) {
                                AppSettings.update(
                                    applicationContext,
                                    mapOf("vaultPinHash" to VaultSecurity.hashPin(pin))
                                )
                            }
                            withContext(Dispatchers.Main.immediate) {
                                result.success(mapOf("ok" to true, "waitSeconds" to 0))
                            }
                        } else {
                            vaultFailures += 1
                            val waitS = if (vaultFailures < 4) 0
                                        else minOf(300, 30 shl (vaultFailures - 4))
                            vaultRetryAfterMs = if (waitS > 0) now + waitS * 1000L else 0L
                            withContext(Dispatchers.Main.immediate) {
                                result.success(
                                    mapOf("ok" to false, "waitSeconds" to waitS,
                                          "attemptsLeft" to maxOf(0, 4 - vaultFailures))
                                )
                            }
                        }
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
                                // The installer's ordering value. Frozen at 100; never a build
                                // number, and About must not label it as one.
                                "versionCode" to BuildConfig.VERSION_CODE,
                                // Which release this actually is. About shows this one.
                                "releaseBuild" to BuildConfig.RELEASE_BUILD,
                                "chipset" to (hw?.chipset?.label ?: "Unknown"),
                                "socLabel" to (hw?.socLabel ?: "Unknown"),
                                "gpuProfile" to (hw?.gpuProfile ?: "Unknown"),
                                "ramGb" to (hw?.ramGb?.toDouble() ?: 0.0),
                                "ramMb" to (hw?.ramTotalMb ?: 0L),
                                "ramSupported" to (hw?.ramSupported ?: true),
                                "apiLevel" to (hw?.apiLevel ?: Build.VERSION.SDK_INT),
                                "osSupported" to (hw?.osSupported ?: true),
                                "executionMode" to NeuralFaceEngine.executionModeLabel,
                                "securityStatus" to SecurityGuard.statusSummary(),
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
                        // `enabled` now means "the verbose debug switch is on", not "logging
                        // happens". The silent logger is always on with a hard 2 MB cap, so a
                        // bug that happens while the switch is off still leaves a trace.
                        val enabled = AppSettings.isDebugLoggingEnabled(applicationContext)
                        withContext(Dispatchers.Main.immediate) {
                            result.success(
                                mapOf(
                                    "logs" to txt,
                                    "sizeBytes" to bytes,
                                    "enabled" to enabled,
                                    "alwaysOn" to true,
                                    "capBytes" to AppLogger.capBytes()
                                )
                            )
                        }
                    }
                }

                // One-shot screenshot for a bug report. It captures TurboSwap's own window
                // only, it happens because the user tapped attach, and it writes one file.
                "captureBugScreenshot" -> {
                    uiScope.launch(Dispatchers.Main.immediate) { captureOwnWindow(result) }
                }

                // Recovery from a forgotten PIN. This is the one deliberately destructive
                // path in the app, so it is narrow: settings and the Vault go, downloaded
                // models stay. It is also, by construction, an attacker's button if they hold
                // an unlocked phone — see the 10-second hold and typed confirm on the Dart
                // side. The choice was recovery over resistance; it suits a personal phone and
                // would be wrong on a shared one.
                "wipeSettingsAndVault" -> {
                    uiScope.launch(Dispatchers.IO) {
                        val outcome = try {
                            // Vault first: if this throws, the settings file is still intact
                            // and the retry has something to work with.
                            val vault = File(filesDir, "vault")
                            vault.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
                            val prefs = applicationContext.getSharedPreferences(
                                "turboswap_settings_v10", Context.MODE_PRIVATE
                            )
                            prefs.edit().clear().commit()
                            // Models are untouched on purpose: re-downloading gigabytes is
                            // the part of a reinstall nobody should have to pay for.
                            mapOf("ok" to true)
                        } catch (t: Throwable) {
                            mapOf("ok" to false, "error" to (t.message ?: "Wipe failed"))
                        }
                        withContext(Dispatchers.Main.immediate) { result.success(outcome) }
                    }
                }

                "clearDebugLogs" -> {
                    AppLogger.clear(applicationContext)
                    result.success(true)
                }

                // The licence and notice texts ship in assets/licenses/. Until now the About
                // screen pointed at them without any way to open one, so "they are in this
                // build" was a claim the user could not check. An allowlist, because the
                // argument comes from Dart and must not become a way to read arbitrary
                // assets.
                "readLegalText" -> {
                    val name = call.argument<String>("name") ?: ""
                    val allowed = setOf(
                        "THIRD_PARTY_NOTICES.txt", "MODEL_LICENCES.txt", "GPL-3.0.txt",
                        "OpenRAIL-M.txt", "V2-Swap-Apache-2.0.txt", "V2-Swap-NOTICE.txt",
                        "inter-OFL.txt", "lato-OFL.txt", "nunito-OFL.txt",
                        "jetbrainsmono-OFL.txt", "outfit-OFL.txt", "plusjakartasans-OFL.txt",
                        "poppins-OFL.txt", "spacegrotesk-OFL.txt"
                    )
                    if (name !in allowed) {
                        result.error("NAME", "Unknown legal file.", null)
                        return@setMethodCallHandler
                    }
                    uiScope.launch(Dispatchers.IO) {
                        try {
                            val text = applicationContext.assets.open("licenses/$name")
                                .bufferedReader().use { it.readText() }
                            withContext(Dispatchers.Main.immediate) {
                                result.success(mapOf("ok" to true, "name" to name, "text" to text))
                            }
                        } catch (t: Throwable) {
                            withContext(Dispatchers.Main.immediate) {
                                result.success(mapOf("ok" to false, "error" to (t.message ?: "Could not read it.")))
                            }
                        }
                    }
                }

                "exportBugReport" -> {
                    val category = call.argument<String>("category") ?: "General Bug"
                    val description = call.argument<String>("description") ?: ""
                    val includeLogs = call.argument<Boolean>("includeLogs") ?: true
                    val devEmail = (call.argument<String>("email") ?: AppSettings.load(applicationContext).devEmail).trim()
                    // Optional single screenshot the user chose to attach a moment ago.
                    val shotPath = call.argument<String>("screenshotPath")?.trim().orEmpty()
                    uiScope.launch(Dispatchers.IO) {
                        val reportFile = AppLogger.createBugReportFile(applicationContext, category, description, includeLogs)
                        withContext(Dispatchers.Main.immediate) {
                            try {
                                val uri = VaultManager.getShareUri(applicationContext, reportFile)
                                // Only a file this app wrote into its own cache may be
                                // attached, so a caller cannot use the report to exfiltrate an
                                // arbitrary path.
                                val shotFile = shotPath.takeIf { it.isNotBlank() }
                                    ?.let { File(it) }
                                    ?.takeIf { it.isFile && it.canonicalPath.startsWith(File(cacheDir, "exports").canonicalPath) }
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = if (shotFile != null) "*/*" else "text/plain"
                                    if (devEmail.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(devEmail))
                                    putExtra(Intent.EXTRA_SUBJECT, "[TurboSwap v${BuildConfig.VERSION_NAME}] $category")
                                    putExtra(
                                        Intent.EXTRA_TEXT,
                                        "Category: $category\n\n$description\n\n" +
                                            "(Diagnostic report attached: ${reportFile.name}" +
                                            (if (shotFile != null) " + 1 screenshot" else "") + ")"
                                    )
                                    if (shotFile != null) {
                                        putExtra(
                                            Intent.EXTRA_STREAM,
                                            ArrayList<Uri>().apply {
                                                add(uri)
                                                add(VaultManager.getShareUri(applicationContext, shotFile))
                                            }
                                        )
                                    } else {
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                    }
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

    /**
     * Captures this app's own window, once, for a bug report.
     *
     * Deliberately NOT MediaProjection. On API 34+ a projection session demands a foreground
     * service and a persistent notification, and it can see other apps. PixelCopy on our own
     * window needs no permission, cannot observe anything outside TurboSwap, and is a single
     * frame rather than a session that has to be remembered and stopped.
     */
    private fun captureOwnWindow(result: MethodChannel.Result) {
        val view = window.decorView
        if (view.width <= 0 || view.height <= 0) {
            result.success(mapOf("ok" to false, "error" to "Window not ready"))
            return
        }
        val bmp = android.graphics.Bitmap.createBitmap(
            view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            result.success(mapOf("ok" to false, "error" to "Needs Android 8 or newer"))
            return
        }
        android.view.PixelCopy.request(window, bmp, { code ->
            if (code != android.view.PixelCopy.SUCCESS) {
                bmp.recycle()
                result.success(mapOf("ok" to false, "error" to "Capture failed ($code)"))
                return@request
            }
            uiScope.launch(Dispatchers.IO) {
                val outcome = try {
                    val dir = File(cacheDir, "exports").apply { mkdirs() }
                    val out = File(dir, "TurboSwap_screenshot_${System.currentTimeMillis()}.png")
                    java.io.FileOutputStream(out).use {
                        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 92, it)
                    }
                    mapOf("ok" to true, "path" to out.absolutePath)
                } catch (t: Throwable) {
                    mapOf("ok" to false, "error" to (t.message ?: "Could not save"))
                } finally {
                    bmp.recycle()
                }
                withContext(Dispatchers.Main.immediate) { result.success(outcome) }
            }
        }, Handler(Looper.getMainLooper()))
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == REQ_IMPORT_V2_PROTECTION) {
            val res = pendingV2ProtectionResult ?: return
            pendingV2ProtectionResult = null
            val uri = if (resultCode == Activity.RESULT_OK) data?.data else null
            if (uri == null) { v2PickerBusy = false; res.success(mapOf("cancelled" to true)); return }
            v2DownloadBusy = true
            v2DownloadJob = uiScope.launch {
                try {
                    V2ProtectionModel.import(applicationContext, uri)
                    res.success(mapOf("ok" to true))
                } catch (_: kotlinx.coroutines.CancellationException) {
                    res.success(mapOf("cancelled" to true))
                } catch (_: OutOfMemoryError) {
                    res.error("MEMORY", "Not enough memory to import the protection model.", null)
                } catch (_: Exception) {
                    res.error("MODEL", "Import failed. Select the exact supported XSeg file and check free storage. Existing model was not replaced.", null)
                } finally { v2PickerBusy = false; v2DownloadBusy = false; v2DownloadJob = null }
            }
            return
        }

        if (requestCode == REQ_IMPORT_V2_MODELS || requestCode == REQ_EXPORT_V2_MODELS) {
            val res = pendingV2ArchiveResult ?: return
            pendingV2ArchiveResult = null
            val uri = if (resultCode == Activity.RESULT_OK) data?.data else null
            if (uri == null) { v2PickerBusy = false; res.success(mapOf("cancelled" to true)); return }
            val importing = requestCode == REQ_IMPORT_V2_MODELS
            v2DownloadBusy = true
            v2DownloadJob = uiScope.launch {
                try {
                    if (importing) V2ModelManager.importArchive(applicationContext, uri)
                    else V2ModelManager.exportArchive(applicationContext, uri)
                    res.success(mapOf("ok" to true))
                } catch (_: kotlinx.coroutines.CancellationException) {
                    res.success(mapOf("cancelled" to true))
                } catch (_: Exception) {
                    res.error("ARCHIVE", if (importing) "Import failed. Select the original V2 model ZIP and check free space." else "Backup failed. Check the selected location and available space.", null)
                } finally { v2PickerBusy = false; v2DownloadBusy = false; v2DownloadJob = null }
            }
            return
        }

        if (requestCode == REQ_PICK_V2_VIDEO) {
            val res = pendingV2VideoResult ?: return
            pendingV2VideoResult = null
            val uri = if (resultCode == Activity.RESULT_OK) data?.data else null
            if (uri == null) {
                v2PickerBusy = false; res.success(mapOf("cancelled" to true)); return
            }
            // Build 121: keep the read grant for the picked clip so a process loss mid-render
            // does not lose the input. A provider that offers no persistable grant is fine.
            persistReadGrant(uri)
            uiScope.launch {
                try {
                    // Explained inspection: a rejection now says which property of the file
                    // failed. The old catch-all message made every cause indistinguishable.
                    val (info, why) = V2VideoDecoder.inspectExplained(applicationContext, uri)
                    if (info == null) {
                        res.success(mapOf("cancelled" to false, "error" to (why ?: "This video could not be used.")))
                        return@launch
                    }
                    clearV2VideoOutput()
                    v2VideoUri = uri; v2VideoInfo = info; v2VideoProgress = emptyMap(); v2RenderClock.clear()
                    res.success(mapOf("cancelled" to false, "state" to v2VideoSnapshot()))
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (t: Throwable) {
                    res.success(mapOf("cancelled" to false, "error" to
                        "Could not use this video (${t.javaClass.simpleName}: ${t.message ?: "no detail"})."))
                } finally { v2PickerBusy = false }
            }
            return
        }

        if (requestCode == REQ_PICK_V2_SOURCES) {
            val res = pendingV2SourcesResult ?: return
            pendingV2SourcesResult = null
            val uris = LinkedHashSet<Uri>()
            if (resultCode == Activity.RESULT_OK && data != null) {
                data.clipData?.let { clip -> for (i in 0 until minOf(clip.itemCount, 32)) clip.getItemAt(i).uri?.let(uris::add) }
                data.data?.let(uris::add)
            }
            if (uris.isEmpty()) { v2PickerBusy = false; res.success(mapOf("cancelled" to true)); return }
            val truncated = (data?.clipData?.itemCount ?: 0) > 32
            for (u in uris.take(32)) persistReadGrant(u)
            uiScope.launch {
                var added = 0; var failed = 0
                try {
                    for (uri in uris.take(32)) {
                        try {
                            v2SelectionStore.select(applicationContext, uri, v2SelectionStore.nextSourceRole())
                            if (added == 0) { v2ResultStore.clear(); clearV2VideoOutput() }
                            added++
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: OutOfMemoryError) { failed++; break }
                        catch (_: Exception) { failed++ }
                    }
                    res.success(mapOf("cancelled" to false, "added" to added, "failed" to failed,
                        "truncated" to truncated, "state" to v2SelectionStore.snapshot()))
                } finally { v2PickerBusy = false }
            }
            return
        }

        if (requestCode == REQ_PICK_V2_IMAGE) {
            val res = pendingV2Result ?: return
            pendingV2Result = null
            val uri = if (resultCode == Activity.RESULT_OK) data?.data else null
            if (uri == null) {
                v2PickerBusy = false
                res.success(mapOf("cancelled" to true))
                return
            }
            val role = pendingV2Role
            persistReadGrant(uri)
            uiScope.launch {
                try {
                    val state = v2SelectionStore.select(applicationContext, uri, role)
                    v2ResultStore.clear()
                    clearV2VideoOutput()
                    res.success(mapOf("cancelled" to false, "state" to state))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: OutOfMemoryError) {
                    res.success(mapOf("cancelled" to false, "error" to "Not enough memory to select this photo. Close other apps or try a smaller file."))
                } catch (_: Exception) {
                    // Do not expose content URIs, file names or detector internals.
                    res.success(mapOf("cancelled" to false, "error" to "Could not use this photo. Try a clear, front-facing image under 24 MiB."))
                } finally {
                    v2PickerBusy = false
                }
            }
            return
        }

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
                        "video_side" -> VideoSwapEngine.addVideoSourcesFromUris(applicationContext, uris, replace, isSide = true)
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
                    res.success(mapOf("cancelled" to false, "ready" to false, "error" to
                        "This video could not be read (${t.javaClass.simpleName}: ${t.message ?: "no detail"}). " +
                        "If it plays elsewhere, convert it to H.264 MP4 and try again."))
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

    override fun onStop() {
        super.onStop()
        if (!VideoSwapEngine.isRendering()) {
            try {
                NeuralFaceEngine.releaseHeavySessions(keepEmbedder = false)
                SwapController.trimHeavyBitmaps()
            } catch (_: Throwable) {}
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!VideoSwapEngine.isRendering() && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            try {
                NeuralFaceEngine.releaseHeavySessions(keepEmbedder = false)
                SwapController.trimHeavyBitmaps()
            } catch (_: Throwable) {}
        }
    }

    override fun onDestroy() {
        uiScope.cancel()
        clearV2VideoOutput()
        v2ResultStore.close()
        v2SelectionStore.close()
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
