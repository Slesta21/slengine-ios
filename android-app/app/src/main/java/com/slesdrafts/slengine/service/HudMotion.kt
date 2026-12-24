package com.slesdrafts.slengine.service

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Picture
import android.os.SystemClock
import android.view.View
import kotlin.math.roundToInt

/**
 * Movement of the floating window. Only what changes moves: at each place a text first leaves, then the next one comes
 * in from slightly below, so two texts never lie on top of each other; the next portrait slides over the old one inside its frame; chances
 * count. Everything else stands still. One recorded picture serves all windows of a look, so they stay in step and a
 * frame costs the same with one window or with ten.
 * Stands still when animations are switched off in Android, and wherever the view is only drawn as a picture.
 */
internal class HudMotion(private val view: View, private val repeat: () -> Unit, private val redraw: Runnable) {
    private class Roll(var from: Float, var to: Int, var since: Long)
    private class Slot(var value: Any, var frame: Int) {
        var old: Any? = null
        var paint: Paint? = null
        var oldPaint: Paint? = null
        var since = 0L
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
    private val next = Runnable { repeat() }
    private val enabled get() = view.isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()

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
            if (busy) again(redraw)
        }
        fadeIn(canvas) { picture!!.draw(canvas) }
    }

    /** The window as a whole while it appears. */
    fun fadeIn(canvas: Canvas, draw: () -> Unit) {
        val a = if (enabled) ease((SystemClock.uptimeMillis() - shownSince) / APPEAR_MS) else 1f
        if (a >= 1f) { draw(); return }
        again(next)
        canvas.saveLayerAlpha(null, (a * 255).toInt())
        draw()
        canvas.restore()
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

    /** The slot at this place, or null when [value] is to be drawn as it is. */
    private fun slot(kind: Int, x: Float, y: Float, unit: Float, value: Any, paint: Paint?): Slot? {
        if (!recording) return null
        val id = (kind.toLong() shl 48) or (((x / unit).roundToInt() + 100_000).toLong() shl 24) or ((y / unit).roundToInt() + 100_000).toLong()
        val s = slots[id]
        if (s == null) {
            slots[id] = Slot(value, frame).also { it.since = if (settle) 0L else now - OUT_MS.toLong(); it.paint = paint?.let(::Paint) }
        } else if (s.value != value) {
            // Twice in one picture at the same place: not a change.
            if (s.frame == frame) return null
            // While the old one still leaves, only what follows is another one.
            if (now - s.since >= OUT_MS || s.old == null) { s.old = s.value; s.oldPaint = s.paint; s.since = now }
            s.value = value
            s.paint = paint?.let(::Paint)
            s.frame = frame
        } else s.frame = frame
        val it = slots[id]!!
        if (now - it.since >= OUT_MS + IN_MS) { it.old = null; it.oldPaint = null; return null }
        busy = true
        return it
    }

    /** Like [Canvas.drawText]; [unit] = px per layout unit of the canvas. */
    fun text(canvas: Canvas, s: String, x: Float, y: Float, paint: Paint, unit: Float) {
        val slot = slot(0, x, y, unit, s to paint.color, paint)
        if (slot == null) { canvas.drawText(s, x, y, paint); return }
        val t = (now - slot.since).toFloat()
        if (t < OUT_MS) {
            val p = slot.oldPaint ?: return
            val color = p.color
            p.alpha = (p.alpha * (1f - t / OUT_MS)).toInt()
            canvas.drawText((slot.old as Pair<*, *>).first as String, x, y, p)
            p.color = color
        } else {
            val e = ease((t - OUT_MS) / IN_MS)
            val color = paint.color
            paint.alpha = (paint.alpha * e).toInt()
            canvas.drawText(s, x, y + (1f - e) * 5f * unit, paint)
            paint.color = color
        }
    }

    /**
     * A picture at a fixed place; [draw] gets what to draw, its opacity and how far below its place it still is (1 = its
     * whole height). [solid]: it fills its frame, so the next one slides over the old one.
     */
    fun <T : Any> image(value: T, x: Float, y: Float, unit: Float, solid: Boolean = true, draw: (T, Float, Float) -> Unit) {
        val slot = slot(if (solid) 1 else 2, x, y, unit, value, null)
        if (slot == null) { draw(value, 1f, 0f); return }
        @Suppress("UNCHECKED_CAST")
        val old = slot.old as T?
        val t = (now - slot.since).toFloat()
        if (solid) {
            val e = ease(t / (OUT_MS + IN_MS))
            if (old != null) { draw(old, 1f, 0f); draw(value, 1f, 1f - e) } else draw(value, e, 0f)
        } else if (t < OUT_MS) old?.let { draw(it, 1f - t / OUT_MS, 0f) } else draw(value, ease((t - OUT_MS) / IN_MS), 0f)
    }

    private fun again(r: Runnable) {
        view.removeCallbacks(r)
        view.postOnAnimation(r)
    }

    companion object {
        const val OUT_MS = 80f
        const val IN_MS = 200f
        const val APPEAR_MS = 220f
        const val ROLL_MS = 450f
    }
}
