package com.slesdrafts.slengine.service

import android.animation.ValueAnimator
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import com.slesdrafts.slengine.R
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.OverlayStyle
import com.slesdrafts.slengine.model.tx
import com.slesdrafts.slengine.vision.core.NormRect
import kotlin.math.sin

internal enum class GridDirection(val angle: Float) { UP(0f), RIGHT(90f), DOWN(180f), LEFT(270f) }

/** Keep the first recommendation even when only an alternative is on screen. */
internal data class PipChoice(val key: String, val ban: Boolean, val backup: Boolean = false) {
    fun label(found: Boolean): String {
        val name = BrawlerCatalog.displayName(key)
        return when {
            backup -> tx("Plan B: $name", "Plan B: $name")
            !found -> name
            ban -> tx("Banne $name!", "Ban $name!")
            else -> tx("Wähle $name!", "Pick $name!")
        }
    }
}

internal fun pipChoice(s: OverlayHudState): PipChoice? {
    if (s.settings.overlayStyle != OverlayStyle.PIP || s.notice?.blocking == true) return null
    val snap = s.snapshot ?: return null
    val first = gridTips(s).entries.firstOrNull() ?: return null
    val ban = first.value.mark == GridMark.BAN
    if (!ban && snap.myBlueSlot != null && !snap.isMyOwnPickTurn) return null
    return PipChoice(first.key, ban, s.evaluation == null && s.planB == first.key)
}

internal class PipGuide(private val hud: FloatingHudView) {
    companion object {
        const val GOLD = 0xFFFFCC4D.toInt()
        const val CORD_Y = 62.0 / 88
        /** Two full swings, so that Pip comes to rest where the movement began. */
        const val SEARCH_MS = 4_800L
        fun looksAround(sinceMs: Long) = sinceMs < SEARCH_MS
    }

    private val atlas by lazy { BitmapFactory.decodeResource(hud.resources, R.drawable.pip_guide) }
    private val cord by lazy { Path() }
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()
    private val dest = RectF()
    private val tick = Runnable { hud.invalidate() }
    private var since = 0L
    var choice: PipChoice? = null
        private set
    var found = false
        private set
    var direction: GridDirection? = null
        private set
    var previewMotion = false
    /** The phone is hot: Pip stands still. */
    @Volatile var calm = false
    private var connected = false
    var onMenuChanged: (() -> Unit)? = null

    fun update(s: OverlayHudState) {
        val next = pipChoice(s)
        if (choice != next || !s.settings.markGrid) {
            choice = next
            found = false
            direction = null
            since = SystemClock.uptimeMillis()
        }
    }

    fun locate(cells: Map<String, NormRect>, tips: Map<String, GridTip>, besideGrid: Boolean = true, offscreen: GridDirection? = null): String? {
        val target = choice
        val key = target?.key?.takeIf {
            hud.state.settings.markGrid && !hud.isMinimized && !hud.styles.menuOpen &&
                hud.state.notice?.canMove != true && tips[it]?.rank == 1 &&
                tips[it]?.mark == (if (target.ban) GridMark.BAN else GridMark.BEST)
        }
        val visible = key != null && key in cells
        val hint = if (!visible && key != null) offscreen else null
        if (found != visible || connected != (visible && besideGrid) || direction != hint) {
            direction = hint
            if (found != visible) since = SystemClock.uptimeMillis()
            found = visible
            connected = visible && besideGrid
            hud.invalidate()
        }
        return if (visible) key else null
    }

    /** Animate inside the same small window: no layout or capture exclusions change during flight. */
    fun draw(canvas: Canvas) {
        val motion = !calm && !hud.state.settings.reduceMotion && ValueAnimator.areAnimatorsEnabled() &&
            (if (hud.previewScreen != null) previewMotion else hud.isShown)
        val elapsed = SystemClock.uptimeMillis() - since
        // Every step is a new picture for the screen and for the recording. Looking around for a whole draft kept the phone busy.
        val searching = motion && choice != null && !found && hud.state.settings.markGrid && (previewMotion || looksAround(elapsed))
        val locking = motion && found && elapsed < 280
        val t = if (locking) elapsed / 280f else 1f
        val phase = (elapsed % 2400) * (2f * Math.PI.toFloat() / 2400f)
        val swing = if (searching) sin(phase) else 0f
        val pose = when {
            !found -> if (searching && elapsed % 2400 in 1750..1850) 1 else 0
            choice?.ban != true -> if (t < .5f) 7 else 6
            t < .18f -> 1
            t < .36f -> 2
            t < .56f -> 3
            t < .8f -> 4
            else -> 5
        }
        val x = if (found) 124f - 9f * (1 - t) + 5f * sin(t * Math.PI.toFloat()) else 116f + swing * 3f
        val y = 44f + swing * 14f
        val l = pose % 4 * 160
        val top = pose / 4 * 160
        src.set(l, top, l + 160, top + 160)
        dest.set(x - 27f, y - 27f, x + 27f, y + 27f)
        if (found && connected) {
            cord.rewind()
            cord.moveTo(x, y + 17f)
            cord.quadTo(139f, 67f + 9f * (1 - t), 154f, 62f)
            image.style = Paint.Style.STROKE
            image.color = 0xFF09090D.toInt()
            image.strokeWidth = 4f
            canvas.drawPath(cord, image)
            image.color = GOLD
            image.strokeWidth = 2f
            canvas.drawPath(cord, image)
            image.style = Paint.Style.FILL
        }
        canvas.save()
        canvas.rotate(if (found) (if (choice?.ban == true) 4f else -7f) else swing * 6f, x, y)
        canvas.drawBitmap(atlas, src, dest, image)
        canvas.restore()
        direction?.let {
            canvas.save()
            canvas.translate(43f, 73f)
            canvas.rotate(it.angle)
            cord.rewind()
            cord.moveTo(-7f, 3f)
            cord.lineTo(0f, -3f)
            cord.lineTo(7f, 3f)
            image.style = Paint.Style.STROKE
            image.strokeJoin = Paint.Join.ROUND
            image.strokeCap = Paint.Cap.ROUND
            image.color = 0xFF09090D.toInt()
            image.strokeWidth = 7f
            canvas.drawPath(cord, image)
            image.color = GOLD
            image.strokeWidth = 3.5f
            canvas.drawPath(cord, image)
            image.style = Paint.Style.FILL
            canvas.restore()
        }
        if (locking || searching) {
            hud.removeCallbacks(tick)
            hud.postOnAnimationDelayed(tick, if (locking) 0L else 33L)
        }
    }
}
