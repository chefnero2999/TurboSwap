package com.neroturbo.swap.v2

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.UUID

/** Explicit gallery export only; incomplete MediaStore rows remain pending and are removed on failure. */
internal object V2PhotoExport {
    suspend fun save(context: Context, lease: V2ResultStore.Lease, isCurrent: (Long) -> Boolean): Uri {
        // Hold the lease across dispatcher cancellation, including a failure to start the IO block.
        return try {
            withContext(Dispatchers.IO) {
                val result = lease.result
                currentCoroutineContext().ensureActive()
                check(isCurrent(result.version)) { "Selection changed" }
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "V2-Swap-${UUID.randomUUID()}.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/TurboSwap")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("Cannot create image")
                var published = false
                try {
                    val bitmap = Bitmap.createBitmap(result.pixels, result.width, result.height, Bitmap.Config.ARGB_8888)
                    try {
                        val stream = resolver.openOutputStream(uri, "w") ?: error("Cannot open image")
                        stream.use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Image encoding failed" } }
                    } finally { bitmap.recycle() }
                    currentCoroutineContext().ensureActive()
                    check(isCurrent(result.version)) { "Selection changed" }
                    val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    check(resolver.update(uri, ready, null, null) == 1) { "Could not publish image" }
                    published = true
                    uri
                } finally {
                    if (!published) try { resolver.delete(uri, null, null) } catch (_: Exception) { }
                }
            }
        } finally { lease.close() }
    }
}
