package com.slesdrafts.slengine.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.content.res.ResourcesCompat
import com.slesdrafts.slengine.R
import com.slesdrafts.slengine.vision.core.SoftText
import kotlin.math.ceil

/** Draws a map name in the game font (Lilita One, OFL) for [MapNameMatcher]. */
class GameFontRenderer(context: Context) : (String) -> SoftText? {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 64f
        color = Color.WHITE
        typeface = ResourcesCompat.getFont(context, R.font.lilita_one)
    }

    override fun invoke(text: String): SoftText? {
        val w = ceil(paint.measureText(text)).toInt() + 20
        val h = 102
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        return try {
            val fm = paint.fontMetrics
            Canvas(bmp).drawText(text, 10f, h / 2f - (fm.ascent + fm.descent) / 2f, paint)
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            SoftText.fromAlpha(FloatArray(px.size) { (px[it] ushr 24) / 255f }, w, h)
        } finally {
            bmp.recycle()
        }
    }
}
