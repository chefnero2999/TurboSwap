package com.neroturbo.swap.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

data class ModelCatalogItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: String, // "embedder", "swapper", "masker", "restorer", "upscaler"
    val role: String,     // "required", "recommended", "optional"
    val license: String,
    val primaryFile: String,
    val mirrorQuantizedFile: String,
    val acceptedAliases: List<String>,
    val expectedSizeBytes: Long,
    val defaultUrl: String
)

object ModelHubManager {

    private const val PREFS_NAME = "turboswap_model_hub"
    private const val KEY_MIRROR_URL = "custom_mirror_url"

    val catalog: List<ModelCatalogItem> = listOf(
        ModelCatalogItem(
            id = "arcface",
            title = "ArcFace R50 Identity",
            subtitle = "512-d facial identity embedder (112×112)",
            category = "embedder",
            role = "required",
            license = "InsightFace Non-Commercial",
            primaryFile = "arcface_w600k_r50.onnx",
            mirrorQuantizedFile = "arcface_r50_int8.onnx",
            acceptedAliases = listOf("arcface_w600k_r50.onnx", "arcface_r50_int8.onnx", "arcface_r50.onnx"),
            expectedSizeBytes = 174_390_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.0.0/resolve/main/arcface_w600k_r50.onnx"
        ),
        ModelCatalogItem(
            id = "crossface",
            title = "CrossFace HiFiFace",
            subtitle = "Zero-drift identity bridge for HiFiFace-256",
            category = "embedder",
            role = "required",
            license = "FaceFusion Model Pack",
            primaryFile = "crossface_hififace.onnx",
            mirrorQuantizedFile = "crossface_hififace_fp16.onnx",
            acceptedAliases = listOf("crossface_hififace.onnx", "crossface_hififace_fp16.onnx", "crossface_hififace_int8.onnx"),
            expectedSizeBytes = 22_080_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.4.0/resolve/main/crossface_hififace.onnx"
        ),
        ModelCatalogItem(
            id = "hififace",
            title = "HiFiFace-256 Generator",
            subtitle = "Fast core neural face synthesizer + occlusion mask",
            category = "swapper",
            role = "required",
            license = "GuijiAI Research",
            primaryFile = "hififace_unofficial_256.onnx",
            mirrorQuantizedFile = "hififace_256_int8.onnx",
            acceptedAliases = listOf("hififace_unofficial_256.onnx", "hififace_256_int8.onnx", "hififace_256.onnx"),
            expectedSizeBytes = 203_780_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.1.0/resolve/main/hififace_unofficial_256.onnx"
        ),
        ModelCatalogItem(
            id = "hyperswap_1a",
            title = "HyperSwap 1A-256 (FP16)",
            subtitle = "Ultra-realistic expression-faithful 256×256 swapper",
            category = "swapper",
            role = "optional",
            license = "FaceFusion HyperSwap",
            primaryFile = "hyperswap_1a_256.onnx",
            mirrorQuantizedFile = "hyperswap_1a_256.onnx",
            acceptedAliases = listOf("hyperswap_1a_256.onnx"),
            expectedSizeBytes = 402_700_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.3.0/resolve/main/hyperswap_1a_256.onnx"
        ),
        ModelCatalogItem(
            id = "simswap_256",
            title = "SimSwap 256",
            subtitle = "High-similarity facial structure swapper (needs CrossFace SimSwap)",
            category = "swapper",
            role = "optional",
            license = "SimSwap Research",
            primaryFile = "simswap_256.onnx",
            mirrorQuantizedFile = "simswap_256.onnx",
            acceptedAliases = listOf("simswap_256.onnx"),
            expectedSizeBytes = 220_400_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.0.0/resolve/main/simswap_256.onnx"
        ),
        ModelCatalogItem(
            id = "crossface_simswap",
            title = "CrossFace SimSwap",
            subtitle = "Identity converter bridge for SimSwap 256",
            category = "embedder",
            role = "optional",
            license = "FaceFusion Model Pack",
            primaryFile = "crossface_simswap.onnx",
            mirrorQuantizedFile = "crossface_simswap.onnx",
            acceptedAliases = listOf("crossface_simswap.onnx"),
            expectedSizeBytes = 22_080_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.4.0/resolve/main/crossface_simswap.onnx"
        ),
        ModelCatalogItem(
            id = "bisenet",
            title = "BiSeNet ResNet18 Parser",
            subtitle = "Fast semantic guard for glasses, hair & hats",
            category = "masker",
            role = "recommended",
            license = "MIT (yakhyo/face-parsing)",
            primaryFile = "bisenet_resnet_18.onnx",
            mirrorQuantizedFile = "bisenet_r18_int8.onnx",
            acceptedAliases = listOf("bisenet_resnet_18.onnx", "bisenet_r18_int8.onnx"),
            expectedSizeBytes = 53_210_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.1.0/resolve/main/bisenet_resnet_18.onnx"
        ),
        ModelCatalogItem(
            id = "bisenet_r34",
            title = "BiSeNet ResNet34 HQ",
            subtitle = "Precision semantic parser for complex hairlines & frames",
            category = "masker",
            role = "optional",
            license = "MIT (yakhyo/face-parsing)",
            primaryFile = "bisenet_resnet_34.onnx",
            mirrorQuantizedFile = "bisenet_resnet_34.onnx",
            acceptedAliases = listOf("bisenet_resnet_34.onnx"),
            expectedSizeBytes = 93_600_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.0.0/resolve/main/bisenet_resnet_34.onnx"
        ),
        ModelCatalogItem(
            id = "xseg_1",
            title = "XSeg-1 Occlusion Mask",
            subtitle = "Fast 256×256 hand/mic/hair occlusion detector",
            category = "masker",
            role = "optional",
            license = "GPL-3.0 (DeepFaceLab)",
            primaryFile = "xseg_1.onnx",
            mirrorQuantizedFile = "xseg_1.onnx",
            acceptedAliases = listOf("xseg_1.onnx"),
            expectedSizeBytes = 70_300_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.1.0/resolve/main/xseg_1.onnx"
        ),
        ModelCatalogItem(
            id = "gpen",
            title = "GPEN-BFR-256 HD",
            subtitle = "Fast eye, lash & skin texture restorer (256×256)",
            category = "restorer",
            role = "recommended",
            license = "GPEN Non-Commercial",
            primaryFile = "gpen_bfr_256.onnx",
            mirrorQuantizedFile = "gpen_bfr_256.onnx",
            acceptedAliases = listOf("gpen_bfr_256.onnx", "gpen_bfr_256_int8.onnx"),
            expectedSizeBytes = 75_790_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.0.0/resolve/main/gpen_bfr_256.onnx"
        ),
        ModelCatalogItem(
            id = "gpen_512",
            title = "GPEN-BFR-512 Ultra",
            subtitle = "Studio 512×512 high-resolution pore & iris restorer",
            category = "restorer",
            role = "optional",
            license = "GPEN Non-Commercial",
            primaryFile = "gpen_bfr_512.onnx",
            mirrorQuantizedFile = "gpen_bfr_512.onnx",
            acceptedAliases = listOf("gpen_bfr_512.onnx"),
            expectedSizeBytes = 284_300_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.0.0/resolve/main/gpen_bfr_512.onnx"
        ),
        ModelCatalogItem(
            id = "gfpgan_14",
            title = "GFPGAN v1.4 Studio",
            subtitle = "Clean natural 512×512 anti-mosaic portrait restorer",
            category = "restorer",
            role = "optional",
            license = "Apache-2.0 (TencentARC)",
            primaryFile = "gfpgan_1.4.onnx",
            mirrorQuantizedFile = "gfpgan_1.4.onnx",
            acceptedAliases = listOf("gfpgan_1.4.onnx"),
            expectedSizeBytes = 340_300_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.0.0/resolve/main/gfpgan_1.4.onnx"
        ),
        ModelCatalogItem(
            id = "span_x4",
            title = "SPAN Kendata ×4",
            subtitle = "Lightweight 1.7 MB neural 4× detail upscaler for exports",
            category = "upscaler",
            role = "optional",
            license = "Apache-2.0 (SPAN)",
            primaryFile = "span_kendata_x4.onnx",
            mirrorQuantizedFile = "span_kendata_x4.onnx",
            acceptedAliases = listOf("span_kendata_x4.onnx"),
            expectedSizeBytes = 1_720_000L,
            defaultUrl = "https://huggingface.co/facefusion/models-3.0.0/resolve/main/span_kendata_x4.onnx"
        )
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeStates = ConcurrentHashMap<String, Map<String, Any?>>()

    @Volatile
    var eventSink: ((Map<String, Any?>) -> Unit)? = null

    fun modelDir(context: Context): File = File(context.filesDir, "onnx_models").apply { mkdirs() }

    fun getMirrorUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_MIRROR_URL, "")?.trim() ?: ""
    }

    fun setMirrorUrl(context: Context, url: String) {
        val clean = url.trim().trimEnd('/')
        val safe = if (clean.isEmpty() || clean.startsWith("https://", ignoreCase = true)) clean else ""
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_MIRROR_URL, safe).apply()
    }

    fun resolveInstalledFile(context: Context, id: String): File? {
        val spec = catalog.firstOrNull { it.id == id } ?: return null
        val dir = modelDir(context)
        for (name in spec.acceptedAliases) {
            val f = File(dir, name)
            if (f.exists() && f.length() > 250_000L) return f
        }
        return null
    }

    fun areCoreModelsReady(context: Context): Boolean {
        val hasArc = resolveInstalledFile(context, "arcface") != null
        if (!hasArc) return false
        val hasHifi = resolveInstalledFile(context, "crossface") != null &&
            resolveInstalledFile(context, "hififace") != null
        val hasHyper = resolveInstalledFile(context, "hyperswap_1a") != null
        val hasSim = resolveInstalledFile(context, "simswap_256") != null &&
            resolveInstalledFile(context, "crossface_simswap") != null
        return hasHifi || hasHyper || hasSim
    }

    fun missingCoreDescriptions(context: Context): List<String> {
        val missing = mutableListOf<String>()
        if (resolveInstalledFile(context, "arcface") == null) {
            missing.add("ArcFace R50 Identity (Embedder)")
        }
        val hasCrossHifi = resolveInstalledFile(context, "crossface") != null
        val hasHifi = resolveInstalledFile(context, "hififace") != null
        val hasHyper = resolveInstalledFile(context, "hyperswap_1a") != null
        val hasSim = resolveInstalledFile(context, "simswap_256") != null &&
            resolveInstalledFile(context, "crossface_simswap") != null
        if (!(hasCrossHifi && hasHifi) && !hasHyper && !hasSim) {
            when {
                hasHifi && !hasCrossHifi -> missing.add("CrossFace HiFiFace (bridge for HiFiFace-256)")
                hasCrossHifi && !hasHifi -> missing.add("HiFiFace-256 Generator")
                resolveInstalledFile(context, "simswap_256") != null &&
                    resolveInstalledFile(context, "crossface_simswap") == null ->
                    missing.add("CrossFace SimSwap (bridge for SimSwap 256)")
                else -> missing.add("Core Swapper (CrossFace HiFiFace + HiFiFace-256, or HyperSwap 1A)")
            }
        }
        return missing
    }

    fun previewCacheBytes(context: Context): Long {
        val dir = File(context.cacheDir, "previews")
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun clearPreviewCache(context: Context): Long {
        val dir = File(context.cacheDir, "previews")
        if (!dir.exists()) return 0L
        var freed = 0L
        dir.walkBottomUp().forEach { f ->
            if (f != dir) {
                val len = if (f.isFile) f.length() else 0L
                if (f.delete()) freed += len
            }
        }
        return freed
    }

    fun clearTransientVideoScratch(context: Context) {
        val previewsDir = File(context.cacheDir, "previews")
        try {
            File(previewsDir, "sbs_live").deleteRecursively()
            previewsDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.startsWith("vid_live_")) f.delete()
            }
        } catch (_: Throwable) {}
    }

    fun getStatusSnapshot(context: Context): Map<String, Any?> {
        val dir = modelDir(context)
        val mirror = getMirrorUrl(context)
        var totalInstalledBytes = 0L
        val items = catalog.map { spec ->
            val installed = resolveInstalledFile(context, spec.id)
            if (installed != null) totalInstalledBytes += installed.length()
            val partFile = File(dir, "${spec.primaryFile}.part")
            val active = activeStates[spec.id]
            mapOf(
                "id" to spec.id,
                "title" to spec.title,
                "subtitle" to spec.subtitle,
                "category" to spec.category,
                "role" to spec.role,
                "license" to spec.license,
                "primaryFile" to spec.primaryFile,
                "installed" to (installed != null),
                "installedFile" to (installed?.name ?: ""),
                "installedBytes" to (installed?.length() ?: 0L),
                "expectedBytes" to spec.expectedSizeBytes,
                "partialBytes" to (if (partFile.exists()) partFile.length() else 0L),
                "downloading" to (activeJobs[spec.id]?.isActive == true),
                "progress" to (active?.get("progress") ?: if (installed != null) 1.0 else 0.0),
                "downloadedBytes" to (active?.get("downloadedBytes") ?: installed?.length() ?: 0L),
                "totalBytes" to (active?.get("totalBytes") ?: spec.expectedSizeBytes),
                "speedBps" to (active?.get("speedBps") ?: 0L),
                "status" to (active?.get("status") ?: if (installed != null) "installed" else "missing"),
                "error" to (active?.get("error") ?: "")
            )
        }
        return mapOf(
            "coreReady" to areCoreModelsReady(context),
            "missingCore" to missingCoreDescriptions(context),
            "mirrorUrl" to mirror,
            "totalInstalledBytes" to totalInstalledBytes,
            "previewCacheBytes" to previewCacheBytes(context),
            "models" to items
        )
    }

    private fun emitProgress(
        id: String,
        status: String,
        downloaded: Long,
        total: Long,
        speedBps: Long = 0L,
        error: String = ""
    ) {
        val progress = if (total > 0L) (downloaded.toDouble() / total.toDouble()).coerceIn(0.0, 1.0) else 0.0
        val payload = mapOf<String, Any?>(
            "modelId" to id,
            "status" to status,
            "downloadedBytes" to downloaded,
            "totalBytes" to total,
            "progress" to progress,
            "speedBps" to speedBps,
            "error" to error
        )
        if (status == "downloading") {
            activeStates[id] = payload
        } else {
            activeStates.remove(id)
        }
        eventSink?.invoke(payload)
    }

    private val downloadSemaphore = Semaphore(2)

    fun isWifiConnected(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } catch (_: Throwable) {
            true
        }
    }

    fun startDownload(context: Context, modelIds: List<String>) {
        val appCtx = context.applicationContext
        val settings = AppSettings.load(appCtx)
        if (settings.strictOfflineMode) {
            for (id in modelIds) {
                val spec = catalog.firstOrNull { it.id == id } ?: continue
                emitProgress(
                    id,
                    "error",
                    0L,
                    spec.expectedSizeBytes,
                    error = "Strict Offline Mode is ON — disable it in Settings to download models"
                )
            }
            AppLogger.log(appCtx, "ModelHub", "Blocked download for $modelIds because strictOfflineMode=true")
            return
        }
        if (settings.wifiOnlyDownloads && !isWifiConnected(appCtx)) {
            for (id in modelIds) {
                val spec = catalog.firstOrNull { it.id == id } ?: continue
                emitProgress(id, "error", 0L, spec.expectedSizeBytes, error = "Wi-Fi Only Guard active — connect to Wi-Fi or disable in Settings")
            }
            return
        }
        for (id in modelIds) {
            val spec = catalog.firstOrNull { it.id == id } ?: continue
            if (activeJobs[id]?.isActive == true) continue
            if (resolveInstalledFile(appCtx, id) != null) continue

            val job = scope.launch {
                try {
                    downloadSemaphore.withPermit {
                        downloadModelInternal(appCtx, spec)
                    }
                } catch (_: CancellationException) {
                    emitProgress(id, "cancelled", 0L, spec.expectedSizeBytes)
                } catch (t: Throwable) {
                    emitProgress(id, "error", 0L, spec.expectedSizeBytes, error = t.message ?: t.javaClass.simpleName)
                } finally {
                    activeJobs.remove(id)
                }
            }
            activeJobs[id] = job
        }
    }

    fun downloadBundle(context: Context, packId: String): List<String> {
        val ids = when (packId) {
            "starter" -> listOf("arcface", "crossface", "hififace", "bisenet")
            "video_turbo", "video_fast" -> listOf("arcface", "crossface", "hififace", "bisenet")
            else -> listOf("arcface", "crossface", "hififace")
        }
        startDownload(context, ids)
        return ids
    }

    fun verifyModelIntegrity(context: Context, modelId: String): Map<String, Any?> {
        val spec = catalog.firstOrNull { it.id == modelId }
            ?: return mapOf("ok" to false, "error" to "Unknown model")
        val f = resolveInstalledFile(context, modelId)
            ?: return mapOf("ok" to false, "error" to "Not installed")
        val len = f.length()
        if (len < (spec.expectedSizeBytes * 0.25).toLong().coerceAtLeast(250_000L)) {
            return mapOf("ok" to false, "error" to "Incomplete/corrupt file ($len bytes)")
        }
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(65536)
            FileInputStream(f).use { fis ->
                while (true) {
                    val n = fis.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            val sha = md.digest().joinToString("") { "%02x".format(it) }
            mapOf("ok" to true, "file" to f.name, "bytes" to len, "sha256" to sha.take(16))
        } catch (t: Throwable) {
            mapOf("ok" to false, "error" to (t.message ?: "Verify error"))
        }
    }

    fun cancelDownload(modelId: String?) {
        if (modelId.isNullOrBlank()) {
            activeJobs.values.forEach { it.cancel() }
            activeJobs.clear()
            activeStates.clear()
        } else {
            activeJobs.remove(modelId)?.cancel()
            activeStates.remove(modelId)
        }
    }

    private fun CoroutineScope.downloadModelInternal(context: Context, spec: ModelCatalogItem) {
        val dir = modelDir(context)
        val mirror = getMirrorUrl(context)
        val candidates = mutableListOf<Pair<String, String>>()
        if (mirror.isNotBlank()) {
            candidates.add("$mirror/${spec.mirrorQuantizedFile}" to spec.mirrorQuantizedFile)
            if (spec.mirrorQuantizedFile != spec.primaryFile) {
                candidates.add("$mirror/${spec.primaryFile}" to spec.primaryFile)
            }
        }
        candidates.add(spec.defaultUrl to spec.primaryFile)

        var lastError: Throwable? = null
        val maxAllowedBytes = maxOf(spec.expectedSizeBytes * 2L, 650_000_000L)
        for ((urlStr, targetFilename) in candidates) {
            if (!isActive) throw CancellationException()
            if (!urlStr.startsWith("https://", ignoreCase = true)) {
                lastError = RuntimeException("HTTPS required for downloads")
                continue
            }
            val partFile = File(dir, "$targetFilename.part")
            val finalFile = File(dir, targetFilename)
            try {
                var existingBytes = if (partFile.exists()) partFile.length() else 0L
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "TurboSwap/0.17.0")
                    if (existingBytes > 0L) {
                        setRequestProperty("Range", "bytes=$existingBytes-")
                    }
                }
                val code = conn.responseCode
                if (code == 416) {
                    partFile.delete()
                    existingBytes = 0L
                    conn.disconnect()
                    continue
                }
                if (code !in 200..299) {
                    conn.disconnect()
                    throw RuntimeException("HTTP $code from $urlStr")
                }

                val isPartial = (code == 206)
                if (!isPartial && existingBytes > 0L) {
                    partFile.delete()
                    existingBytes = 0L
                }

                val contentLen = conn.contentLengthLong
                val totalBytes = when {
                    isPartial && contentLen > 0L -> existingBytes + contentLen
                    contentLen > 0L -> contentLen
                    else -> spec.expectedSizeBytes
                }
                if (totalBytes > maxAllowedBytes) {
                    conn.disconnect()
                    throw RuntimeException("Remote file exceeds size cap ($totalBytes B)")
                }

                var downloaded = existingBytes
                var lastEmitNs = System.nanoTime()
                var lastBytes = downloaded
                val buf = ByteArray(64 * 1024)

                emitProgress(spec.id, "downloading", downloaded, totalBytes, 0L)

                conn.inputStream.use { input ->
                    RandomAccessFile(partFile, "rw").use { raf ->
                        if (isPartial) raf.seek(existingBytes) else raf.setLength(0L)
                        while (isActive) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            downloaded += n
                            if (downloaded > maxAllowedBytes) {
                                throw RuntimeException("Download exceeded safety size limit")
                            }
                            raf.write(buf, 0, n)
                            val nowNs = System.nanoTime()
                            val elapsedNs = nowNs - lastEmitNs
                            if (elapsedNs >= 220_000_000L) {
                                val speedBps = ((downloaded - lastBytes) * 1_000_000_000L) / elapsedNs.coerceAtLeast(1L)
                                emitProgress(spec.id, "downloading", downloaded, totalBytes, speedBps)
                                lastEmitNs = nowNs
                                lastBytes = downloaded
                            }
                        }
                    }
                }
                conn.disconnect()
                if (!isActive) throw CancellationException()

                if (partFile.length() < 250_000L) {
                    partFile.delete()
                    throw RuntimeException("Downloaded file too small (${partFile.length()} B)")
                }

                for (alias in spec.acceptedAliases) {
                    File(dir, alias).takeIf { it.exists() && it != finalFile }?.delete()
                }
                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                NeuralFaceEngine.onCatalogChanged(context)
                emitProgress(spec.id, "installed", finalFile.length(), finalFile.length(), 0L)
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw lastError ?: RuntimeException("Download failed")
    }

    fun deleteModel(context: Context, modelId: String): Boolean {
        cancelDownload(modelId)
        val spec = catalog.firstOrNull { it.id == modelId } ?: return false
        val dir = modelDir(context)
        var deleted = false
        for (alias in spec.acceptedAliases) {
            val f = File(dir, alias)
            if (f.exists() && f.delete()) deleted = true
            File(dir, "$alias.part").takeIf { it.exists() }?.delete()
        }
        NeuralFaceEngine.onCatalogChanged(context)
        emitProgress(modelId, "missing", 0L, spec.expectedSizeBytes)
        return deleted
    }

    fun importLocalModel(context: Context, uri: Uri, preferredSlotId: String?): Map<String, Any?> {
        var displayName = "imported_model.onnx"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) displayName = c.getString(idx) ?: displayName
            }
        }
        val lower = displayName.lowercase()
        val matchedSpec = if (!preferredSlotId.isNullOrBlank()) {
            catalog.firstOrNull { it.id == preferredSlotId }
        } else {
            catalog.firstOrNull { spec -> spec.acceptedAliases.any { it.equals(lower, ignoreCase = true) } }
                ?: catalog.firstOrNull { lower.contains(it.id.replace("_", "")) || lower.contains(it.id) }
        }
        if (matchedSpec == null) {
            return mapOf("ok" to false, "error" to "Unrecognized model filename: $displayName")
        }

        val dir = modelDir(context)
        val targetName = matchedSpec.acceptedAliases.firstOrNull { it.equals(lower, ignoreCase = true) }
            ?: matchedSpec.primaryFile
        val tmp = File(dir, "$targetName.import.tmp")
        val dst = File(dir, targetName)
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                    }
                }
            } ?: return mapOf("ok" to false, "error" to "Cannot read selected file")

            if (tmp.length() < 250_000L) {
                tmp.delete()
                return mapOf("ok" to false, "error" to "File too small to be a valid ONNX model")
            }

            for (alias in matchedSpec.acceptedAliases) {
                File(dir, alias).takeIf { it.exists() && it != dst }?.delete()
            }
            if (dst.exists()) dst.delete()
            if (!tmp.renameTo(dst)) {
                tmp.copyTo(dst, overwrite = true)
                tmp.delete()
            }
            NeuralFaceEngine.onCatalogChanged(context)
            emitProgress(matchedSpec.id, "installed", dst.length(), dst.length())
            return mapOf("ok" to true, "modelId" to matchedSpec.id, "fileName" to dst.name, "bytes" to dst.length())
        } catch (t: Throwable) {
            tmp.delete()
            return mapOf("ok" to false, "error" to (t.message ?: t.javaClass.simpleName))
        }
    }
}
