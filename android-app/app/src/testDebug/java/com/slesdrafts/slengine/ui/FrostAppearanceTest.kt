package com.slesdrafts.slengine.ui

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h860dp-xhdpi")
class FrostAppearanceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun wallpaperPaletteKeepsReadableFrostFallback() {
        assertEquals(SlesColors.TextPrimary, frostScheme(null).primary)
        assertEquals(SlesColors.TextPrimary, frostScheme(Color.Unspecified).primary)
        assertEquals(SlesColors.TextPrimary, frostScheme(Color(0xFF101010)).primary)
        assertEquals(SlesColors.TextPrimary, frostScheme(Color(0x80FFFFFF)).primary)
        val candidate = Color(0xFFFFD6F2)
        val dynamic = frostScheme(candidate)
        assertEquals(candidate, dynamic.primary)
        assertTrue(accentContrast(dynamic.primary, dynamic.onPrimary) >= 4.5f)
        listOf(SlesColors.Background, SlesColors.Surface, SlesColors.SurfaceElevated)
            .forEach { assertTrue(accentContrast(dynamic.primary, it) >= 4.5f) }
        assertEquals(SlesColors.Background, dynamic.background)
        assertEquals(SlesColors.Surface, dynamic.surface)
        assertFalse(supportsWallpaperAccent(true, 30))
        assertFalse(supportsWallpaperAccent(false, 35))
        assertTrue(supportsWallpaperAccent(true, 31))
    }

    @Test fun settingsTogglePersistsAndRestoresFixedAccent() {
        val prefs = rule.activity.getSharedPreferences("frost_appearance", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        rule.setContent {
            SlengineTheme(true, "en", allowWallpaperAccent = true) {
                Column { WallpaperAccentSetting() }
            }
        }
        val label = "Wallpaper colors (Material You)"
        rule.onNodeWithText(label).assertIsOff().performClick()
        rule.onNodeWithText(label).assertIsOn()
        rule.runOnIdle {
            assertTrue(prefs.getBoolean("wallpaper_accent", false))
            prefs.edit().clear().commit()
        }
    }
}
