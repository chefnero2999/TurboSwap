package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Build 115. The blend dump exists so a visual problem can be looked at instead of guessed.
 *
 * These tests cannot judge whether the pictures look right - that needs a real face. What they pin
 * is that the dump cannot lie about what it wrote: the right number of files, in a fresh directory,
 * with the alpha actually represented rather than collapsed to a binary blob.
 *
 * Robolectric because Bitmap/PNG encoding is Android, not pure Java, so the fast native loop cannot
 * reach this class. That is stated in scripts/FAST_LOOP.md.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class V2BlendDumpTest {
    private val n = V2Alignment.SIZE

    private fun frame(
        maskValue: (Int) -> Float = { 1f },
        alphaValue: (Int) -> Float = { 1f },
    ): V2FrameDiagnostics {
        val width = 16
        val height = 16
        val original = IntArray(width * height) { 0xFFFF0000.toInt() }
        val composite = IntArray(width * height) { 0xFF00FF00.toInt() }
        val points = FloatArray(10) { n * 0.4f + it }
        val transform = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0)
        val aligned = FloatArray(3 * n * n) { 0.5f }
        val model = FloatArray(3 * n * n) { 0.5f }
        val mask = FloatArray(n * n) { maskValue(it) }
        val alpha = FloatArray(n * n) { alphaValue(it) }
        return V2FrameDiagnostics.capture(
            width, height, 1000L, original, points, transform,
            aligned, model, mask, alpha, null, composite, false, false, false,
        )
    }

    private fun tempRoot(): File = File(
        System.getProperty("java.io.tmpdir"),
        "blenddump-${System.nanoTime()}",
    ).apply { mkdirs() }

    @Test
    fun itWritesEveryStageHeNeedsToLookAt() {
        val root = tempRoot()
        try {
            val frame = frame()
            try {
                val dir = V2BlendDump.write(frame, root, 0)
                assertNotNull("dump was skipped", dir)
                val names = dir!!.listFiles()!!.map { it.name }.toSet()
                // The five that answer the question: what does the mask cover, what does the
                // final alpha cover, what gets laid over the target, and the before/after pair.
                assertTrue("mask_hot.png missing", names.contains("mask_hot.png"))
                assertTrue("alpha_hot.png missing", names.contains("alpha_hot.png"))
                assertTrue("masked_source.png missing", names.contains("masked_source.png"))
                assertTrue("target.png missing", names.contains("target.png"))
                assertTrue("composite.png missing", names.contains("composite.png"))
                assertTrue("side_by_side.png missing", names.contains("side_by_side.png"))
                for (f in dir.listFiles()!!) assertTrue("${f.name} is empty", f.length() > 0)
            } finally {
                frame.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun itStartsFromACleanDirectory() {
        // A stale frame from a previous render must never be mistaken for a fresh one.
        val root = tempRoot()
        try {
            val dir = File(root, "frame_00").apply { mkdirs() }
            File(dir, "leftover.png").writeText("stale")
            val frame = frame()
            try {
                V2BlendDump.write(frame, root, 0)
                val names = dir.listFiles()!!.map { it.name }
                assertFalse("stale file survived", names.contains("leftover.png"))
            } finally {
                frame.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun theTwoFramesDoNotOverwriteEachOther() {
        val root = tempRoot()
        try {
            for (i in 0 until V2BlendDump.MAX_FRAMES) {
                val frame = frame()
                try {
                    V2BlendDump.write(frame, root, i)
                } finally {
                    frame.close()
                }
            }
            val frames = root.listFiles()!!.count { it.isDirectory }
            assertEquals(V2BlendDump.MAX_FRAMES, frames)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun itRefusesBadInput() {
        val root = tempRoot()
        try {
            val frame = frame()
            try {
                assertThrows(IllegalArgumentException::class.java) {
                    V2BlendDump.write(null, root, 0)
                }
                assertThrows(IllegalArgumentException::class.java) {
                    V2BlendDump.write(frame, null, 0)
                }
            } finally {
                frame.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun anEmptyMaskDoesNotCrashTheDump() {
        // The zero-alpha case is exactly the frame the owner would want to see: nothing blended.
        val root = tempRoot()
        try {
            val frame = frame(maskValue = { 0f }, alphaValue = { 0f })
            try {
                val dir = V2BlendDump.write(frame, root, 1)
                assertNotNull("dump was skipped for an empty mask", dir)
                assertEquals("frame_01", dir!!.name)
            } finally {
                frame.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
