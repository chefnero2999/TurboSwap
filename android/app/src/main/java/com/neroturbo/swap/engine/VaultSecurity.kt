package com.neroturbo.swap.engine

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object VaultSecurity {

    /**
     * PIN hashing.
     *
     * Format: `pbkdf2$<iterations>$<salt-hex>$<hash-hex>`. The old format was a bare hex
     * SHA-256 of a fixed salt, which meant every 4-digit PIN could be reversed in 0.01 s from
     * the settings file — the salt was a constant, so the whole 10,000-entry space was a
     * lookup table waiting to be computed.
     *
     * [isLegacy] detects the old format so a stored PIN can be verified once and rehashed,
     * rather than silently locking the owner out.
     */
    private const val PIN_ITERATIONS = 32_000
    private const val PIN_SCHEME = "pbkdf2"

    fun isLegacy(storedHash: String): Boolean =
        storedHash.isNotBlank() && !storedHash.startsWith("$PIN_SCHEME$")

    private fun legacyHash(pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("turboswap_salt:$pin".toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun hashPin(pin: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return hashPinWithSalt(pin, salt, PIN_ITERATIONS)
    }

    private fun hashPinWithSalt(pin: String, salt: ByteArray, iterations: Int): String {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val hex = key.joinToString("") { "%02x".format(it) }
        return "$PIN_SCHEME\$$iterations\$${salt.joinToString("") { b -> "%02x".format(b) }}\$$hex"
    }

    /** Length-constant compare so a wrong PIN cannot be narrowed by timing. */
    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }

    fun verifyPin(pin: String, storedHash: String): Boolean {
        // No stored hash means no PIN was ever set. That is "the caller decides there is
        // nothing to unlock", never "this PIN is correct" — returning true here would make an
        // empty field a master key on any screen that forgot to check vaultPinSet first.
        if (storedHash.isBlank() || pin.isEmpty()) return false
        // Legacy: verify against the old scheme so an existing PIN keeps working. The caller
        // rehashes on success (see MainActivity verifyVaultPin).
        if (isLegacy(storedHash)) return constantTimeEquals(legacyHash(pin), storedHash)
        val parts = storedHash.split("$")
        if (parts.size != 4 || parts[0] != PIN_SCHEME) return false
        val iterations = parts[1].toIntOrNull() ?: return false
        val salt = parts[2].chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }.toByteArray()
        if (salt.isEmpty()) return false
        return constantTimeEquals(hashPinWithSalt(pin, salt, iterations), storedHash)
    }

    /**
     * G36: Multi-page PDF Lookbook generator using native Android PdfDocument (zero external libraries).
     */
    fun exportPdfLookbook(items: List<VaultItem>, outPdf: File): Boolean {
        val photos = items.filter { it.type == "photo" && File(it.filePath).exists() }
        if (photos.isEmpty()) return false
        return try {
            val doc = PdfDocument()
            val pageW = 595
            val pageH = 842
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(18, 22, 32)
                textSize = 18f
                isFakeBoldText = true
            }
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(90, 98, 114)
                textSize = 11f
            }
            val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG)

            photos.chunked(2).forEachIndexed { pageIdx, pair ->
                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageIdx + 1).create()
                val page = doc.startPage(pageInfo)
                val c = page.canvas
                c.drawColor(Color.WHITE)
                c.drawText("TurboSwap Lookbook · Page ${pageIdx + 1}", 36f, 42f, titlePaint)
                pair.forEachIndexed { slot, item ->
                    val yTop = if (slot == 0) 68 else 448
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    val bmp = BitmapFactory.decodeFile(item.filePath, opts)
                    if (bmp != null) {
                        val maxW = pageW - 72
                        val maxH = 320
                        val scale = minOf(maxW.toFloat() / bmp.width, maxH.toFloat() / bmp.height)
                        val dw = (bmp.width * scale).toInt()
                        val dh = (bmp.height * scale).toInt()
                        val dx = (pageW - dw) / 2
                        c.drawBitmap(bmp, null, Rect(dx, yTop, dx + dw, yTop + dh), imgPaint)
                        bmp.recycle()
                    }
                    c.drawText("${item.title} · ${item.subtitle}", 36f, (yTop + 340).toFloat(), subPaint)
                }
                doc.finishPage(page)
            }
            FileOutputStream(outPdf).use { doc.writeTo(it) }
            doc.close()
            outPdf.exists() && outPdf.length() > 200
        } catch (_: Throwable) {
            false
        }
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, 32000, 256)
        val keyBytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }

    /**
     * G37: AES-256-GCM encrypted `.tsvault` archive backup.
     */
    fun exportEncryptedVault(items: List<VaultItem>, passphrase: String, outFile: File): Boolean {
        if (passphrase.length < 4 || items.isEmpty()) return false
        return try {
            val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val key = deriveAesKey(passphrase, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))

            BufferedOutputStream(FileOutputStream(outFile)).use { fos ->
                fos.write("TSV1".toByteArray())
                fos.write(salt)
                fos.write(iv)
                CipherOutputStream(fos, cipher).use { cos ->
                    ZipOutputStream(cos).use { zos ->
                        val manifest = JSONArray()
                        items.forEach { manifest.put(it.toJson()) }
                        zos.putNextEntry(ZipEntry("manifest.json"))
                        zos.write(manifest.toString().toByteArray())
                        zos.closeEntry()

                        val buf = ByteArray(16384)
                        items.forEach { item ->
                            val f = File(item.filePath)
                            if (f.exists()) {
                                zos.putNextEntry(ZipEntry("files/${f.name}"))
                                FileInputStream(f).use { fis ->
                                    while (true) {
                                        val r = fis.read(buf)
                                        if (r <= 0) break
                                        zos.write(buf, 0, r)
                                    }
                                }
                                zos.closeEntry()
                            }
                        }
                    }
                }
            }
            outFile.exists() && outFile.length() > 64
        } catch (_: Throwable) {
            false
        }
    }

    fun importEncryptedVault(context: Context, encryptedFile: File, passphrase: String): Int {
        if (!encryptedFile.exists() || passphrase.length < 4) return -1
        return try {
            BufferedInputStream(FileInputStream(encryptedFile)).use { fis ->
                val magic = ByteArray(4)
                if (fis.read(magic) != 4 || String(magic) != "TSV1") return -1
                val salt = ByteArray(16)
                val iv = ByteArray(12)
                if (fis.read(salt) != 16 || fis.read(iv) != 12) return -1
                val key = deriveAesKey(passphrase, salt)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))

                val dir = File(context.filesDir, "vault").apply { mkdirs() }
                val dirCanonical = dir.canonicalPath + File.separator
                var manifestJson: String? = null
                var importedCount = 0
                val buf = ByteArray(16384)

                ZipInputStream(CipherInputStream(fis, cipher)).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        if (entry.name == "manifest.json") {
                            manifestJson = zis.readBytes().decodeToString()
                        } else if (entry.name.startsWith("files/") && !entry.isDirectory) {
                            val safeName = File(entry.name).name
                            if (safeName.isNotBlank() && !safeName.contains("..")) {
                                val dest = File(dir, safeName)
                                if (dest.canonicalPath.startsWith(dirCanonical)) {
                                    FileOutputStream(dest).use { out ->
                                        while (true) {
                                            val r = zis.read(buf)
                                            if (r <= 0) break
                                            out.write(buf, 0, r)
                                        }
                                    }
                                    importedCount++
                                }
                            }
                        }
                        zis.closeEntry()
                    }
                }
                if (manifestJson != null) {
                    val arr = JSONArray(manifestJson)
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val name = File(obj.optString("filePath")).name
                        val restoredFile = File(dir, name)
                        if (restoredFile.exists()) {
                            VaultManager.registerRestoredItem(
                                context,
                                VaultItem.fromJson(obj).copy(
                                    filePath = restoredFile.absolutePath,
                                    thumbPath = restoredFile.absolutePath
                                )
                            )
                        }
                    }
                }
                importedCount
            }
        } catch (_: Throwable) {
            -1
        }
    }
}
