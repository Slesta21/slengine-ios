package com.slesdrafts.slengine.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.slesdrafts.slengine.engine.Break
import com.slesdrafts.slengine.model.SlesLang
import com.slesdrafts.slengine.update.AppUpdate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h860dp-xhdpi")
class BreakPageTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @After fun german() = SlesLang.set("de")

    private fun show(lang: String, u: AppUpdate? = null, now: Long = Break.END_MS - 1, a: MainActions = MainActions()) {
        SlesLang.load(File("src/main/assets/sprachen.json").readText()); SlesLang.set(lang)
        rule.setContent { SlengineTheme(lang != "de", lang) { BreakPage(u, false, a, now) } }
        rule.waitForIdle()
        val out = System.getenv("SLES_SHOTS") ?: return
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        File(out, "break-$lang${if (u == null) "" else "-update"}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun german2() { show("de"); rule.onNodeWithText("App und Overlay gehen ab dem 5. Januar wieder.").assertIsDisplayed() }
    @Test fun japanese() { show("ja"); rule.onNodeWithText("アプリとオーバーレイは1月5日に再開します。").assertIsDisplayed() }
    @Test fun arabic() { show("ar"); rule.onNodeWithText("يعود التطبيق والنافذة العائمة في 5 يناير.").assertIsDisplayed() }
    @Test fun noOldDateAfterwards() { show("en", now = Break.END_MS); rule.onNodeWithText("Please try again later.").assertIsDisplayed() }

    @Test fun updatesStillWork() {
        var n = 0
        show("en", AppUpdate("1.1.999"), a = MainActions(onShowUpdate = { n++ }))
        rule.onNodeWithText("New version available").performClick()
        assertEquals(1, n)
    }

    @Test fun answersOpenAndClose() {
        val c = ApplicationProvider.getApplicationContext<Application>()
        Break.init(c)
        val before = System.currentTimeMillis() < Break.END_MS
        fun yes(at: Long) = Break.answered(true, 1_000_000L + at)
        yes(0); yes(10); yes(20); yes(2_100)
        assertEquals(before, Break.active.value) // four at once and one later: only two count
        Break.answered(false); yes(5_000); yes(8_000)
        assertEquals(before, Break.active.value) // a "no" starts again
        yes(11_000); assertFalse(Break.active.value)
        Break.init(c); assertFalse(Break.active.value) // kept
        Break.answered(false)
        assertEquals(System.currentTimeMillis() < Break.END_MS, Break.active.value)
    }
}
