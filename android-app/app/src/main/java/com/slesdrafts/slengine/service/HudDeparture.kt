package com.slesdrafts.slengine.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import androidx.core.animation.doOnEnd
import com.slesdrafts.slengine.R
import kotlin.math.cos
import kotlin.math.sin

/** One non-interactive drawing for the whole exit, even when the HUD has separate windows. */
@SuppressLint("ViewConstructor")
internal class HudDeparture private constructor(
    context: Context,
    screen: Point,
    private val bounds: Rect,
    grip: Rect,
    private val hud: Picture
) : View(context) {
    private val poses = BitmapFactory.decodeResource(resources, R.drawable.pip_exit)
    private val origin = IntArray(2)
    private val size = minOf(80f * resources.displayMetrics.density, screen.y * .22f, screen.x * .22f)
    private val screenHeight = screen.y.toFloat()
    private val direction = if (bounds.centerX() >= screen.x / 2) 1f else -1f
    private val edge = if (direction > 0) screen.x.toFloat() else 0f
    private val pinX = grip.exactCenterX() + direction * (grip.width() * .5f - minOf(size * .25f, grip.width() * .3f))
    private val vertical = if (grip.centerY() < screen.y / 2) 1f else -1f
    private val pinY = grip.exactCenterY() + vertical * (grip.height() * .5f - minOf(size * .11f, grip.height() * .25f))
    private val dockX = (pinX - direction * size * 1.05f).coerceIn(size * .66f, screen.x - size * .66f)
    private val dockY = (pinY + vertical * size * .71f).coerceIn(size * .62f, screen.y - size * .62f)
    private val outside = edge + direction * size * .6f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val cord = Path()
    private val spark = Path().apply {
        for (i in 0 until 12) {
            val angle = i * Math.PI / 6
            val r = if (i % 2 == 0) 1f else .45f
            val x = r * cos(angle).toFloat()
            val y = r * sin(angle).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    private val src = Rect()
    private val dst = RectF()
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = DURATION_MS
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
    }

    fun play(wm: WindowManager, base: WindowManager.LayoutParams, opacity: Float, finished: () -> Unit) {
        val params = WindowManager.LayoutParams().apply {
            copyFrom(base)
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            width = WindowManager.LayoutParams.MATCH_PARENT
            height = WindowManager.LayoutParams.MATCH_PARENT
            alpha = opacity
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        // Hardware canvases only support Picture playback from API 28.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) setLayerType(LAYER_TYPE_SOFTWARE, null)
        wm.addView(this, params)
        animator.doOnEnd { finished() }
        animator.start()
    }

    fun dismiss(wm: WindowManager) {
        animator.removeAllListeners()
        animator.cancel()
        runCatching { wm.removeViewImmediate(this) }
    }

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(origin)
        canvas.save()
        canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
        drawAt(canvas, animator.animatedFraction)
        canvas.restore()
    }

    private fun smooth(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    internal fun drawAt(canvas: Canvas, t: Float) {
        if (t >= 1f) return
        val remaining = 1f - (t / .36f).coerceAtMost(1f)
        val arrive = 1f - remaining * remaining * remaining
        val hook = smooth((t - .25f) / .13f)
        val tug = smooth((t - .43f) / .15f)
        val fly = ((t - .58f) / .42f).coerceAtLeast(0f)
        val pull = fly * fly * fly
        val squash = smooth((t - .30f) / .1f) - smooth((t - .43f) / .12f)
        val arc = sin(arrive * Math.PI).toFloat()
        // Wind up inwards, then let the hook trail the mascot as the cord tightens.
        val slack = size * .53f * tug
        val travel = outside - pinX + direction * bounds.width() * .08f
        val pin = pinX - direction * (slack + size * .08f * squash) + (travel + direction * slack) * pull
        val lift = pinY + vertical * size * (.07f * squash + .17f * tug + .2f * pull)
        val lead = smooth((t - .84f) / .15f) * size * .8f
        val x = outside + (dockX - outside) * arrive + direction * size * .24f * tug +
            (travel + direction * slack + pinX - dockX) * pull + direction * lead
        val y = (dockY + vertical * size * (.36f * arc - .12f * squash + .15f * tug + .12f * pull))
            .coerceIn(size * .5f, screenHeight - size * .5f)
        val scale = 1f - .94f * smooth(fly)
        canvas.save()
        canvas.translate(pin, lift)
        canvas.rotate(vertical * direction * (3f * tug + 7f * fly))
        canvas.scale(scale * (1f + .04f * squash), scale * (1f - .08f * squash))
        canvas.translate(bounds.left - pinX, bounds.top - pinY)
        hud.draw(canvas)
        canvas.restore()

        val tilt = direction * (14f * (1f - arrive) + 9f * arc - 16f * tug)
        val tall = 1f - .18f * squash + .08f * tug
        if (hook > 0f) {
            val angle = Math.toRadians(tilt.toDouble())
            // Wind the cord from the antenna for a high HUD and the lower ring for a low one.
            val anchorX = if (vertical > 0) -direction * size * .05f else 0f
            val anchorY = if (vertical > 0) -size * .36f * tall else size * .31f * tall
            val c = cos(angle).toFloat()
            val s = sin(angle).toFloat()
            val startX = x + anchorX * c - anchorY * s
            val startY = y + anchorX * s + anchorY * c
            val tipX = startX + (pin - startX) * hook
            val tipY = startY + (lift - startY) * hook
            cord.rewind()
            cord.moveTo(startX, startY)
            cord.quadTo((startX + tipX) / 2f + direction * size * .36f * (1f - tug),
                (startY + tipY) / 2f + size * .4f * (1f - tug), tipX, tipY)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = size * .045f
            paint.color = 0xff302033.toInt()
            canvas.drawPath(cord, paint)
            paint.strokeWidth = size * .024f
            paint.color = 0xffffcc4d.toInt()
            canvas.drawPath(cord, paint)
            paint.style = Paint.Style.FILL
            canvas.drawCircle(tipX, tipY, size * .052f, paint)
            if (t >= .37f && t <= .56f) {
                val flash = (t - .37f) / .19f
                val radius = size * .26f * sin(flash * Math.PI).toFloat()
                canvas.save()
                canvas.translate(tipX, tipY)
                canvas.rotate(35f * flash)
                canvas.scale(radius, radius)
                paint.color = 0xff1b1032.toInt()
                canvas.drawPath(spark, paint)
                canvas.scale(.77f, .77f)
                paint.color = 0xffffce16.toInt()
                canvas.drawPath(spark, paint)
                paint.color = 0xffffffff.toInt()
                canvas.drawCircle(0f, 0f, .39f, paint)
                canvas.restore()
            }
        }
        val index = poseStarts.indexOfLast { it <= t }
        val side = poses.width / 4
        val left = index % 4 * side
        val top = index / 4 * side
        src.set(left, top, left + side, top + side)
        dst.set(-size / 2, -size / 2, size / 2, size / 2)
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(tilt)
        canvas.scale(direction * (1f + .12f * squash), tall)
        canvas.drawBitmap(poses, src, dst, paint)
        canvas.restore()
    }

    companion object {
        const val DURATION_MS = 2_000L
        // 4x4 atlas: approach, blink, gasp, grit and sweat at the hook,
        // three spiral-eyed mouth shapes during the pull, smile and wink.
        private val poseStarts = floatArrayOf(
            0f, .06f, .13f, .18f, .22f, .28f, .37f, .42f,
            .46f, .52f, .57f, .64f, .69f, .76f, .83f, .90f
        )

        fun allowed(reduceMotion: Boolean, hot: Boolean) =
            !reduceMotion && !hot && ValueAnimator.areAnimatorsEnabled()

        /** Record only our own views, never pixels from the game. */
        fun capture(parts: List<View>, screen: Point): HudDeparture {
            val location = IntArray(2)
            val bounds = Rect()
            val rects = parts.map { v ->
                v.getLocationOnScreen(location)
                Rect(location[0], location[1], location[0] + v.width, location[1] + v.height).also { bounds.union(it) }
            }
            val grip = rects.maxBy { it.width() * it.height() }
            require(!bounds.isEmpty)
            val picture = Picture()
            val c = picture.beginRecording(bounds.width(), bounds.height())
            parts.forEachIndexed { i, v ->
                c.save()
                c.translate((rects[i].left - bounds.left).toFloat(), (rects[i].top - bounds.top).toFloat())
                c.clipRect(0, 0, v.width, v.height)
                v.draw(c)
                c.restore()
            }
            picture.endRecording()
            return HudDeparture(parts.first().context, screen, bounds, grip, picture)
        }
    }
}
