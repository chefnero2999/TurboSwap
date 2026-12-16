package com.neroturbo.swap.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.AtomicFile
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
    val tags: String = "",
    val metaJson: String = "{}"
) {
    private fun jsonObjToMap(obj: JSONObject): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        val it = obj.keys()
        while (it.hasNext()) {
            val k = it.next()
            val v = obj.opt(k)
            out[k] = when (v) {
                is JSONObject -> jsonObjToMap(v)
                is JSONArray -> List(v.length()) { i ->
                    val el = v.opt(i)
                    // Only a JSONObject needs converting. A JSONObject.NULL sentinel from
                    // opt(i) is not a real value, but it is also not `null` by reference, so
                    // the old `== JSONObject.NULL` check was the only thing catching it.
                    when {
                        el is JSONObject -> jsonObjToMap(el)
                        el == JSONObject.NULL -> null
                        else -> el
                    }
                }
                JSONObject.NULL, null -> null
                else -> v
            }
        }
        return out
    }

    fun parsedMeta(): Map<String, Any?> {
        if (metaJson.isBlank() || metaJson == "{}") return emptyMap()
        return try {
            jsonObjToMap(JSONObject(metaJson))
        } catch (_: Throwable) {
            emptyMap()
        }
    }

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
        "tags" to tags,
        "meta" to parsedMeta()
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
        put("metaJson", metaJson)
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
            tags = o.optString("tags", ""),
            metaJson = o.optString("metaJson", "{}").ifBlank { "{}" }
        )
    }
}

object VaultManager {
    private val lock = Any()
    /**
     * Item cap for the App Gallery.
     *
     * Was 120. The index is one JSON file read on every open, so the cap keeps that read
     * bounded; 500 is still a few hundred KB and was raised on request. If this ever needs
     * to go, the index has to become paged first — raising the number is not the same as
     * removing the reason for the number.
     */
    private const val MAX_ITEMS = 500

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
        folder: String = "Default",
        metaJson: String = "{}"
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
            folder = folder,
            metaJson = metaJson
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
        folder: String = "Default",
        metaJson: String = "{}"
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
            folder = folder,
            metaJson = metaJson
        )
        val list = loadListLocked(context)
        list.add(0, item)
        trimOverflowLocked(list)
        saveListLocked(context, list)
        item
    }

    /** Best effort only: a thumbnail failure must never prevent saving the video. */
    private fun createV2Thumbnail(video: File, dir: File, id: String, width: Int, height: Int): String {
        val finalFile = File(dir, "${id}_thumb.jpg")
        var temp: File? = null
        var retriever: MediaMetadataRetriever? = null
        var bitmap: Bitmap? = null
        try {
            val scale = minOf(1.0, 512.0 / maxOf(width, height))
            val tw = (width * scale).toInt().coerceAtLeast(1)
            val th = (height * scale).toInt().coerceAtLeast(1)
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(video.absolutePath)
            val frame = retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, tw, th)
                ?: return ""
            bitmap = frame
            temp = File.createTempFile("v2-thumb-", ".tmp", dir)
            FileOutputStream(temp).use { out ->
                check(frame.compress(Bitmap.CompressFormat.JPEG, 86, out))
                out.fd.sync()
            }
            if (!temp.renameTo(finalFile)) return ""
            return finalFile.absolutePath
        } catch (_: Exception) {
            return ""
        } catch (_: OutOfMemoryError) {
            return ""
        } finally {
            temp?.delete()
            bitmap?.recycle()
            try { retriever?.release() } catch (_: Exception) { }
        }
    }

    /**
     * V2-only non-destructive insertion. Preserves every existing index entry, including entries
     * whose media is currently missing; never invokes the legacy overflow deletion policy.
     * A failed commit may leave an unindexed private file rather than risking user data.
     */
    fun saveV2VideoWithoutEviction(
        context: Context, sourceMp4: File, width: Int, height: Int, frames: Int, durationMs: Long,
        metaJson: String = "{}", partial: Boolean = false
    ): VaultItem = synchronized(lock) {
        require(sourceMp4.isFile && sourceMp4.length() >= 512L) { "Invalid V2 video" }
        require(width > 0 && height > 0 && frames > 0 && durationMs >= 0) { "Invalid V2 video metadata" }
        val dir = vaultDir(context)
        val index = AtomicFile(indexFile(context))
        // Strict read: do not silently replace an unreadable or corrupt existing gallery.
        val entries = if (index.baseFile.exists() || File(index.baseFile.path + ".bak").exists()) {
            JSONArray(index.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() })
        } else JSONArray()
        check(entries.length() < MAX_ITEMS) { "App Gallery is full" }
        // Validate entries before adding anything; leave the original index untouched on error.
        for (i in 0 until entries.length()) entries.getJSONObject(i)
        val id = "v2vid_${java.util.UUID.randomUUID()}"
        val dest = File(dir, "$id.mp4")
        val temp = File.createTempFile("v2-save-", ".tmp", dir)
        var moved = false
        val copyStartedMs = android.os.SystemClock.elapsedRealtime()
        try {
            sourceMp4.inputStream().use { input ->
                FileOutputStream(temp).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            check(temp.length() == sourceMp4.length()) { "Incomplete V2 video copy" }
            check(temp.renameTo(dest)) { "Could not finalize private video" }
            moved = true
            val thumbnail = createV2Thumbnail(dest, dir, id, width, height)
            val reportMetadata = JSONObject(metaJson)
            reportMetadata.optJSONObject("v2Report")?.put("Gallery file copy (ms)", android.os.SystemClock.elapsedRealtime() - copyStartedMs)
            val item = VaultItem(
                id = id, type = "video", status = if (partial) "partial" else "completed", createdAtMs = System.currentTimeMillis(),
                filePath = dest.absolutePath, thumbPath = thumbnail, origPath = "", title = if (partial) "V2 video (partial)" else "V2 video",
                subtitle = "$frames frames · V2${if (partial) " · partial" else ""}", width = width, height = height,
                frames = frames, durationMs = durationMs, sizeBytes = dest.length(),
                metaJson = reportMetadata.toString()
            )
            val updated = JSONArray().put(item.toJson())
            for (i in 0 until entries.length()) updated.put(entries.getJSONObject(i))
            val stream = index.startWrite()
            try {
                stream.write(updated.toString().toByteArray(Charsets.UTF_8))
                index.finishWrite(stream)
            } catch (t: Throwable) {
                index.failWrite(stream)
                throw t
            }
            item
        } finally {
            temp.delete()
            // Once moved, keep the private file even on an uncertain index-write failure.
            // Removing it could destroy an item if the commit completed before an exception.
            if (!moved) dest.delete()
        }
    }

    /** Fill missing V2 thumbnails without rebuilding, pruning, or deleting gallery entries. */
    fun backfillV2Thumbnails(context: Context): Int = synchronized(lock) {
        val dir = vaultDir(context)
        val index = AtomicFile(indexFile(context))
        if (!index.baseFile.exists() && !File(index.baseFile.path + ".bak").exists()) return@synchronized 0
        try {
            // Read the original JSON, rather than loadListLocked: it discards missing files.
            val entries = JSONArray(index.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() })
            for (i in 0 until entries.length()) entries.getJSONObject(i)
            var changed = 0
            val safeId = Regex("v2vid_[0-9a-fA-F-]{36}")
            for (i in 0 until entries.length()) {
                val entry = entries.getJSONObject(i)
                val id = entry.optString("id")
                if (!safeId.matches(id) || entry.optString("type") != "video") continue
                val oldThumb = entry.optString("thumbPath")
                if (oldThumb.isNotBlank() && File(oldThumb).isFile) continue
                val video = File(entry.optString("filePath"))
                if (!video.isFile || video.canonicalFile != File(dir, "$id.mp4").canonicalFile) continue
                val width = entry.optInt("width")
                val height = entry.optInt("height")
                if (width <= 0 || height <= 0) continue
                val thumb = createV2Thumbnail(video, dir, id, width, height)
                if (thumb.isNotEmpty()) { entry.put("thumbPath", thumb); changed++ }
            }
            if (changed > 0) {
                val stream = index.startWrite()
                try {
                    stream.write(entries.toString().toByteArray(Charsets.UTF_8))
                    index.finishWrite(stream)
                } catch (t: Throwable) {
                    index.failWrite(stream)
                    throw t
                }
            }
            changed
        } catch (_: Exception) { 0 }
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

        val format = VaultExportFormat.forItem(item.type, src.name)
        val name = "TurboSwap_${System.currentTimeMillis()}.${format.extension}"
        val relPath = (if (format.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/TurboSwap"
        val collection = if (format.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, format.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = try { resolver.insert(collection, values) } catch (_: Throwable) { null }
            ?: return mapOf("ok" to false, "error" to "Could not create device Gallery item")
        return try {
            checkNotNull(resolver.openOutputStream(uri)) { "Could not open Gallery output" }.use { out ->
                src.inputStream().use { inp -> inp.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            check(resolver.update(uri, values, null, null) > 0) { "Could not finalize Gallery export" }
            mapOf("ok" to true, "filename" to name)
        } catch (_: Throwable) {
            val removed = try { resolver.delete(uri, null, null) > 0 } catch (_: Throwable) { false }
            mapOf("ok" to false, "error" to if (removed) "Export failed" else "Export failed; a partial device Gallery item may remain")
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
