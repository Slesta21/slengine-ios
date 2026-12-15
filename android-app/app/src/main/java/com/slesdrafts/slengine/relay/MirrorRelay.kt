package com.slesdrafts.slengine.relay

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import com.slesdrafts.slengine.vision.RgbaFrame
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * App-wide owner of the PC Wi-Fi mirror (iOS: `WiFiStreamRelayServer` + the toggle in
 * `BroadcastControlCard`). The server runs while the switch is on; frames only flow while live
 * recognition records the screen.
 */
object MirrorRelay {
    private const val PREFS = "slengine.relay"
    private const val KEY_ENABLED = "enabled.v1"
    private const val KEY_QUALITY = "slengine.relay.quality.v1"

    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<(MirrorRelayServer.State) -> Unit>()
    val server = MirrorRelayServer().apply {
        onStateChange = { s -> main.post { listeners.toList().forEach { it(s) } } }
    }

    @Volatile var isEnabled = false
        private set

    @Volatile var quality: RelayQualityProfile = RelayQualityProfile.SMOOTH30
        private set

    /** True when the capture service should encode frames. */
    val wantsFrames: Boolean get() = isEnabled && server.state.isRunning

    fun restore(context: Context) {
        val p = prefs(context)
        quality = RelayQualityProfile.from(p.getString(KEY_QUALITY, null))
        if (p.getBoolean(KEY_ENABLED, false) && !isEnabled) setEnabled(context, true)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        isEnabled = enabled
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        // Sockets are blocking calls: never on the main thread.
        Thread({ if (enabled) server.start() else server.stop() }, "slengine-relay-toggle").start()
    }

    fun restart() {
        Thread({ server.restart() }, "slengine-relay-toggle").start()
    }

    fun setQuality(context: Context, q: RelayQualityProfile) {
        quality = q
        prefs(context).edit().putString(KEY_QUALITY, q.raw).apply()
    }

    fun observe(l: (MirrorRelayServer.State) -> Unit) {
        listeners += l
        l(server.state)
    }

    fun remove(l: (MirrorRelayServer.State) -> Unit) {
        listeners -= l
    }

    // ── Encoding (capture thread) ──

    private var bitmap: Bitmap? = null
    private val jpegOut = ByteArrayOutputStream(64 * 1024)

    /** Encodes an already downscaled frame and hands it to the server. Capture thread only. */
    fun encodeAndPush(frame: RgbaFrame) {
        val w = frame.width
        val h = frame.height
        if (w <= 0 || h <= 0) return
        var bmp = bitmap
        if (bmp == null || bmp.width != w || bmp.height != h) {
            bmp?.recycle()
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bitmap = bmp
        }
        // RgbaFrame holds tightly packed RGBA bytes, the in-memory layout of ARGB_8888.
        bmp!!.copyPixelsFromBuffer(ByteBuffer.wrap(frame.pixels, 0, w * h * 4))
        jpegOut.reset()
        if (bmp.compress(Bitmap.CompressFormat.JPEG, quality.jpegQuality, jpegOut)) {
            server.pushJpeg(jpegOut.toByteArray())
        }
    }

    fun releaseEncoder() {
        bitmap?.recycle()
        bitmap = null
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
