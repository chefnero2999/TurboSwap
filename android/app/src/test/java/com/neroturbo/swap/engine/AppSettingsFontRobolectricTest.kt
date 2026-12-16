package com.neroturbo.swap.engine

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Preference persistence on the Android framework shadow, not a device install test. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class AppSettingsFontRobolectricTest {
    @Test fun newFontSelectionsPersistWithoutChangingOtherSettings() {
        val context = RuntimeEnvironment.getApplication()
        AppSettings.update(context, mapOf("themeMode" to "light", "accentId" to "cyberTeal", "compactUiMode" to true))
        for (font in listOf("inter", "nunito", "lato")) {
            assertEquals(font, AppSettings.update(context, mapOf("fontId" to font)).fontId)
            val persisted = AppSettings.load(context)
            assertEquals(font, persisted.fontId)
            assertEquals("light", persisted.themeMode)
            assertEquals("cyberTeal", persisted.accentId)
            // The side menu is gone; pin the assertion to a setting that still exists.
            assertEquals(true, persisted.compactUiMode)
        }
    }
}
