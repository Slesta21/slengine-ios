package com.slesdrafts.slengine.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.slesdrafts.slengine.model.*
import com.slesdrafts.slengine.service.FloatingHudView
import com.slesdrafts.slengine.vision.core.DraftAreas
import com.slesdrafts.slengine.vision.core.NormRect

/** The floating window as it lies over the game, drawn by the very same view, on a sketched draft in landscape. */
@Composable
fun OverlayPreview(settings: SlengineSettings, style: OverlayStyle, scale: Float?, modifier: Modifier = Modifier, turned: Boolean = false) =
    AndroidView({ PreviewView(it, turned) }, modifier, update = { it.show(settings.copy(overlayStyle = style, compactOverlay = false), scale) })

@SuppressLint("ViewConstructor")
internal class PreviewView(context: Context, private val turned: Boolean) : View(context) {
    private val d = resources.displayMetrics.density
    private val hud = FloatingHudView(context, { _, _ -> }, { _, _ -> }, {}, {}, {}, {}).also {
        it.previewScreen = Point((W * d).toInt(), (H * d).toInt())
        it.onRedraw = { invalidate() }
        it.setAreas(AREAS)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var style = OverlayStyle.KLASSISCH

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun show(s: SlengineSettings, scale: Float?) {
        style = s.overlayStyle
        hud.updateState(example(s))
        hud.previewScale(scale ?: hud.prefs.getFloat(style.scaleKey, style.defaultScale))
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val k = (if (turned) height else width) / W
        canvas.save()
        canvas.clipRect(0, 0, width, height)
        if (turned) {
            canvas.translate(width.toFloat(), 0f)
            canvas.rotate(90f)
        }
        canvas.scale(k, k)
        game(canvas)
        canvas.scale(1 / d, 1 / d)
        val (w, h) = hud.desiredSizePx()
        val sw = W * d
        val sh = H * d
        val edge = 12 * d
        val (x, y) = when (style) {
            OverlayStyle.INSEL, OverlayStyle.KLASSISCH -> sw - w - edge to edge
            OverlayStyle.FUGE -> 304 * d to (sh - h) * .9f
            OverlayStyle.KARTEN -> sw - w - edge to sh - h - edge
            OverlayStyle.SOCKEL -> sw - w - edge to sh - h
            else -> sw - w to sh - h
        }
        canvas.translate(x, y)
        if (style == OverlayStyle.KLASSISCH) {
            hud.layout(0, 0, w, h)
            hud.draw(canvas)
        } else hud.parts().forEachIndexed { i, r ->
            canvas.save()
            canvas.translate(r.left.toFloat(), r.top.toFloat())
            canvas.clipRect(0, 0, r.width(), r.height())
            hud.drawPart(canvas, i)
            canvas.restore()
        }
        if (hud.locked) {
            val r = hud.lockSpot
            canvas.translate(r.left.toFloat(), r.top.toFloat())
            hud.drawLock(canvas, r.width().toFloat(), r.height().toFloat())
        }
        canvas.restore()
    }

    /** The pick screen of the game, only hinted at: our own shapes, no picture of the game. */
    private fun game(c: Canvas) {
        fun box(l: Float, t: Float, r: Float, b: Float, color: Long, radius: Float = 0f) {
            fill.color = color.toInt()
            c.drawRoundRect(RectF(l, t, r, b), radius, radius, fill)
        }
        box(0f, 0f, W, H, 0xFF24242C)
        box(0f, 0f, 288f, H, 0xFF17181D)
        for (i in 0..2) box(0f, 50f + i * 75f, 288f, 122f + i * 75f, 0xFF24467E)
        box(0f, 276f, 288f, H, 0xFF6E2A36)
        for (i in 0..5) for (rect in AREAS.picks[i].take(1)) {
            val r = RectF((rect.x * W).toFloat(), (rect.y * H).toFloat(), ((rect.x + rect.width) * W).toFloat(), ((rect.y + rect.height) * H).toFloat())
            box(r.left, r.top, r.right, r.bottom, if (i < 3) 0xFF16305C else 0xFF4A1A24, 5f)
            val key = (if (i < 3) BLUE.getOrNull(i) else RED.getOrNull(i - 3)) ?: continue
            hud.bitmap("b:$key")?.let { b ->
                val side = minOf(r.width(), r.height())
                c.drawBitmap(b, null, RectF(r.centerX() - side / 2, r.centerY() - side / 2, r.centerX() + side / 2, r.centerY() + side / 2), fill.apply { color = 0xFFFFFFFF.toInt(); isFilterBitmap = true })
            }
        }
        box(312f, 8f, 480f, 40f, 0xFF6B45B8, 6f)
        for (row in 0..5) for (col in 0..6) box(306f + col * 80f, 60f + row * 56f, 380f + col * 80f, 110f + row * 56f, 0xFF383844, 6f)
    }

    companion object {
        const val W = 865f
        const val H = 399f
        private val BLUE = listOf("MANDY", "MAX")
        private val RED = listOf("NAJIA", "BERRY")

        /** Where the picks, bans and the map name lie on a phone. */
        private val AREAS = DraftAreas(
            listOf(
                listOf(NormRect(0.0488, 0.1369, 0.0856, 0.1489), NormRect(0.3269, 0.2297, 0.0263, 0.0642)),
                listOf(NormRect(0.0488, 0.3278, 0.0856, 0.1489), NormRect(0.3269, 0.4205, 0.0263, 0.0642)),
                listOf(NormRect(0.0488, 0.5177, 0.0856, 0.1489), NormRect(0.3269, 0.6104, 0.0263, 0.0642)),
                listOf(NormRect(0.0739, 0.7584, 0.0671, 0.1302), NormRect(0.1204, 0.8627, 0.0280, 0.0499)),
                listOf(NormRect(0.1583, 0.7584, 0.0724, 0.1302), NormRect(0.2101, 0.8627, 0.0280, 0.0499)),
                listOf(NormRect(0.2471, 0.7584, 0.0671, 0.1302), NormRect(0.2936, 0.8627, 0.0280, 0.0499)),
            ),
            listOf(
                NormRect(0.2994, 0.1512, 0.0494, 0.0829), NormRect(0.2944, 0.3420, 0.0494, 0.0829), NormRect(0.2891, 0.5319, 0.0494, 0.0829),
                NormRect(0.0838, 0.8850, 0.0453, 0.0936), NormRect(0.1718, 0.8850, 0.0453, 0.0936), NormRect(0.2595, 0.8850, 0.0453, 0.0936),
            ),
            NormRect(0.4158, 0.0157, 0.1736, 0.0874)
        )

        private fun example(s: SlengineSettings): OverlayHudState {
            val snap = DraftSnapshot("BELLESROCK", "Belle's Rock", "KNOCKOUT", DraftPhase.PICK, TeamColor.BLUE, BLUE, RED, emptyList(), myBlueSlot = 2)
            fun pick(key: String, win: Double, after: Double, why: String, next: String) = PickRecommendation(
                key, BrawlerCatalog.displayName(key), win, win, listOf(why), chanceAfter = after, nextPicks = listOf(next to false))
            val picks = listOf(
                pick("VINCE", .604, .622, tx("stark auf dieser Map", "strong on this map"), "BROCK"),
                pick("COLT", .596, .601, tx("passt zum Team", "fits the team"), "BROCK"),
                pick("BYRON", .583, .588, tx("kontert Najia", "counters Najia"), "VINCE"),
            )
            val history = listOf(
                PickHistoryEntry("MANDY", TeamColor.BLUE, 1, PickGrade.BRILL, 1, 2.1, null, .0, .521),
                PickHistoryEntry("NAJIA", TeamColor.RED, 2, PickGrade.OK, 5, 1.4, null, .02, .507),
                PickHistoryEntry("BERRY", TeamColor.RED, 3, PickGrade.UNG, 9, -4.4, "BROCK", .044, .552),
                PickHistoryEntry("MAX", TeamColor.BLUE, 4, PickGrade.GUT, 2, .9, null, .008, .561),
            )
            return OverlayHudState(isLiveActive = true, snapshot = snap, evaluation = SlengineEvaluation("BELLESROCK", .561, .9, TeamColor.BLUE, picks, emptyList()), pickHistory = history, settings = s)
        }
    }
}
