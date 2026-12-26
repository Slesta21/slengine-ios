package com.slesdrafts.slengine.service

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.roundToInt

/**
 * Draw new suggestions on the first frame. Portraits settle inside their own slots so they cannot
 * cross other labels or scores. One recording keeps all parts of a window in sync.
 * Static previews and reduced motion draw the final state directly.
 */
internal class HudMotion(private val view: View, private val repeat: () -> Unit, private val redraw: Runnable, private val allowed: () -> Boolean) {
    private class Roll(var from: Float, var to: Int, var since: Long)
    /** Frame of a portrait: corners, slant (px the upper edge lies further right), part of the picture. */
    class Place(val r: RectF, val radius: Float = 0f, val skew: Float = 0f, val focus: Float = .5f, val own: Boolean = false)

    private class Slot(var value: Any, var frame: Int) {
        var since = 0L
        var place: Place? = null
        var landAt = 0L
    }

    /** The content may have changed since the last recording. */
    var dirty = true
    private var picture: Picture? = null
    private var size = 0L
    private var unit = 0f
    private var shownSince = 0L
    private var frame = 0
    private var now = 0L
    /** Take everything as it is: first picture, or the size was changed by hand. */
    private var settle = true
    private var recording = false
    private var busy = false
    private val rolls = HashMap<String, Roll>()
    private val slots = HashMap<Long, Slot>()
    private class Glide(var from: FloatArray, var to: FloatArray, var since: Long, var frame: Int)
    private val glides = HashMap<String, Glide>()
    /** The pick of the player. A new one clicks into place once, wherever it is drawn first within a moment. */
    var ownPick: String? = null
        set(v) { if (v != field) { field = v; ownSince = if (v == null) 0L else SystemClock.uptimeMillis() } }
    private var ownSince = 0L
    private val rises = HashMap<String, Slot>()
    /** Set while something is drawn that moves as a whole: its parts are then known by name instead of by place. */
    var part: String? = null
    /** Whose texts are being drawn: those of another suggestion at the same place are not the old version of these. */
    var owner = 0
    private val next = Runnable { repeat() }
    private val enabled get() = allowed() && view.isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()

    /** The window appears, or appears elsewhere: fade in, without a trace of what it showed before. */
    fun enter() {
        forget()
        shownSince = SystemClock.uptimeMillis()
    }

    private fun forget() {
        picture = null
        settle = true
        rolls.clear()
        slots.clear()
        glides.clear()
        rises.clear()
        dirty = true
    }

    /** Draws the whole area of [w]×[h] px; [unit] = px per layout unit. */
    fun play(canvas: Canvas, w: Int, h: Int, unit: Float, draw: (Canvas) -> Unit) {
        if (!enabled || w <= 0 || h <= 0) { forget(); draw(canvas); return }
        val s = w.toLong() shl 32 or h.toLong()
        if (dirty || picture == null || s != size) {
            if (unit != this.unit) forget()
            this.unit = unit
            size = s
            dirty = false
            now = SystemClock.uptimeMillis()
            frame++
            busy = false
            recording = true
            picture = Picture().also { p -> draw(p.beginRecording(w, h)); p.endRecording() }
            recording = false
            settle = false
            slots.values.removeAll { it.frame != frame }
            glides.values.removeAll { it.frame != frame }
            rises.values.removeAll { it.frame != frame }
            if (busy) again(redraw)
        }
        fadeIn(canvas) { picture!!.draw(canvas) }
    }

    /** The window as a whole while it appears. */
    fun fadeIn(canvas: Canvas, draw: () -> Unit) {
        val a = if (enabled) .8f + .2f * ease((SystemClock.uptimeMillis() - shownSince) / APPEAR_MS) else 1f
        if (a >= 1f) { draw(); return }
        again(next)
        canvas.saveLayerAlpha(null, (a * 255).toInt())
        draw()
        canvas.restore()
    }

    val moving get() = recording

    /** Position, size and so on of the thing called [id], on its way to [to]; it comes from [enter] when it is new. */
    fun glide(id: String, to: FloatArray, enter: FloatArray = to): FloatArray {
        if (!recording) return to
        val g = glides.getOrPut(id) {
            val still = settle || enter.contentEquals(to)
            Glide(if (still) to else enter, to, if (still) now - GLIDE_MS.toLong() else now, frame)
        }
        if (!g.to.contentEquals(to)) { g.from = at(g); g.to = to; g.since = now }
        g.frame = frame
        if (now - g.since < GLIDE_MS) busy = true
        return at(g)
    }

    /** 0…1 for the [n]-th part of a chart that has just come up, each a little after the one before; 1 when it stands. */
    fun rise(id: String, n: Int = 0): Float {
        if (!recording) return 1f
        val s = rises.getOrPut(id) { Slot(id, frame).also { it.since = if (settle) 0L else now } }
        s.frame = frame
        val t = (now - s.since - n * RISE_STEP_MS) / RISE_MS
        if (t >= 1f) return 1f
        busy = true
        return ease(t)
    }

    /** Not there yet. */
    fun onTheWay(id: String) = glides[id]?.let { now - it.since < GLIDE_MS } == true

    private fun at(g: Glide): FloatArray {
        val e = ease((now - g.since) / GLIDE_MS)
        if (e >= 1f) return g.to // exactly there, without a rounding rest
        return FloatArray(g.to.size) { g.from[it] + (g.to[it] - g.from[it]) * e }
    }

    /** A chance on its way from the last value to [to]. */
    fun roll(id: String, to: Int): Int {
        if (!recording) return to
        val r = rolls.getOrPut(id) { Roll(to.toFloat(), to, now - ROLL_MS.toLong()) }
        if (r.to != to) { r.from = at(r); r.to = to; r.since = now }
        if (now - r.since < ROLL_MS) busy = true
        return at(r).roundToInt()
    }

    private fun at(r: Roll) = r.from + (r.to - r.from) * ease((now - r.since) / ROLL_MS)
    private fun ease(t: Float): Float { val u = 1f - t.coerceIn(0f, 1f); return 1f - u * u * u }

    private fun id(kind: Int, x: Float, y: Float, unit: Float) =
        part?.let { (kind + 8L shl 48) or (it.hashCode().toLong() and 0xFFFFFFFFL) } ?: (((owner and 0x7FF).toLong() shl 52) or (kind.toLong() shl 48) or (((x / unit).roundToInt() + 100_000).toLong() shl 24) or ((y / unit).roundToInt() + 100_000).toLong())

    /** The slot at this place, or null when [value] is to be drawn as it is. */
    private fun slot(kind: Int, x: Float, y: Float, unit: Float, value: Any): Slot? {
        if (!recording) return null
        val id = id(kind, x, y, unit)
        val slot = slots.getOrPut(id) {
            Slot(value, frame).also { it.since = if (settle) now - IN_MS.toLong() else now }
        }
        if (slot.value != value) {
            if (slot.frame == frame) return null
            slot.since = now
            slot.value = value
            slot.landAt = 0L
        }
        slot.frame = frame
        if (now - slot.since >= IN_MS) return null
        busy = true
        return slot
    }

    /** Like [Canvas.drawText]; [unit] = px per layout unit of the canvas. */
    fun text(canvas: Canvas, s: String, x: Float, y: Float, paint: Paint, unit: Float) {
        val slot = slot(0, x, y, unit, if (part != null) s else s to paint.color)
        if (slot == null) { canvas.drawText(s, x, y, paint); return }
        val progress = ease((now - slot.since) / IN_MS)
        val alpha = paint.alpha
        paint.alpha = (alpha * (.8f + .2f * progress)).roundToInt()
        canvas.drawText(s, x, y + (1f - progress) * 2f * unit, paint)
        paint.alpha = alpha
    }

    fun <T : Any> figure(value: T, x: Float, y: Float, unit: Float, draw: (T, Float) -> Unit) {
        val slot = slot(2, x, y, unit, value)
        draw(value, if (slot == null) 1f else .8f + .2f * ease((now - slot.since) / IN_MS))
    }

    /** A portrait that fills its frame, which the caller has clipped. */
    fun portrait(canvas: Canvas, bmp: Bitmap, place: Place, unit: Float, alpha: Int = 255) {
        val r = place.r
        val slot = slot(1, r.centerX(), r.centerY(), unit, bmp)
        slots[id(1, r.centerX(), r.centerY(), unit)]?.takeIf { recording && it.value === bmp }?.let { s ->
            s.place = place
            if (place.own && ownSince > 0L) {
                if (!settle && now - ownSince < 2_000L) s.landAt = now
                ownSince = 0L
            }
        }
        if (slot == null) { cover(canvas, bmp, r, place.focus, alpha); return }
        val progress = ease((now - slot.since) / IN_MS)
        val zoom = 1f + .07f * (1f - progress)
        canvas.save()
        canvas.scale(zoom, zoom, r.centerX(), r.centerY())
        cover(canvas, bmp, r, place.focus, alpha)
        canvas.restore()
    }

    /** A bright frame opens around the own pick once it is locked. */
    fun landing(canvas: Canvas, unit: Float) {
        if (!recording) return
        for (s in slots.values) {
            val p = s.place ?: continue
            if (s.landAt == 0L || s.frame != frame || !p.own) continue
            val t = (now - s.landAt) / LANDING_MS
            if (t >= 1f) { s.landAt = 0L; continue }
            busy = true
            if (t < 0f) continue
            val out = 5f * unit * ease(t)
            ring.strokeWidth = 2.5f * unit * (1f - t) + .5f * unit
            ring.alpha = (255 * (1f - t)).toInt()
            canvas.drawPath(shape(RectF(p.r.left - out, p.r.top - out, p.r.right + out, p.r.bottom + out), p.radius + out, p.skew), ring)
        }
    }

    private fun shape(r: RectF, radius: Float, skew: Float) = Path().apply {
        if (skew < 1f) addRoundRect(r, radius, radius, Path.Direction.CW) else {
            moveTo(r.left + skew, r.top)
            lineTo(r.right, r.top)
            lineTo(r.right - skew, r.bottom)
            lineTo(r.left, r.bottom)
            close()
        }
    }

    private fun cover(canvas: Canvas, bmp: Bitmap, r: RectF, focus: Float, alpha: Int) {
        val k = maxOf(r.width() / bmp.width, r.height() / bmp.height)
        val w = bmp.width * k
        val h = bmp.height * k
        val x = r.left - (w - r.width()) / 2f
        val y = r.top - (h - r.height()) * focus
        image.alpha = alpha
        canvas.drawBitmap(bmp, null, RectF(x, y, x + w, y + h), image)
    }

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt() }
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private fun again(r: Runnable) {
        view.removeCallbacks(r)
        view.postOnAnimation(r)
    }

    companion object {
        const val IN_MS = 140f
        const val GLIDE_MS = 220f
        const val APPEAR_MS = 150f
        const val ROLL_MS = 200f
        const val RISE_MS = 520f
        const val RISE_STEP_MS = 70L
        const val LANDING_MS = 420f
    }
}
