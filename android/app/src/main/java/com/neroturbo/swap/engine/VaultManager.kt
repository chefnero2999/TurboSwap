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
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class VaultItem(
    val id: String,
    val type: String,        // "photo" | "video" | "gif"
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
    val sizeBytes: Long,
    val folder: String = "Default",
    val favorite: Boolean = false,
    val trashed: Boolean = false,
    val tags: String = ""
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
        "sizeBytes" to sizeBytes,
        "folder" to folder,
        "favorite" to favorite,
        "trashed" to trashed,
        "tags" to tags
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
        put("folder", folder)
        put("favorite", favorite)
        put("trashed", trashed)
        put("tags", tags)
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
            sizeBytes = o.optLong("sizeBytes"),
            folder = o.optString("folder", "Default").ifBlank { "Default" },
            favorite = o.optBoolean("favorite", false),
            trashed = o.optBoolean("trashed", false),
            tags = o.optString("tags", "")
        )
    }
}

object VaultManager {
    private val lock = Any()
    private const val MAX_ITEMS = 120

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
        subtitle: String,
        folder: String = "Default"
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
            sizeBytes = outFile.length(),
            folder = folder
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
        durationMs: Long,
        type: String = "video",
        folder: String = "Default"
    ): VaultItem? = synchronized(lock) {
        if (!sourceMp4.exists() || sourceMp4.length() < 512L) return null
        val dir = vaultDir(context)
        val id = "${if (type == "gif") "gif" else "vid"}_${System.currentTimeMillis()}_${(100..999).random()}"
        val ext = if (type == "gif") "gif" else "mp4"
        val dest = File(dir, "$id.$ext")
        sourceMp4.copyTo(dest, overwrite = true)

        val thumbFile = File(dir, "${id}_thumb.jpg")
        if (thumbBmp != null && !thumbBmp.isRecycled) {
            FileOutputStream(thumbFile).use { out ->
                thumbBmp.compress(Bitmap.CompressFormat.JPEG, 86, out)
            }
        }

        val item = VaultItem(
            id = id,
            type = type,
            status = status,
            createdAtMs = System.currentTimeMillis(),
            filePath = dest.absolutePath,
            thumbPath = if (thumbFile.exists()) thumbFile.absolutePath else (if (type == "gif") dest.absolutePath else ""),
            origPath = "",
            title = title,
            subtitle = subtitle,
            width = width,
            height = height,
            frames = frames,
            durationMs = durationMs,
            sizeBytes = dest.length(),
            folder = folder
        )
        val list = loadListLocked(context)
        list.add(0, item)
        trimOverflowLocked(list)
        saveListLocked(context, list)
        item
    }

    fun registerRestoredItem(context: Context, item: VaultItem) = synchronized(lock) {
        val list = loadListLocked(context)
        if (list.none { it.id == item.id }) {
            list.add(0, item)
            saveListLocked(context, list)
        }
    }

    private fun trimOverflowLocked(list: MutableList<VaultItem>) {
        while (list.size > MAX_ITEMS) {
            val dropped = list.removeAt(list.lastIndex)
            try { File(dropped.filePath).delete() } catch (_: Throwable) {}
            if (dropped.thumbPath.isNotEmpty()) try { File(dropped.thumbPath).delete() } catch (_: Throwable) {}
            if (dropped.origPath.isNotEmpty()) try { File(dropped.origPath).delete() } catch (_: Throwable) {}
        }
    }

    fun listRawItems(context: Context): List<VaultItem> = synchronized(lock) {
        loadListLocked(context)
    }

    fun listItems(context: Context): List<Map<String, Any?>> = synchronized(lock) {
        loadListLocked(context).map { it.toMap() }
    }

    fun setFavorite(context: Context, id: String, fav: Boolean): Boolean = synchronized(lock) {
        val list = loadListLocked(context)
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return false
        list[idx] = list[idx].copy(favorite = fav)
        saveListLocked(context, list)
        true
    }

    fun moveToFolder(context: Context, id: String, folder: String): Boolean = synchronized(lock) {
        val list = loadListLocked(context)
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return false
        list[idx] = list[idx].copy(folder = folder.ifBlank { "Default" })
        saveListLocked(context, list)
        true
    }

    fun renameAndTag(context: Context, id: String, title: String?, tags: String?): Boolean = synchronized(lock) {
        val list = loadListLocked(context)
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val cur = list[idx]
        list[idx] = cur.copy(
            title = title?.takeIf { it.isNotBlank() } ?: cur.title,
            tags = tags ?: cur.tags
        )
        saveListLocked(context, list)
        true
    }

    fun setTrashed(context: Context, id: String, trashed: Boolean): Boolean = synchronized(lock) {
        val list = loadListLocked(context)
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return false
        list[idx] = list[idx].copy(trashed = trashed)
        saveListLocked(context, list)
        true
    }

    fun emptyTrash(context: Context): Int = synchronized(lock) {
        val list = loadListLocked(context)
        val trashItems = list.filter { it.trashed }
        trashItems.forEach { item ->
            try { File(item.filePath).delete() } catch (_: Throwable) {}
            if (item.thumbPath.isNotEmpty()) try { File(item.thumbPath).delete() } catch (_: Throwable) {}
            if (item.origPath.isNotEmpty()) try { File(item.origPath).delete() } catch (_: Throwable) {}
        }
        val keep = list.filter { !it.trashed }
        saveListLocked(context, keep)
        trashItems.size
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
        val isGif = item.type == "gif"
        val ext = when {
            isVideo -> "mp4"
            isGif -> "gif"
            else -> "jpg"
        }
        val mime = when {
            isVideo -> "video/mp4"
            isGif -> "image/gif"
            else -> "image/jpeg"
        }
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

    fun exportZipArchive(context: Context, ids: List<String>, outZip: File): Int {
        val list = loadListLocked(context)
        val targets = if (ids.isEmpty()) list.filter { !it.trashed } else list.filter { it.id in ids }
        if (targets.isEmpty()) return 0
        var count = 0
        try {
            outZip.parentFile?.mkdirs()
            ZipOutputStream(FileOutputStream(outZip)).use { zos ->
                val seen = HashSet<String>()
                for (item in targets) {
                    val f = File(item.filePath)
                    if (!f.exists()) continue
                    var entryName = f.name
                    if (!seen.add(entryName)) entryName = "${item.id}_${f.name}"
                    zos.putNextEntry(ZipEntry(entryName))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                    count++
                }
            }
        } catch (_: Throwable) {
            return 0
        }
        return count
    }
}
