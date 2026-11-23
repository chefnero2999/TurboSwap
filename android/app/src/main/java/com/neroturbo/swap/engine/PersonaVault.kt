package com.neroturbo.swap.engine

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class FacePersona(
    val id: String,
    val name: String,
    val avatarPath: String,
    val sourceCount: Int,
    val createdAtMs: Long,
    val embedding512: FloatArray
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "name" to name,
        "avatarPath" to avatarPath,
        "sourceCount" to sourceCount,
        "createdAtMs" to createdAtMs
    )
}

object PersonaVault {
    private val lock = Any()

    private fun dir(context: Context): File =
        File(context.filesDir, "personas").apply { mkdirs() }

    private fun indexFile(context: Context): File =
        File(dir(context), "personas.json")

    fun listPersonas(context: Context): List<FacePersona> = synchronized(lock) {
        val f = indexFile(context)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            val out = mutableListOf<FacePersona>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val embArr = o.optJSONArray("emb") ?: continue
                if (embArr.length() != 512) continue
                val vec = FloatArray(512) { idx -> embArr.optDouble(idx, 0.0).toFloat() }
                out.add(
                    FacePersona(
                        id = o.optString("id"),
                        name = o.optString("name", "Persona"),
                        avatarPath = o.optString("avatarPath"),
                        sourceCount = o.optInt("sourceCount", 1),
                        createdAtMs = o.optLong("createdAtMs", 0L),
                        embedding512 = vec
                    )
                )
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun saveListLocked(context: Context, list: List<FacePersona>) {
        val arr = JSONArray()
        for (p in list) {
            val embJson = JSONArray()
            for (v in p.embedding512) embJson.put(v.toDouble())
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("avatarPath", p.avatarPath)
                    put("sourceCount", p.sourceCount)
                    put("createdAtMs", p.createdAtMs)
                    put("emb", embJson)
                }
            )
        }
        indexFile(context).writeText(arr.toString())
    }

    fun savePersona(
        context: Context,
        name: String,
        avatarBmp: Bitmap?,
        sourceCount: Int,
        embedding512: FloatArray
    ): FacePersona = synchronized(lock) {
        val id = "persona_${System.currentTimeMillis()}"
        val avatarFile = File(dir(context), "$id.jpg")
        if (avatarBmp != null && !avatarBmp.isRecycled) {
            val thumb = Bitmap.createScaledBitmap(avatarBmp, 160, 160, true)
            FileOutputStream(avatarFile).use { out ->
                thumb.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            if (thumb !== avatarBmp) thumb.recycle()
        }
        val item = FacePersona(
            id = id,
            name = name.ifBlank { "Persona" },
            avatarPath = if (avatarFile.exists()) avatarFile.absolutePath else "",
            sourceCount = sourceCount.coerceAtLeast(1),
            createdAtMs = System.currentTimeMillis(),
            embedding512 = embedding512.copyOf()
        )
        val cur = listPersonas(context).toMutableList()
        cur.add(0, item)
        saveListLocked(context, cur.take(24))
        item
    }

    fun getEmbedding(context: Context, id: String): FloatArray? = synchronized(lock) {
        listPersonas(context).firstOrNull { it.id == id }?.embedding512
    }

    fun deletePersona(context: Context, id: String): Boolean = synchronized(lock) {
        val cur = listPersonas(context).toMutableList()
        val idx = cur.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val rem = cur.removeAt(idx)
        if (rem.avatarPath.isNotEmpty()) {
            try { File(rem.avatarPath).delete() } catch (_: Throwable) {}
        }
        saveListLocked(context, cur)
        true
    }
}
