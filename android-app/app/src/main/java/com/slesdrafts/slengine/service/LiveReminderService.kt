package com.slesdrafts.slengine.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.slesdrafts.slengine.MainActivity
import com.slesdrafts.slengine.R
import com.slesdrafts.slengine.engine.SlengineSessionStore
import com.slesdrafts.slengine.model.tx

/** Waits for Brawl Stars and shows a notice over it when Live is off. Runs only while the reminder is switched on. */
class LiveReminderService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val watch = GameWatch()
    private val rule = ReminderRule()
    private var notice: View? = null

    private val look = object : Runnable {
        override fun run() {
            if (!wanted(this@LiveReminderService)) {
                stopSelf()
                return
            }
            if (getSystemService(PowerManager::class.java).isInteractive) check()
            handler.postDelayed(this, LOOK_EVERY_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = notification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NOTIF_ID, n)
        } catch (e: IllegalStateException) { // Android 12+ can refuse it when it restarts the service by itself; the next opening of the app starts it.
            Log.w(TAG, "not allowed now", e)
            stopSelf()
            return START_NOT_STICKY
        }
        handler.removeCallbacks(look)
        handler.post(look)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        hide()
        super.onDestroy()
    }

    private fun check() {
        try {
            watch.update(getSystemService(UsageStatsManager::class.java))
        } catch (e: SecurityException) {
            Log.w(TAG, "usage access is gone", e)
            return
        }
        val live = SlengineSessionStore.state.value.isLiveActive
        if (rule.shouldShow(watch.gameInFront, live, SystemClock.elapsedRealtime())) show()
        else if (live || !watch.gameInFront) hide()
    }

    private fun show() {
        hide()
        val v = LiveOffNotice(this, resources.displayMetrics.run { widthPixels / density } < 400, onStart = {
            // Opened while the notice is still there: Android lets an app with a visible window start its activity.
            startActivity(Intent(this, MainActivity::class.java).setAction(ACTION_START_LIVE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            hide()
        }, onClose = ::hide)
        val params = WindowManager.LayoutParams(
            minOf(v.dp(420), resources.displayMetrics.widthPixels - v.dp(24)), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = v.dp(12)
        }
        try {
            getSystemService(WindowManager::class.java).addView(v, params)
        } catch (e: RuntimeException) { // The right can go at any moment.
            Log.w(TAG, "the notice could not be shown", e)
            return
        }
        notice = v
        if (!SlengineSessionStore.state.value.settings.reduceMotion) v.enter()
        handler.postDelayed(hideLater, SHOWN_MS)
    }

    private val hideLater = Runnable { hide() }

    private fun hide() {
        handler.removeCallbacks(hideLater)
        notice?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        notice = null
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, tx("An Live erinnern", "Remind me about Live"), NotificationManager.IMPORTANCE_MIN)
        )
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID).setSmallIcon(R.drawable.ic_stat_slengine)
            .setContentTitle(tx("Wartet auf Brawl Stars", "Waiting for Brawl Stars")).setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_MIN).setOngoing(true).build()
    }

    companion object {
        const val ACTION_START_LIVE = "com.slesdrafts.slengine.action.START_LIVE"
        private const val TAG = "SlengineReminder"
        private const val CHANNEL_ID = "slengine_reminder_channel"
        private const val NOTIF_ID = 47823
        private const val LOOK_EVERY_MS = 2_500L
        private const val SHOWN_MS = 10_000L

        private fun wanted(c: Context) = !com.slesdrafts.slengine.engine.Break.active.value && SlengineSessionStore.state.value.settings.liveReminder && Settings.canDrawOverlays(c) && GameWatch.allowed(c)

        /** Starts or ends the service, depending on the switch and the two rights. */
        fun sync(c: Context) {
            val i = Intent(c, LiveReminderService::class.java)
            if (!wanted(c)) {
                c.stopService(i)
                return
            }
            try {
                ContextCompat.startForegroundService(c, i)
            } catch (e: IllegalStateException) { // Android 12+: not allowed from the background; the next opening of the app starts it.
                Log.w(TAG, "could not start", e)
            }
        }
    }
}

/** The reminder also works after a restart of the phone and after an update of the app. */
class LiveReminderStart : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) LiveReminderService.sync(context)
    }
}
