package com.slesdrafts.slengine.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.slesdrafts.slengine.live.LiveStatus
import com.slesdrafts.slengine.ui.KlarTheme
import kotlin.math.abs

/**
 * Canvas renderer of the floating window, "Klar" style: one flat card, hairline border,
 * no gradients, vector glyphs only. Drag anywhere to move, tap to switch full/compact,
 * tap the X to end live recognition, tap the chevron (or drag the card past the left edge) to tuck it
 * away into a slim tab at the screen edge – like stashing the iPad picture-in-picture window.
 * Tapping the tab brings the card back; the tab can be dragged up and down the edge.
 */
class OverlayRenderer(context: Context) : View(context) {

    var status: LiveStatus = LiveStatus.IDLE
        set(value) {
            field = value
            invalidate()
        }

    var compact = false
        private set

    /** Tucked into the left screen edge (iPad PiP "stash"). */
    var stashed = false
        set(value) {
            field = value
            invalidate()
        }

    var onDrag: ((Float, Float) -> Unit)? = null
    var onClose: (() -> Unit)? = null
    var onToggleSize: (() -> Unit)? = null
    var onStash: (() -> Unit)? = null
    var onUnstash: (() -> Unit)? = null
    /** Drag finished; [totalDx] is the horizontal finger travel of the whole gesture. */
    var onDragEnd: ((totalDx: Float) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val card = RectF()
    private val closeHit = RectF()
    private val stashHit = RectF()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * d
    }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * d
        strokeCap = Paint.Cap.ROUND
        color = KlarTheme.TEXT_MUTED
    }
    private val titlePaint = text(13f, KlarTheme.TEXT_PRIMARY, Typeface.DEFAULT_BOLD)
    private val heroPaint = text(16f, KlarTheme.TEXT_PRIMARY, Typeface.create(Typeface.DEFAULT, Typeface.BOLD))
    private val bodyPaint = text(12f, KlarTheme.TEXT_SECONDARY, Typeface.DEFAULT)

    private fun text(sp: Float, color: Int, tf: Typeface) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp * resources.displayMetrics.scaledDensity
        this.color = color
        typeface = tf
    }

    private fun dotColor(): Int = when {
        !status.isActive -> KlarTheme.TEXT_MUTED
        status.isReceivingFrames -> KlarTheme.GREEN
        else -> KlarTheme.YELLOW
    }

    override fun onDraw(canvas: Canvas) {
        if (stashed) {
            drawStashTab(canvas)
            return
        }
        val r = 14f * d
        card.set(0.5f * d, 0.5f * d, width - 0.5f * d, height - 0.5f * d)
        fill.color = KlarTheme.SURFACE
        canvas.drawRoundRect(card, r, r, fill)
        stroke.color = KlarTheme.HAIRLINE_STRONG
        canvas.drawRoundRect(card, r, r, stroke)

        val pad = 12f * d
        val headerMid = if (compact) height / 2f else 20f * d

        // Status dot (vector circle).
        fill.color = dotColor()
        canvas.drawCircle(pad + 4f * d, headerMid, 4f * d, fill)

        // Close glyph (two strokes) at the right edge, with a generous touch target.
        val cx = width - pad - 6f * d
        val s = 5f * d
        canvas.drawLine(cx - s, headerMid - s, cx + s, headerMid + s, glyph)
        canvas.drawLine(cx - s, headerMid + s, cx + s, headerMid - s, glyph)
        closeHit.set(cx - 18f * d, 0f, width.toFloat(), headerMid + 18f * d)

        // Collapse chevron (pointing left, towards the edge it tucks into) next to the X.
        val chx = cx - 26f * d
        drawChevron(canvas, chx, headerMid, 4.5f * d, pointsRight = false)
        stashHit.set(chx - 16f * d, 0f, cx - 12f * d, headerMid + 18f * d)

        val textLeft = pad + 14f * d
        val textRight = chx - 14f * d
        val avail = (textRight - textLeft).coerceAtLeast(0f)

        if (compact) {
            val line = "Slengine · ${status.heroTitle}"
            drawLine(canvas, line, titlePaint, textLeft, headerMid, avail)
            return
        }

        drawLine(canvas, "Slengine", titlePaint, textLeft, headerMid, avail)
        val fullAvail = width - 2 * pad
        val heroColor = if (status.isEvaluating) KlarTheme.GREEN else KlarTheme.TEXT_PRIMARY
        heroPaint.color = heroColor
        drawLine(canvas, status.heroTitle, heroPaint, pad, 48f * d, fullAvail)
        drawLine(canvas, status.text, bodyPaint, pad, 72f * d, fullAvail)
    }

    /** Slim edge tab: flush with the left screen edge, rounded on the right, chevron + status dot. */
    private fun drawStashTab(canvas: Canvas) {
        val r = 10f * d
        // Extend the rect past the left side so only the right corners look rounded.
        card.set(-r, 0.5f * d, width - 0.5f * d, height - 0.5f * d)
        fill.color = KlarTheme.SURFACE
        canvas.drawRoundRect(card, r, r, fill)
        stroke.color = KlarTheme.HAIRLINE_STRONG
        canvas.drawRoundRect(card, r, r, stroke)
        val cx = width / 2f
        drawChevron(canvas, cx, height / 2f - 6f * d, 4.5f * d, pointsRight = true)
        fill.color = dotColor()
        canvas.drawCircle(cx, height / 2f + 12f * d, 3f * d, fill)
    }

    private fun drawChevron(canvas: Canvas, cx: Float, cy: Float, s: Float, pointsRight: Boolean) {
        val dir = if (pointsRight) 1f else -1f
        canvas.drawLine(cx - dir * s * 0.5f, cy - s, cx + dir * s * 0.5f, cy, glyph)
        canvas.drawLine(cx + dir * s * 0.5f, cy, cx - dir * s * 0.5f, cy + s, glyph)
    }

    /** Draws one ellipsized line, vertically centered on [centerY]. */
    private fun drawLine(canvas: Canvas, s: String, p: TextPaint, x: Float, centerY: Float, maxWidth: Float) {
        val fitted = TextUtils.ellipsize(s, p, maxWidth, TextUtils.TruncateAt.END).toString()
        val baseline = centerY - (p.descent() + p.ascent()) / 2f
        canvas.drawText(fitted, x, baseline, p)
    }

    // ── Touch: drag, tap, close ──

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX; downY = event.rawY
                lastX = downX; lastY = downY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && (abs(event.rawX - downX) > touchSlop || abs(event.rawY - downY) > touchSlop)) {
                    dragging = true
                }
                if (dragging) {
                    // The tab only slides along its edge.
                    onDrag?.invoke(if (stashed) 0f else event.rawX - lastX, event.rawY - lastY)
                    lastX = event.rawX; lastY = event.rawY
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    onDragEnd?.invoke(event.rawX - downX)
                } else if (stashed) {
                    onUnstash?.invoke()
                } else {
                    if (stashHit.contains(event.x, event.y)) {
                        onStash?.invoke()
                    } else if (closeHit.contains(event.x, event.y)) {
                        onClose?.invoke()
                    } else {
                        compact = !compact
                        onToggleSize?.invoke()
                        invalidate()
                    }
                }
            }
        }
        return true
    }
}
