package com.neroturbo.swap.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class VaultItem(
    val id: String,
    val type: String,        // "photo" | "video"
    val status: String,      // "completed" | "partial"
    val createdAtMs: Long,
    val filePath: String,
    val thumbPath: String,
    val origPath: String,    // optional target preview for photo split-compare
    val title: String,
    val subtitle: String,
    val width: Int,
    val height: Int,
    val frames: Int,
    val durationMs: Long,
    val sizeBytes: Long
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "type" to type,
        "status" to status,
        "createdAtMs" to createdAtMs,
        "filePath" to filePath,
        "thumbPath" to thumbPath,
        "origPath" to origPath,
        "title" to title,
        "subtitle" to subtitle,
        "width" to width,
        "height" to height,
        "frames" to frames,
        "durationMs" to durationMs,
        "sizeBytes" to sizeBytes
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type)
        put("status", status)
        put("createdAtMs", createdAtMs)
        put("filePath", filePath)
        put("thumbPath", thumbPath)
        put("origPath", origPath)
        put("title", title)
        put("subtitle", subtitle)
        put("width", width)
        put("height", height)
        put("frames", frames)
        put("durationMs", durationMs)
        put("sizeBytes", sizeBytes)
    }

    companion object {
        fun fromJson(o: JSONObject): VaultItem = VaultItem(
            id = o.optString("id"),
            type = o.optString("type", "photo"),
            status = o.optString("status", "completed"),
            createdAtMs = o.optLong("createdAtMs", 0L),
            filePath = o.optString("filePath"),
            thumbPath = o.optString("thumbPath"),
            origPath = o.optString("origPath"),
            title = o.optString("title"),
            subtitle = o.optString("subtitle"),
            width = o.optInt("width"),
            height = o.optInt("height"),
            frames = o.optInt("frames"),
            durationMs = o.optLong("durationMs"),
            sizeBytes = o.optLong("sizeBytes")
        )
    }
}

object VaultManager {
    private val lock = Any()
    private const val MAX_ITEMS = 80

    private fun vaultDir(context: Context): File =
        File(context.filesDir, "vault").apply { mkdirs() }

    private fun indexFile(context: Context): File =
        File(vaultDir(context), "vault.json")

    private fun loadListLocked(context: Context): MutableList<VaultItem> {
        val f = indexFile(context)
        if (!f.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(f.readText())
            val out = mutableListOf<VaultItem>()
            for (i in 0 until arr.length()) {
                val item = VaultItem.fromJson(arr.getJSONObject(i))
                if (File(item.filePath).exists()) {
                    out.add(item)
                }
            }
            out
        } catch (_: Throwable) {
            mutableListOf()
        }
    }

    private fun saveListLocked(context: Context, items: List<VaultItem>) {
        val arr = JSONArray()
        items.take(MAX_ITEMS).forEach { arr.put(it.toJson()) }
        indexFile(context).writeText(arr.toString())
    }

    fun savePhotoToVault(
        context: Context,
        resultBmp: Bitmap,
        origPreviewFile: String?,
        title: String,
        subtitle: String
    ): VaultItem = synchronized(lock) {
        val dir = vaultDir(context)
        val id = "photo_${System.currentTimeMillis()}_${(100..999).random()}"
        val outFile = File(dir, "$id.jpg")
        FileOutputStream(outFile).use { out ->
            resultBmp.compress(Bitmap.CompressFormat.JPEG, 94, out)
        }
        var origCopyPath = ""
        if (!origPreviewFile.isNullOrBlank()) {
            val srcOrig = File(origPreviewFile)
            if (srcOrig.exists()) {
                val origDest = File(dir, "${id}_orig.jpg")
                try {
                    srcOrig.copyTo(origDest, overwrite = true)
                    origCopyPath = origDest.absolutePath
                } catch (_: Throwable) {}
            }
        }
        val item = VaultItem(
            id = id,
            type = "photo",
            status = "completed",
            createdAtMs = System.currentTimeMillis(),
            filePath = outFile.absolutePath,
            thumbPath = outFile.absolutePath,
            origPath = origCopyPath,
            title = title,
            subtitle = subtitle,
            width = resultBmp.width,
            height = resultBmp.height,
            frames = 1,
            durationMs = 0L,
            sizeBytes = outFile.length()
        )
        val list = loadListLocked(context)
        list.add(0, item)
        trimOverflowLocked(list)
        saveListLocked(context, list)
        item
    }

    fun saveVideoToVault(
        context: Context,
        sourceMp4: File,
        thumbBmp: Bitmap?,
        status: String, // "completed" | "partial"
        title: String,
        subtitle: String,
        width: Int,
        height: Int,
        frames: Int,
        durationMs: Long
    ): VaultItem? = synchronized(lock) {
        if (!sourceMp4.exists() || sourceMp4.length() < 1024L) return null
        val dir = vaultDir(context)
        val id = "vid_${System.currentTimeMillis()}_${(100..999).random()}"
        val destMp4 = File(dir, "$id.mp4")
        sourceMp4.copyTo(destMp4, overwrite = true)

        val thumbFile = File(dir, "${id}_thumb.jpg")
        if (thumbBmp != null && !thumbBmp.isRecycled) {
            FileOutputStream(thumbFile).use { out ->
                thumbBmp.compress(Bitmap.CompressFormat.JPEG, 86, out)
            }
        }

        val item = VaultItem(
            id = id,
            type = "video",
            status = status,
            createdAtMs = System.currentTimeMillis(),
            filePath = destMp4.absolutePath,
            thumbPath = if (thumbFile.exists()) thumbFile.absolutePath else "",
            origPath = "",
            title = title,
            subtitle = subtitle,
            width = width,
            height = height,
            frames = frames,
            durationMs = durationMs,
            sizeBytes = destMp4.length()
        )
        val list = loadListLocked(context)
        list.add(0, item)
        trimOverflowLocked(list)
        saveListLocked(context, list)
        item
    }

    private fun trimOverflowLocked(list: MutableList<VaultItem>) {
        while (list.size > MAX_ITEMS) {
            val dropped = list.removeAt(list.lastIndex)
            try { File(dropped.filePath).delete() } catch (_: Throwable) {}
            if (dropped.thumbPath.isNotEmpty()) try { File(dropped.thumbPath).delete() } catch (_: Throwable) {}
            if (dropped.origPath.isNotEmpty()) try { File(dropped.origPath).delete() } catch (_: Throwable) {}
        }
    }

    fun listItems(context: Context): List<Map<String, Any?>> = synchronized(lock) {
        loadListLocked(context).map { it.toMap() }
    }

    fun totalBytes(context: Context): Long = synchronized(lock) {
        vaultDir(context).listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
    }

    fun deleteItem(context: Context, id: String): Boolean = synchronized(lock) {
        val list = loadListLocked(context)
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val item = list.removeAt(idx)
        try { File(item.filePath).delete() } catch (_: Throwable) {}
        if (item.thumbPath.isNotEmpty()) try { File(item.thumbPath).delete() } catch (_: Throwable) {}
        if (item.origPath.isNotEmpty()) try { File(item.origPath).delete() } catch (_: Throwable) {}
        saveListLocked(context, list)
        true
    }

    fun clearAll(context: Context): Long = synchronized(lock) {
        val freed = totalBytes(context)
        vaultDir(context).listFiles()?.forEach { it.delete() }
        saveListLocked(context, emptyList())
        freed
    }

    fun getItem(context: Context, id: String): VaultItem? = synchronized(lock) {
        loadListLocked(context).firstOrNull { it.id == id }
    }

    fun getShareUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    fun exportToAndroidGallery(context: Context, id: String): Map<String, Any?> {
        val item = getItem(context, id) ?: return mapOf("ok" to false, "error" to "Item not found")
        val src = File(item.filePath)
        if (!src.exists()) return mapOf("ok" to false, "error" to "File missing")

        val isVideo = item.type == "video"
        val ext = if (isVideo) "mp4" else "jpg"
        val mime = if (isVideo) "video/mp4" else "image/jpeg"
        val name = "TurboSwap_${System.currentTimeMillis()}.$ext"
        val relPath = (if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/TurboSwap"
        val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values)
            ?: return mapOf("ok" to false, "error" to "MediaStore insert failed")
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { inp -> inp.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            mapOf("ok" to true, "filename" to name)
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            mapOf("ok" to false, "error" to (t.message ?: "Export failed"))
        }
    }
}
