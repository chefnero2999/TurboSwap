package com.neroturbo.swap.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The logger's whole job is to explain a failed render without ever describing what was
 * rendered. The app's promise is that nothing leaves the device; a log line naming a photo is
 * a leak even if it never leaves, because it lands in a report the user then emails.
 */
class AppLoggerPrivacyTest {

    @Test
    fun `a line mentioning a media path is refused`() {
        val leaks = listOf(
            "opened /data/user/0/com.neroturbo.swap/files/vault/face.jpg",
            "source=content://media/external/images/media/1042",
            "wrote file:///sdcard/DCIM/clip.mp4",
            "loaded wedding.PNG",
            "target photo.heic",
            "reading mask.webp"
        )
        for (line in leaks) {
            assertTrue("must be refused: $line", AppLogger.leaksPixels(line))
        }
    }

    @Test
    fun `a diagnostic line is allowed through`() {
        // These are the lines the logger exists for.
        val fine = listOf(
            "ORT tier=xnnpack median=41.2ms",
            "XSEG input size 512x512",
            "render stopped: user cancelled",
            "Encoder HEVC unsupported, falling back to H264",
            "swap took 1240ms, 31 frames",
            "GPU Adreno (TM) 740"
        )
        for (line in fine) {
            assertFalse("must be allowed: $line", AppLogger.leaksPixels(line))
        }
    }

    @Test
    fun `the cap stays bounded`() {
        // F3/F4: always on is only acceptable with a hard ceiling.
        assertTrue(AppLogger.capBytes() <= 2L * 1024 * 1024)
        assertTrue(AppLogger.capBytes() > 0)
    }
}
