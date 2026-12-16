package com.neroturbo.swap.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class VaultExportFormatTest {
    @Test fun aPngNameIsNotMislabeledAsJpeg() {
        assertEquals(VaultExportDescriptor("png", "image/png", false), VaultExportFormat.forItem("photo", "saved-edit.PNG"))
    }
    @Test fun existingFormatsRetainTheirLabels() {
        assertEquals(VaultExportDescriptor("jpg", "image/jpeg", false), VaultExportFormat.forItem("photo", "studio.jpg"))
        assertEquals(VaultExportDescriptor("gif", "image/gif", false), VaultExportFormat.forItem("gif", "animation.gif"))
        assertEquals(VaultExportDescriptor("mp4", "video/mp4", true), VaultExportFormat.forItem("video", "video.mp4"))
    }
}
