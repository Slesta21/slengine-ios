package com.slesdrafts.slengine.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import com.slesdrafts.slengine.MainActivity
import com.slesdrafts.slengine.R
import com.slesdrafts.slengine.live.LiveStatus
import com.slesdrafts.slengine.live.LiveStatusBus
import com.slesdrafts.slengine.overlay.OverlayController
import com.slesdrafts.slengine.vision.RgbaFrame

/**
 * Screen recording for live draft recognition (Android counterpart of
 * `SlengineBroadcast/SampleHandler.swift`).
 *
 * MediaProjection mirrors the screen into an [ImageReader]. Frames arrive on the dedicated
 * `slengine-vision` thread; [FramePacer] lets ~3.5 frames per second through, which are copied
 * into one reused [RgbaFrame]. The floating overlay lives in this same service, so capture,
 * recognition and overlay share one process (no loopback IPC like on iOS).
 */
class ScreenCaptureService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var visionThread: HandlerThread
    private lateinit var visionHandler: Handler

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureSize: CaptureSize? = null
    private var overlay: OverlayController? = null

    // Only touched on the vision thread.
    private val frame = RgbaFrame()
    private val pacer = FramePacer(FramePacer.LIVE_INTERVAL_MS)
    private var framesAnalyzed = 0L
    private var lastStatusPushMs = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // The user ended the recording from the system UI (or the token was revoked).
            mainHandler.post { stopLive() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        visionThread = HandlerThread("slengine-vision", Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
        visionHandler = Handler(visionThread.looper)
        overlay = OverlayController(this) { stopLive() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopLive()
            return START_NOT_STICKY
        }
        if (projection != null) {
            // Already live: just bring the floating window back.
            overlay?.show()
            return START_NOT_STICKY
        }

        // Android 14+: the foreground service must be running before getMediaProjection().
        startAsForeground()

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = if (data != null) runCatching { mpm.getMediaProjection(resultCode, data) }.getOrNull() else null
        if (mp == null) {
            LiveStatusBus.publish(LiveStatus(isActive = false, text = "Bildschirmaufnahme nicht erlaubt"))
            stopLive()
            return START_NOT_STICKY
        }

        projection = mp
        mp.registerCallback(projectionCallback, mainHandler)
        isRunning = true
        try {
            startCapture(mp)
        } catch (e: RuntimeException) {
            Log.e(TAG, "startCapture failed", e)
            LiveStatusBus.publish(LiveStatus(isActive = false, text = "Aufnahme konnte nicht starten"))
            stopLive()
            return START_NOT_STICKY
        }
        overlay?.show()
        LiveStatusBus.publish(LiveStatus.started())
        // A projection token is single-use: never let the system restart us without one.
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.onConfigurationChanged()
        // Rotation: mirror at the new orientation so the analyzer always sees an upright frame.
        if (projection != null) visionHandler.post { resizeCaptureIfNeeded() }
    }

    override fun onDestroy() {
        stopLive()
        visionThread.quitSafely()
        super.onDestroy()
    }

    // ── Capture ──

    private fun currentCaptureSize(): CaptureSize {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val (w, h) = if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
        return CaptureSize.fit(w, h)
    }

    private fun startCapture(mp: MediaProjection) {
        val size = currentCaptureSize()
        val reader = newReader(size)
        imageReader = reader
        captureSize = size
        virtualDisplay = mp.createVirtualDisplay(
            "slengine-capture",
            size.width, size.height, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, visionHandler
        )
    }

    private fun newReader(size: CaptureSize): ImageReader =
        ImageReader.newInstance(size.width, size.height, PixelFormat.RGBA_8888, 2).also { reader ->
            reader.setOnImageAvailableListener({ onImageAvailable(it) }, visionHandler)
        }

    /** Vision thread. */
    private fun resizeCaptureIfNeeded() {
        val vd = virtualDisplay ?: return
        val size = currentCaptureSize()
        if (size == captureSize) return
        val old = imageReader
        val reader = newReader(size)
        vd.resize(size.width, size.height, resources.displayMetrics.densityDpi)
        vd.surface = reader.surface
        imageReader = reader
        captureSize = size
        old?.setOnImageAvailableListener(null, null)
        old?.close()
        pacer.reset()
    }

    /** Vision thread. */
    private fun onImageAvailable(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (e: IllegalStateException) {
            null
        } ?: return
        try {
            if (!pacer.shouldRun(SystemClock.uptimeMillis())) return
            val plane = image.planes[0]
            frame.copyFrom(plane.buffer, image.width, image.height, plane.rowStride, plane.pixelStride)
        } finally {
            image.close()
        }
        analyzeFrame()
    }

    /**
     * Vision thread. Phase 1: proves frames arrive and reports their size and brightness.
     * Draft recognition (`DraftFrameAnalyzer`, `DraftStateTracker`) plugs in here in phase 2.
     */
    private fun analyzeFrame() {
        framesAnalyzed++
        val now = SystemClock.uptimeMillis()
        if (framesAnalyzed > 1 && now - lastStatusPushMs < STATUS_PUSH_INTERVAL_MS) return
        lastStatusPushMs = now
        LiveStatusBus.publish(LiveStatus.waiting(frame.width, frame.height, framesAnalyzed, frame.meanLuma()))
    }

    // ── Stop ──

    private fun stopLive() {
        val wasLive = projection != null
        isRunning = false
        overlay?.hide()
        val vd = virtualDisplay
        val reader = imageReader
        virtualDisplay = null
        imageReader = null
        captureSize = null
        // Release on the vision thread so no frame callback runs against a closed reader.
        if (visionThread.isAlive) {
            visionHandler.post {
                reader?.setOnImageAvailableListener(null, null)
                vd?.release()
                reader?.close()
                framesAnalyzed = 0
                pacer.reset()
            }
        } else {
            vd?.release()
            reader?.close()
        }
        projection?.let {
            it.unregisterCallback(projectionCallback)
            it.stop()
        }
        projection = null
        if (wasLive) LiveStatusBus.publish(LiveStatus.stopped())
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ── Foreground notification ──

    private fun startAsForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Live-Erkennung", NotificationManager.IMPORTANCE_LOW)
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_slengine)
            .setContentTitle("Slengine Live aktiv")
            .setContentText("Wechsle zu Brawl Stars – Vorschläge erscheinen im schwebenden Fenster.")
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "Beenden", stopIntent).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "SlengineCapture"
        private const val CHANNEL_ID = "slengine_live"
        private const val NOTIFICATION_ID = 47
        private const val STATUS_PUSH_INTERVAL_MS = 2000L

        const val ACTION_STOP = "com.slesdrafts.slengine.STOP_LIVE"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenCaptureService::class.java)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ScreenCaptureService::class.java).setAction(ACTION_STOP))
        }
    }
}
