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
 * Movement of the floating window. Only what changes moves: at each place a text first leaves, then the next one comes
 * in from slightly below, so two texts never lie on top of each other; the next portrait slides over the old one inside its frame; chances
 * count. A brawler that was already there and only changes places (second suggestion becomes the first, the suggestion is
 * picked) travels from the old place to the new one. Everything else stands still. One recorded picture serves all windows of a look, so they stay in step and a
 * frame costs the same with one window or with ten.
 * Stands still when animations are switched off in Android or in our settings, and wherever the view is only drawn as a picture.
 */
internal class HudMotion(private val view: View, private val repeat: () -> Unit, private val redraw: Runnable, private val allowed: () -> Boolean) {
    private class Roll(var from: Float, var to: Int, var since: Long)
    /** Frame of a portrait: corners, slant (px the upper edge lies further right), part of the picture. */
    class Place(val r: RectF, val radius: Float = 0f, val skew: Float = 0f, val focus: Float = .5f, remark: Boolean = false, val own: Boolean = false) {
        val area get() = r.width() * r.height()
        /** Reply and counter (small circles, tabs) are remarks about a brawler, not a suggestion or a pick: they do not travel. */
        val stays = remark || radius >= r.width() * .45f
    }

    private class Slot(var value: Any, var frame: Int) {
        var old: Any? = null
        var paint: Paint? = null
        var oldPaint: Paint? = null
        var since = 0L
        /** Recording in which it got its value. */
        var changed = -1
        var place: Place? = null
        var oldPlace: Place? = null
        /** The own pick clicks into place at this moment. */
        var landAt = 0L
        /** Its portrait travels here from this place. */
        var from: Place? = null
        val time get() = if (from != null) FLY_MS else OUT_MS + IN_MS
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
    /** Off while the look consists of windows with gaps between them. */
    var travels = true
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
            if (travels) findTravels()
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
        val a = if (enabled) ease((SystemClock.uptimeMillis() - shownSince) / APPEAR_MS) else 1f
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
        val g = glides.getOrPut(id) { Glide(if (settle) to else enter, to, now, frame) }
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
    private fun slot(kind: Int, x: Float, y: Float, unit: Float, value: Any, paint: Paint?): Slot? {
        if (!recording) return null
        val id = id(kind, x, y, unit)
        val s = slots[id]
        if (s == null) {
            slots[id] = Slot(value, frame).also { it.since = if (settle) 0L else now - OUT_MS.toLong(); if (!settle) it.changed = frame; it.paint = paint?.let(::Paint) }
        } else if (s.value != value) {
            // Twice in one picture at the same place: not a change.
            if (s.frame == frame) return null
            // While the old one still leaves, only what follows is another one.
            if (now - s.since >= OUT_MS || s.old == null) { s.old = s.value; s.oldPaint = s.paint; s.since = now }
            s.oldPlace = s.place
            s.from = null
            s.changed = frame
            s.value = value
            s.paint = paint?.let(::Paint)
            s.frame = frame
        } else s.frame = frame
        val it = slots[id]!!
        if (now - it.since >= it.time) { it.old = null; it.oldPaint = null; it.from = null; return null }
        busy = true
        return it
    }

    /** Like [Canvas.drawText]; [unit] = px per layout unit of the canvas. */
    fun text(canvas: Canvas, s: String, x: Float, y: Float, paint: Paint, unit: Float) {
        val slot = slot(0, x, y, unit, if (part != null) s to 0 else s to paint.color, paint)
        if (slot == null) { canvas.drawText(s, x, y, paint); return }
        val t = (now - slot.since).toFloat()
        if (t < OUT_MS) {
            val p = (if (part != null) paint else slot.oldPaint) ?: return
            if (slot.old == null) return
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

    /** A figure without a frame: the old one leaves, then the next one comes. */
    fun <T : Any> figure(value: T, x: Float, y: Float, unit: Float, draw: (T, Float) -> Unit) {
        val slot = slot(2, x, y, unit, value, null)
        if (slot == null) { draw(value, 1f); return }
        @Suppress("UNCHECKED_CAST")
        val old = slot.old as T?
        val t = (now - slot.since).toFloat()
        if (t < OUT_MS) old?.let { draw(it, 1f - t / OUT_MS) } else draw(value, ease((t - OUT_MS) / IN_MS))
    }

    /** A portrait that fills its frame, which the caller has clipped. */
    fun portrait(canvas: Canvas, bmp: Bitmap, place: Place, unit: Float, alpha: Int = 255) {
        val r = place.r
        val slot = slot(1, r.centerX(), r.centerY(), unit, bmp, null)
        slots[id(1, r.centerX(), r.centerY(), unit)]?.takeIf { recording && it.value === bmp }?.let { s ->
            s.place = place
            if (place.own && ownSince > 0L) {
                // It may still be on its way here.
                if (!settle && now - ownSince < 2_000L) s.landAt = now + if (s.changed == frame) (FLY_MS * LAND).toLong() else 0L
                ownSince = 0L
            }
        }
        if (slot == null) { cover(canvas, bmp, r, place.focus, alpha); return }
        val old = slot.old as Bitmap?
        val t = (now - slot.since).toFloat()
        if (slot.from != null) {
            // The traveller is drawn on top of everything; near the end it hands over to the picture here.
            if (t >= FLY_MS * LAND) cover(canvas, bmp, r, place.focus, alpha) else if (old != null) cover(canvas, old, r, place.focus, alpha)
            return
        }
        val e = ease(t / (OUT_MS + IN_MS))
        if (old == null) { cover(canvas, bmp, r, place.focus, (alpha * e).toInt()); return }
        cover(canvas, old, r, place.focus, alpha)
        val at = RectF(r).apply { offset(0f, (1f - e) * r.height()) }
        canvas.save()
        canvas.clipRect(at)
        cover(canvas, bmp, at, place.focus, alpha)
        canvas.restore()
    }

    /** After a recording: which portraits did not come and go but changed their place? */
    private fun findTravels() {
        if (settle) return
        val gone = slots.values.mapNotNull { s ->
            val b = (if (s.frame != frame) s.value else if (s.changed == frame) s.old else null) as? Bitmap ?: return@mapNotNull null
            val p = (if (s.frame != frame) s.place else s.oldPlace)?.takeIf { !it.stays } ?: return@mapNotNull null
            Triple(s, b, p)
        }.sortedByDescending { it.third.area }.toMutableList()
        for (to in slots.values.filter { it.frame == frame && it.changed == frame && it.place?.stays == false }.sortedByDescending { it.place!!.area }) {
            val from = gone.firstOrNull { it.second === to.value && it.first !== to } ?: continue
            gone.remove(from)
            to.from = from.third
            to.since = now
            // It has left its old place: nothing of it stays there.
            if (from.first.frame == frame && from.first.old === from.second) from.first.old = null
            busy = true
        }
    }

    /** The portraits on their way, above everything else; to be called at the end of the drawing. */
    fun travellers(canvas: Canvas, unit: Float, edge: Int) {
        if (!recording) return
        landing(canvas, unit)
        for (s in slots.values) {
            val a = s.from ?: continue
            val b = s.place ?: continue
            if (s.frame != frame) continue
            val t = (now - s.since) / FLY_MS
            if (t >= 1f) continue
            val e = ease(t)
            fun mix(x: Float, y: Float) = x + (y - x) * e
            val r = RectF(mix(a.r.left, b.r.left), mix(a.r.top, b.r.top), mix(a.r.right, b.r.right), mix(a.r.bottom, b.r.bottom))
            val alpha = (255 * (1f - (t - LAND) / (1f - LAND)).coerceIn(0f, 1f)).toInt()
            // One layer: rim and portrait fade as one, nothing dark shines through.
            canvas.saveLayerAlpha(null, alpha)
            val radius = mix(a.radius, b.radius)
            val skew = mix(a.skew, b.skew)
            brush.color = edge
            val rim = 1.5f * unit
            canvas.drawPath(shape(RectF(r.left - rim, r.top - rim, r.right + rim, r.bottom + rim), radius + rim, skew), brush)
            canvas.clipPath(shape(r, radius, skew))
            cover(canvas, s.value as Bitmap, r, mix(a.focus, b.focus), 255)
            canvas.restore()
        }
    }

    /** A bright frame opens around the own pick and is gone again: it counts now. */
    private fun landing(canvas: Canvas, unit: Float) {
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

    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt() }
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private fun again(r: Runnable) {
        view.removeCallbacks(r)
        view.postOnAnimation(r)
    }

    companion object {
        const val OUT_MS = 80f
        const val IN_MS = 200f
        const val GLIDE_MS = 380f
        const val FLY_MS = 380f
        /** From here on the portrait lies in its new frame and the traveller fades. */
        const val LAND = .7f
        const val APPEAR_MS = 220f
        const val ROLL_MS = 450f
        const val RISE_MS = 520f
        const val RISE_STEP_MS = 70L
        const val LANDING_MS = 420f
    }
}
