package com.slesdrafts.slengine

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Floating Slengine window above Brawl Stars (Android "display over other apps").
 * Expanded: draggable card with the Slengine page. Collapsed: small bubble at the edge.
 */
class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var panel: View? = null
    private var bubble: View? = null
    private var webView: WebView? = null
    private lateinit var panelParams: WindowManager.LayoutParams
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private var large = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startAsForeground()
        createPanel()
        createBubble()
        showPanel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        // Started again from the app: bring the window back.
        showPanel()
        return START_STICKY
    }

    override fun onDestroy() {
        panel?.let { if (it.isAttachedToWindow) windowManager.removeView(it) }
        bubble?.let { if (it.isAttachedToWindow) windowManager.removeView(it) }
        webView?.destroy()
        super.onDestroy()
    }

    // ── Foreground notification (keeps the window alive while you play) ──

    private fun startAsForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Schwebendes Fenster", NotificationManager.IMPORTANCE_LOW)
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_slengine)
            .setContentTitle("Slengine schwebt")
            .setContentText("Tippe auf Beenden, um das Fenster zu schließen.")
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "Beenden", stopIntent).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ── Expanded panel ──

    @SuppressLint("ClickableViewAccessibility")
    private fun createPanel() {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(SlengineWeb.SURFACE, dp(14), Color.parseColor("#33FFFFFF"))
            clipToOutline = true
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(6), dp(6))
            setBackgroundColor(Color.parseColor("#141416"))
        }
        val title = TextView(this).apply {
            text = "Slengine"
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
        }
        header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(headerButton("Größe") { toggleSize() })
        header.addView(headerButton("Einklappen") { showBubble() })
        header.addView(headerButton("Schließen") { stopSelf() })

        val web = SlengineWeb.create(this, inOverlay = true).also { webView = it }
        web.loadUrl(SlengineWeb.HOME_URL)

        card.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        panel = card

        panelParams = WindowManager.LayoutParams(
            0, 0,
            overlayType(),
            // Touches outside the card go to the game; the card itself can take keyboard input.
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(40)
        }
        applySize()
        makeDraggable(header, panelParams) { panel }
    }

    private fun toggleSize() {
        large = !large
        applySize()
        panel?.let { if (it.isAttachedToWindow) windowManager.updateViewLayout(it, panelParams) }
    }

    private fun applySize() {
        val dm = resources.displayMetrics
        val landscape = dm.widthPixels > dm.heightPixels
        if (large) {
            panelParams.width = (dm.widthPixels * (if (landscape) 0.62 else 0.94)).toInt()
            panelParams.height = (dm.heightPixels * (if (landscape) 0.86 else 0.70)).toInt()
        } else {
            panelParams.width = (dm.widthPixels * (if (landscape) 0.40 else 0.90)).toInt()
            panelParams.height = (dm.heightPixels * (if (landscape) 0.62 else 0.45)).toInt()
        }
    }

    // ── Collapsed bubble ──

    @SuppressLint("ClickableViewAccessibility")
    private fun createBubble() {
        val size = dp(52)
        val dot = TextView(this).apply {
            text = "S"
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(SlengineWeb.GREEN)
                setStroke(dp(2), Color.parseColor("#0A0A0A"))
            }
        }
        bubble = FrameLayout(this).apply { addView(dot, FrameLayout.LayoutParams(size, size)) }
        bubbleParams = WindowManager.LayoutParams(
            size, size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8)
            y = dp(120)
        }
        makeDraggable(dot, bubbleParams, onTap = { showPanel() }) { bubble }
    }

    private fun showPanel() {
        bubble?.let { if (it.isAttachedToWindow) windowManager.removeView(it) }
        panel?.let { if (!it.isAttachedToWindow) windowManager.addView(it, panelParams) }
    }

    private fun showBubble() {
        panel?.let { if (it.isAttachedToWindow) windowManager.removeView(it) }
        bubble?.let { if (!it.isAttachedToWindow) windowManager.addView(it, bubbleParams) }
    }

    // ── Helpers ──

    @SuppressLint("ClickableViewAccessibility")
    private fun makeDraggable(
        handle: View,
        params: WindowManager.LayoutParams,
        onTap: (() -> Unit)? = null,
        target: () -> View?
    ) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) moved = true
                    params.x = startX + dx.toInt()
                    params.y = startY + dy.toInt()
                    target()?.let { if (it.isAttachedToWindow) windowManager.updateViewLayout(it, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap?.invoke()
                    true
                }
                else -> false
            }
        }
    }

    private fun headerButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.parseColor("#E4E4E7"))
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = rounded(Color.parseColor("#26262A"), dp(8), null)
        setOnClickListener { onClick() }
    }.also { btn ->
        btn.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(6) }
    }

    private fun rounded(fill: Int, radius: Int, stroke: Int?): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radius.toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun overlayType(): Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val CHANNEL_ID = "slengine_overlay"
        private const val NOTIFICATION_ID = 47
        const val ACTION_STOP = "com.slesdrafts.slengine.STOP_OVERLAY"
    }
}
