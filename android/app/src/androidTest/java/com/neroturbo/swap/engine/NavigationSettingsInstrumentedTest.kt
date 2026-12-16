package com.neroturbo.swap.engine

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Isolated preference file; does not touch user app preferences. */
@RunWith(AndroidJUnit4::class)
class NavigationSettingsInstrumentedTest {
    @Test fun settingsRoundTripAndRejectOversizedOrder() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val name = "navigation-test-${UUID.randomUUID()}"
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(ignored: String?, mode: Int): SharedPreferences =
                base.getSharedPreferences(name, mode)
        }
        try {
            assertTrue(AppSettings.load(context).sideMenuNavigation)
            val updated = AppSettings.update(context, mapOf("sideMenuNavigation" to true,
                "compactNavigationMenu" to true, "navigationMenuOrder" to "1,0,2,3,4,5,6,7"))
            assertTrue(updated.sideMenuNavigation)
            assertTrue(updated.compactNavigationMenu)
            assertEquals("1,0,2,3,4,5,6,7", AppSettings.load(context).navigationMenuOrder)
            assertEquals(true, updated.toMap()["sideMenuNavigation"])
            AppSettings.update(context, mapOf("navigationMenuOrder" to "x".repeat(65)))
            assertEquals("1,0,2,3,4,5,6,7", AppSettings.load(context).navigationMenuOrder)
        } finally { base.deleteSharedPreferences(name) }
    }
}
