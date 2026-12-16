package com.neroturbo.swap.v2

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** Optional in-memory input-frame preview. This is not a preview of the rendered output. */
internal object V2VideoPreview {
    suspend fun frame(context: Context, uri: Uri, info: V2VideoInfo, timeUs: Long): ByteArray? = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        require(timeUs >= 0L && (info.durationUs <= 0L || timeUs <= info.durationUs))
        val rotated = info.rotation == 90 || info.rotation == 270
        val width = if (rotated) info.height else info.width
        val height = if (rotated) info.width else info.height
        val scale = minOf(1.0, 480.0 / maxOf(width, height))
        val destWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val destHeight = (height * scale).roundToInt().coerceAtLeast(1)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val bitmap = retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, destWidth, destHeight)
                ?: return@withContext null
            try {
                ByteArrayOutputStream().use { out ->
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 75, out)) { "Preview unavailable" }
                    out.toByteArray()
                }
            } finally { bitmap.recycle() }
        } finally { retriever.release() }
    }
}
