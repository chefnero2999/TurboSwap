package com.neroturbo.swap.v2

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Writes only invented solid-color pixels, deletes its gallery entry in finally. */
@RunWith(AndroidJUnit4::class)
class V2PhotoExportInstrumentedTest {
    @Test fun galleryPngHasOriginalDimensionsAndPixels() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val color = 0xff336699.toInt()
        val result = V2JobResult(1, IntArray(3 * 2) { color }, 3, 2, 0.0, 0.0, 0.0, 0.0, 0.0)
        val store = V2ResultStore()
        assertTrue(store.publish(result) { true })
        val uri = V2PhotoExport.save(context, checkNotNull(store.acquire { true })) { true }
        try {
            val decoded = context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
            try {
                assertEquals(3, decoded.width); assertEquals(2, decoded.height)
                assertEquals(color, decoded.getPixel(1, 1))
            } finally { decoded.recycle() }
        } finally {
            context.contentResolver.delete(uri, null, null)
            store.close()
        }
    }
}
