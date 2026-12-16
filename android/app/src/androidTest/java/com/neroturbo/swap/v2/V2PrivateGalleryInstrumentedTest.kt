package com.neroturbo.swap.v2

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.neroturbo.swap.engine.VaultManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Uses an isolated filesDir; does not touch the real App Gallery. Requires an Android device. */
@RunWith(AndroidJUnit4::class)
class V2PrivateGalleryInstrumentedTest {
    private lateinit var root: File
    private lateinit var context: Context
    private lateinit var source: File

    @Before fun setup() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        root = File(base.cacheDir, "v2-vault-test-${java.util.UUID.randomUUID()}").apply { mkdirs() }
        context = object : ContextWrapper(base) { override fun getFilesDir(): File = root }
        source = File(root, "source.mp4").apply { writeBytes(ByteArray(1024) { (it % 251).toByte() }) }
    }

    @After fun cleanup() { root.deleteRecursively() }

    @Test fun copiesToPrivateGalleryAndPreservesBytes() {
        val item = VaultManager.saveV2VideoWithoutEviction(context, source, 854, 480, 39, 1500)
        assertTrue(File(item.filePath).parentFile == File(root, "vault"))
        assertArrayEquals(source.readBytes(), File(item.filePath).readBytes())
        assertEquals("video", item.type)
        // Invalid video data cannot yield a thumbnail but must still save safely.
        assertEquals("", item.thumbPath)
        assertEquals(1, VaultManager.listRawItems(context).size)
        assertTrue(source.exists())
    }

    @Test fun validVideoGetsPrivateThumbnailWithoutChangingItsBytes() {
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        instrumentation.context.assets.open("v2/synthetic-video.mp4").use { input ->
            source.outputStream().use { output -> input.copyTo(output) }
        }
        val before = source.readBytes()
        val item = VaultManager.saveV2VideoWithoutEviction(context, source, 64, 48, 6, 1000)
        assertTrue(item.thumbPath.isNotEmpty())
        val thumb = File(item.thumbPath)
        assertTrue(thumb.isFile)
        assertNotNull(android.graphics.BitmapFactory.decodeFile(thumb.absolutePath))
        assertArrayEquals(before, File(item.filePath).readBytes())
        assertEquals(item.thumbPath, VaultManager.listRawItems(context).single().thumbPath)
    }

    @Test fun backfillPreservesMissingEntriesAndRawMetadata() {
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        instrumentation.context.assets.open("v2/synthetic-video.mp4").use { input -> source.outputStream().use { input.copyTo(it) } }
        val item = VaultManager.saveV2VideoWithoutEviction(context, source, 64, 48, 6, 1000)
        File(item.thumbPath).delete()
        val index = File(root, "vault/vault.json")
        val original = JSONArray(index.readText())
        original.getJSONObject(0).put("thumbPath", "").put("extraFutureField", "keep")
        original.put(JSONObject().put("id", "missing-item").put("filePath", File(root, "missing.mp4").absolutePath))
        index.writeText(original.toString())
        val videoBytes = File(item.filePath).readBytes()
        assertEquals(1, VaultManager.backfillV2Thumbnails(context))
        val after = JSONArray(index.readText())
        assertEquals(2, after.length())
        assertEquals("keep", after.getJSONObject(0).getString("extraFutureField"))
        assertTrue(File(after.getJSONObject(0).getString("thumbPath")).isFile)
        assertEquals("missing-item", after.getJSONObject(1).getString("id"))
        assertArrayEquals(videoBytes, File(item.filePath).readBytes())
        assertEquals(0, VaultManager.backfillV2Thumbnails(context))
    }

    @Test fun backfillDoesNotOverwriteCorruptGalleryIndex() {
        val dir = File(root, "vault").apply { mkdirs() }
        val index = File(dir, "vault.json").apply { writeText("bad index") }
        assertEquals(0, VaultManager.backfillV2Thumbnails(context))
        assertEquals("bad index", index.readText())
    }

    @Test fun partialReportPersistsWithCorrectItemAndOldItemsStayReadable() {
        val old = VaultManager.saveV2VideoWithoutEviction(context, source, 64, 48, 6, 1000)
        val report = V2RenderReport.completed("test+1", "test-run", 64, 48, 0, 1000, true,
            1, true, false, 2, false, false, 4, 3, false, 2000, mapOf("detect" to 500),
            partial = true, outputDurationMs = 600)
        val saved = VaultManager.saveV2VideoWithoutEviction(context, source, 64, 48, 4, 600,
            JSONObject(report).toString(), true)
        val all = VaultManager.listRawItems(context)
        val loaded = all.first { it.id == saved.id }
        assertEquals("partial", loaded.status)
        assertEquals(600L, loaded.durationMs)
        val data = loaded.parsedMeta()["v2Report"] as Map<*, *>
        assertEquals("test-run", data["Run ID"])
        assertEquals(3, (data["Frames swapped"] as Number).toInt())
        assertTrue(data["Gallery file copy (ms)"] is Number)
        assertTrue(all.first { it.id == old.id }.parsedMeta().isEmpty())
    }

    @Test fun fullGalleryDoesNotDeleteOrModifyExistingItems() {
        val dir = File(root, "vault").apply { mkdirs() }
        val old = File(dir, "existing.mp4").apply { writeBytes(ByteArray(600) { 7 }) }
        val entries = JSONArray()
        repeat(120) { i ->
            entries.put(JSONObject().put("id", "existing-$i").put("filePath", old.absolutePath))
        }
        val index = File(dir, "vault.json").apply { writeText(entries.toString()) }
        val before = index.readBytes()
        try {
            VaultManager.saveV2VideoWithoutEviction(context, source, 854, 480, 39, 1500)
            fail("A full gallery must reject a V2 save")
        } catch (expected: IllegalStateException) {
            assertEquals("App Gallery is full", expected.message)
        }
        assertArrayEquals(before, index.readBytes())
        assertTrue(old.exists())
        assertTrue(source.exists())
        assertEquals(2, dir.listFiles()!!.size)
    }

    @Test fun corruptIndexIsNeverOverwritten() {
        val dir = File(root, "vault").apply { mkdirs() }
        val index = File(dir, "vault.json").apply { writeText("not valid json") }
        try {
            VaultManager.saveV2VideoWithoutEviction(context, source, 854, 480, 39, 1500)
            fail("Corrupt index must be rejected")
        } catch (_: org.json.JSONException) { }
        assertEquals("not valid json", index.readText())
        assertTrue(source.exists())
        assertEquals(1, dir.listFiles()!!.size)
    }
}
