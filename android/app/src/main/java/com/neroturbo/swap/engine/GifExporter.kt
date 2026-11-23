package com.neroturbo.swap.engine

import android.graphics.Bitmap
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import kotlin.math.abs

/**
 * Pure Kotlin Animated GIF89a Encoder (no external binaries).
 * Uses a perceptually balanced 256-color palette (216 web-safe cube + 40 skin/gray ramps)
 * with ordered Bayer 2x2 dithering and fast LZW compression.
 */
object GifExporter {

    private val paletteRgb = IntArray(256 * 3)

    init {
        var idx = 0
        val levels = intArrayOf(0, 51, 102, 153, 204, 255)
        for (r in levels) {
            for (g in levels) {
                for (b in levels) {
                    paletteRgb[idx * 3 + 0] = r
                    paletteRgb[idx * 3 + 1] = g
                    paletteRgb[idx * 3 + 2] = b
                    idx++
                }
            }
        }
        // Remaining 40 slots: warm skin tones & smooth grayscale ramp
        for (i in 0 until 40) {
            val v = (i * 255) / 39
            paletteRgb[idx * 3 + 0] = v
            paletteRgb[idx * 3 + 1] = (v * 0.94f).toInt()
            paletteRgb[idx * 3 + 2] = (v * 0.90f).toInt()
            idx++
        }
    }

    fun exportGif(frames: List<Bitmap>, fps: Int, outFile: File): Boolean {
        if (frames.isEmpty()) return false
        val w = frames.first().width
        val h = frames.first().height
        val delayCs = (100f / fps.coerceIn(4, 24)).toInt().coerceAtLeast(4)
        return try {
            BufferedOutputStream(FileOutputStream(outFile), 65536).use { os ->
                writeHeader(os, w, h)
                writeNetscapeExt(os)
                val pixels = IntArray(w * h)
                val indexed = ByteArray(w * h)
                for (bmp in frames) {
                    val scaled = if (bmp.width != w || bmp.height != h) {
                        Bitmap.createScaledBitmap(bmp, w, h, true)
                    } else bmp
                    scaled.getPixels(pixels, 0, w, 0, 0, w, h)
                    if (scaled !== bmp) scaled.recycle()
                    quantizeWithDither(pixels, w, h, indexed)
                    writeGraphicControlExt(os, delayCs)
                    writeImageDescriptor(os, w, h)
                    writeLzw(os, indexed, 8)
                }
                os.write(0x3B) // GIF Trailer
                os.flush()
            }
            outFile.exists() && outFile.length() > 100
        } catch (_: Throwable) {
            false
        }
    }

    private fun quantizeWithDither(argb: IntArray, w: Int, h: Int, outIdx: ByteArray) {
        val bayer = intArrayOf(-12, 4, 8, -8)
        for (y in 0 until h) {
            val rowOff = y * w
            val by = (y and 1) shl 1
            for (x in 0 until w) {
                val c = argb[rowOff + x]
                val d = bayer[by or (x and 1)]
                val r = (((c ushr 16) and 0xff) + d).coerceIn(0, 255)
                val g = (((c ushr 8) and 0xff) + d).coerceIn(0, 255)
                val b = ((c and 0xff) + d).coerceIn(0, 255)
                // Fast 6x6x6 cube lookup + check warm ramp if near neutral
                val ri = (r * 5 + 127) / 255
                val gi = (g * 5 + 127) / 255
                val bi = (b * 5 + 127) / 255
                var best = ri * 36 + gi * 6 + bi
                var bestDist = dist2(r, g, b, best)
                if (abs(r - b) < 34) {
                    val wIdx = 216 + ((r * 39 + 127) / 255).coerceIn(0, 39)
                    val wd = dist2(r, g, b, wIdx)
                    if (wd < bestDist) best = wIdx
                }
                outIdx[rowOff + x] = best.toByte()
            }
        }
    }

    private fun dist2(r: Int, g: Int, b: Int, idx: Int): Int {
        val dr = r - paletteRgb[idx * 3 + 0]
        val dg = g - paletteRgb[idx * 3 + 1]
        val db = b - paletteRgb[idx * 3 + 2]
        return dr * dr + dg * dg + db * db
    }

    private fun writeShort(os: OutputStream, v: Int) {
        os.write(v and 0xff)
        os.write((v ushr 8) and 0xff)
    }

    private fun writeHeader(os: OutputStream, w: Int, h: Int) {
        os.write("GIF89a".toByteArray())
        writeShort(os, w)
        writeShort(os, h)
        os.write(0xF7) // Global Color Table flag=1, res=7, size=7 (256 colors)
        os.write(0)    // bg index
        os.write(0)    // pixel aspect ratio
        for (i in 0 until 256) {
            os.write(paletteRgb[i * 3 + 0])
            os.write(paletteRgb[i * 3 + 1])
            os.write(paletteRgb[i * 3 + 2])
        }
    }

    private fun writeNetscapeExt(os: OutputStream) {
        os.write(0x21); os.write(0xFF); os.write(11)
        os.write("NETSCAPE2.0".toByteArray())
        os.write(3); os.write(1); writeShort(os, 0); os.write(0)
    }

    private fun writeGraphicControlExt(os: OutputStream, delayCs: Int) {
        os.write(0x21); os.write(0xF9); os.write(4)
        os.write(0x04)
        writeShort(os, delayCs)
        os.write(0)
        os.write(0)
    }

    private fun writeImageDescriptor(os: OutputStream, w: Int, h: Int) {
        os.write(0x2C)
        writeShort(os, 0); writeShort(os, 0)
        writeShort(os, w); writeShort(os, h)
        os.write(0)
    }

    private fun writeLzw(os: OutputStream, data: ByteArray, minCodeSize: Int) {
        os.write(minCodeSize)
        val clearCode = 1 shl minCodeSize
        val eofCode = clearCode + 1
        val tableSize = 4096
        val hTab = IntArray(5003) { -1 }
        val codeTab = IntArray(5003)

        var nBits = minCodeSize + 1
        var maxCode = (1 shl nBits) - 1
        var freeEnt = clearCode + 2
        var curAccum = 0
        var curBits = 0
        val packet = ByteArray(256)
        var aCount = 0

        fun flushPacket() {
            if (aCount > 0) {
                os.write(aCount)
                os.write(packet, 0, aCount)
                aCount = 0
            }
        }

        fun output(code: Int) {
            curAccum = curAccum or (code shl curBits)
            curBits += nBits
            while (curBits >= 8) {
                packet[aCount++] = (curAccum and 0xff).toByte()
                if (aCount >= 254) flushPacket()
                curAccum = curAccum ushr 8
                curBits -= 8
            }
            if (freeEnt > maxCode || code == clearCode) {
                if (code == clearCode) {
                    nBits = minCodeSize + 1
                    maxCode = (1 shl nBits) - 1
                } else if (nBits < 12) {
                    nBits++
                    maxCode = (1 shl nBits) - 1
                }
            }
        }

        output(clearCode)
        var ent = data[0].toInt() and 0xff
        for (i in 1 until data.size) {
            val c = data[i].toInt() and 0xff
            val fCode = (c shl 12) + ent
            var hashIdx = (c shl 4) xor ent
            var found = false
            if (hTab[hashIdx] == fCode) {
                ent = codeTab[hashIdx]
                found = true
            } else if (hTab[hashIdx] >= 0) {
                var disp = 5003 - hashIdx
                if (hashIdx == 0) disp = 1
                while (true) {
                    hashIdx -= disp
                    if (hashIdx < 0) hashIdx += 5003
                    if (hTab[hashIdx] == fCode) {
                        ent = codeTab[hashIdx]
                        found = true
                        break
                    }
                    if (hTab[hashIdx] < 0) break
                }
            }
            if (!found) {
                output(ent)
                ent = c
                if (freeEnt < tableSize) {
                    codeTab[hashIdx] = freeEnt++
                    hTab[hashIdx] = fCode
                } else {
                    output(clearCode)
                    hTab.fill(-1)
                    freeEnt = clearCode + 2
                }
            }
        }
        output(ent)
        output(eofCode)
        while (curBits > 0) {
            packet[aCount++] = (curAccum and 0xff).toByte()
            if (aCount >= 254) flushPacket()
            curAccum = curAccum ushr 8
            curBits -= 8
        }
        flushPacket()
        os.write(0)
    }
}
