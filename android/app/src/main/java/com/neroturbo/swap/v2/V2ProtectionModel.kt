package com.neroturbo.swap.v2

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL

/** Optional research artifact. User-initiated download or import; weights are not bundled. */
internal object V2ProtectionModel {
    class InvalidModel : IllegalStateException("Foreground model verification failed")
    private const val BYTES = 70_327_737L
    // Specific CountFloyd xseg.onnx previously used by host research, NOT FaceFusion xseg_1.
    private const val SHA = "0b57328efcb839d85973164b617ceee9dfe6cfcb2c82e8a033bba9f4f09b27e5"
    private fun dir(context: Context) = File(context.filesDir, "v2_protection_model")
    private fun file(context: Context) = File(dir(context), "xseg.onnx")
    /** Existence indicator only. Size/hash verification occurs before rendering. */
    fun present(context: Context): Boolean = file(context).isFile
    fun delete(context: Context): Boolean = file(context).let { !it.exists() || it.delete() }

    suspend fun import(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val job = currentCoroutineContext()
        V2ProtectionStore.import(dir(context), { checkNotNull(context.contentResolver.openInputStream(uri)) }, BYTES, SHA) { job.ensureActive() }
    }

    /** Explicit user-requested download. Exact bytes/hash are verified before atomic replacement. */
    suspend fun download(context: Context) = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        val url = URL("https://huggingface.co/CountFloyd/deepfake/resolve/ee7d0fe0c284700192ff11e14ecdab5b40185204/xseg.onnx")
        val conn = V2ModelManager.connection(url)
        try {
            if (conn.contentLengthLong >= 0) check(conn.contentLengthLong == BYTES) { "Unexpected foreground model size" }
            V2ProtectionStore.import(dir(context), { conn.inputStream }, BYTES, SHA) { job.ensureActive() }
        } finally { conn.disconnect() }
    }

    suspend fun verifiedPath(context: Context): String = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        val model = file(context)
        try { V2ProtectionStore.verify(model, BYTES, SHA) { job.ensureActive() } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { throw InvalidModel() }
        model.absolutePath
    }
}
