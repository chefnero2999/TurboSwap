package com.neroturbo.swap.v2

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.net.ssl.HttpsURLConnection

/** Independent, opt-in model installer. No photos or derived identity tensors are uploaded. */
internal object V2ModelManager {
    const val DEFAULT_BASE = ""
    private data class Spec(val name: String, val size: Long, val sha: String)
    private val specs = listOf(
        Spec("identity", 209143662L, "b4e1a537bbad9122689482109079ca76d2c39335d51969eba265958de8d32743"),
        Spec("predictor", 82880451L, "7a871f1adeff7077a0cf28dee25cdf64d5b58f4142fa9d4e78ebda3de56344c8"),
        Spec("dynamic_swap", 376021L, "26f5e8ca4ac00e2419c9409e394553e3cde5e1906e43e9b65e31f212ae0627ce")
    )
    private val total = specs.sumOf { it.size }
    @Volatile private var bytesDone = 0L
    @Volatile private var downloading = false

    private fun dir(context: Context) = File(context.filesDir, "v2_models")
    private fun file(context: Context, spec: Spec) = File(dir(context), "${spec.name}.onnx")
    fun snapshot(context: Context): Map<String, Any> = mapOf(
        "installed" to specs.all { file(context, it).let { f -> f.isFile && f.length() == it.size } },
        "downloading" to downloading, "bytes" to bytesDone, "total" to total, "defaultBase" to DEFAULT_BASE
    )
    private fun validUrl(url: URL): Boolean = url.protocol.equals("https", true) && !url.host.isNullOrEmpty() &&
        url.userInfo == null && url.ref == null

    internal fun connection(initial: URL): HttpsURLConnection {
        var current = initial
        repeat(6) { attempt ->
            require(validUrl(current)) { "V2 model URL must use HTTPS" }
            val conn = current.openConnection() as HttpsURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 30_000
            conn.readTimeout = 45_000
            conn.setRequestProperty("Accept-Encoding", "identity")
            val code = try { conn.responseCode } catch (e: Exception) { conn.disconnect(); throw e }
            if (code == 200) return conn
            if (code in listOf(301, 302, 303, 307, 308) && attempt < 5) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                require(!next.isNullOrBlank()) { "V2 download redirect missing" }
                current = URL(current, next)
            } else {
                conn.disconnect()
                error("V2 model download failed")
            }
        }
        error("Too many V2 model redirects")
    }
    private fun verify(existing: File, spec: Spec, check: () -> Unit): Boolean {
        if (!existing.isFile || existing.length() != spec.size) return false
        return try {
            existing.inputStream().use { input ->
                V2VerifiedCopy.copy(input, object : OutputStream() {
                    override fun write(b: Int) = Unit
                    override fun write(b: ByteArray, off: Int, len: Int) = Unit
                }, spec.size, spec.sha, check) { }
            }
            true
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { false }
    }

    suspend fun install(context: Context, base: String) = withContext(Dispatchers.IO) {
        check(!downloading) { "V2 download already running" }
        val clean = base.trim().trimEnd('/')
        val baseUrl = URL(clean)
        require(validUrl(baseUrl) && baseUrl.query == null) { "Enter an HTTPS model folder URL" }
        downloading = true
        bytesDone = 0L
        val job = currentCoroutineContext()
        try {
            val directory = dir(context)
            check(directory.isDirectory || directory.mkdirs()) { "Cannot create V2 model folder" }
            directory.listFiles()?.filter { it.name.startsWith("v2-download-") && it.name.endsWith(".partial") }?.forEach { it.delete() }
            var completed = 0L
            for (spec in specs) {
                job.ensureActive()
                val dest = file(context, spec)
                if (!verify(dest, spec) { job.ensureActive() }) {
                    val partial = File.createTempFile("v2-download-", ".partial", directory)
                    try {
                        val conn = connection(URL("$clean/${spec.name}.onnx"))
                        try {
                            if (conn.contentLengthLong >= 0) check(conn.contentLengthLong == spec.size) { "Unexpected V2 model size" }
                            conn.inputStream.use { input ->
                                partial.outputStream().use { output ->
                                    V2VerifiedCopy.copy(input, output, spec.size, spec.sha,
                                        { job.ensureActive() }, { n -> bytesDone = completed + n })
                                }
                            }
                        } finally { conn.disconnect() }
                        job.ensureActive()
                        Files.move(partial.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                    } finally { partial.delete() }
                }
                completed += spec.size
                bytesDone = completed
            }
        } finally { downloading = false }
    }


    private fun archiveEntries() = specs.map { V2ArchiveEntry("${it.name}.onnx", it.size, it.sha) }


    suspend fun importArchive(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        check(!downloading)
        downloading = true
        bytesDone = 0
        val job = currentCoroutineContext()
        try {
            checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                V2ModelArchive.install(input, dir(context), archiveEntries(), { job.ensureActive() }) { bytesDone = it }
            }
        } finally { downloading = false }
    }

    suspend fun exportArchive(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        check(!downloading)
        val job = currentCoroutineContext()
        verifiedPaths(context)
        checkNotNull(context.contentResolver.openOutputStream(uri, "w")).use { output ->
            V2ModelArchive.export(output, archiveEntries(), dir(context)) { job.ensureActive() }
        }
    }

    /**
     * Writes a verified snapshot the user can keep outside the app.
     *
     * This exists because uninstalling the app deletes `filesDir`, and the models are the most
     * expensive thing to lose — they are a download, not something derivable. The snapshot is
     * the same archive `exportArchive` produces, verified against the on-disk hashes first, so
     * a corrupt install cannot be snapshotted and later restored as if it were good.
     *
     * Written to external storage under the app's own directory. `getExternalFilesDir` is
     * removed on uninstall too, so this is explicitly a *copy the user takes*, not a backup
     * the app promises to keep. The returned path is what the UI tells them to save.
     */
    suspend fun writeSnapshot(context: Context): File = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        verifiedPaths(context)   // throws if anything is missing or damaged
        val dir = context.getExternalFilesDir("snapshots") ?: context.cacheDir
        check(dir.isDirectory || dir.mkdirs()) { "Could not create the snapshot folder" }
        val out = File(dir, "TurboSwap-V2-models-${System.currentTimeMillis()}.zip")
        FileOutputStream(out).use { stream ->
            V2ModelArchive.export(stream, archiveEntries(), dir(context)) { job.ensureActive() }
        }
        out
    }

    suspend fun verifiedPaths(context: Context): List<String> = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        specs.map { spec ->
            val model = file(context, spec)
            check(verify(model, spec) { job.ensureActive() }) { "V2 models are missing or damaged; download again" }
            model.absolutePath
        }
    }

    fun delete(context: Context) {
        check(!downloading) { "V2 download is in progress" }
        specs.forEach { file(context, it).delete() }
        dir(context).listFiles()?.filter { it.name.startsWith("v2-download-") && it.name.endsWith(".partial") }?.forEach { it.delete() }
        bytesDone = 0L
    }
}
