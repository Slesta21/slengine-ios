package com.slesdrafts.slengine.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.slesdrafts.slengine.model.OverlayStyle
import com.slesdrafts.slengine.model.SlengineSettings
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The example pictures must be drawable at every size a phone can give them: rounding once ended the app at some widths. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
class PreviewSizeTest {
    @Test fun everyLookDrawsAtEverySize() {
        val bad = ArrayList<String>()
        for (style in OverlayStyle.entries) for (close in listOf(true, false)) {
            val v = PreviewView(ApplicationProvider.getApplicationContext(), false, close)
            for (scale in listOf(OverlayStyle.MIN_SCALE, style.defaultScale, OverlayStyle.MAX_SCALE)) for (scene in PreviewScene.entries) {
                v.show(SlengineSettings(overlayStyle = style), scale, scene, false)
                for (w in 300..1400 step if (scene == PreviewScene.Next) 7 else 211) for (ratio in listOf(1.35f, PreviewView.W / PreviewView.H)) {
                    val h = Math.round(w / ratio)
                    v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                    v.layout(0, 0, w, h)
                    runCatching { v.area() }.onFailure { bad.add("$style close=$close $scale $scene $w×$h: ${it.message}") }
                    if (w % 211 == 300 % 211) runCatching { v.draw(Canvas(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888))) }.onFailure { bad.add("draw $style $scene $w×$h: $it") }
                }
            }
        }
        assertTrue("${bad.size}: " + bad.take(8).joinToString("\n"), bad.isEmpty())
    }
}
