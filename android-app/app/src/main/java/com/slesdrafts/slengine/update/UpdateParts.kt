package com.slesdrafts.slengine.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import com.slesdrafts.slengine.MainActivity
import com.slesdrafts.slengine.R
import com.slesdrafts.slengine.model.tx
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Looks for a new version now and then, in a Wi-Fi network only. */
class UpdateJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            AppUpdater.init(applicationContext)
            AppUpdater.quietly()
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** What Android answers to an installation. Success ends the app, so mostly only questions and failures arrive here. */
class UpdateAnswer : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val byTap = intent.getBooleanExtra(BY_TAP, false)
        Log.i("SlengineUpdate", "answer $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}, by tap $byTap")
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val ask = @Suppress("DEPRECATION") intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            if (byTap && AppUpdater.inFront && ask != null) {
                if (runCatching { context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
                AppUpdater.failed(AppUpdate.Problem.BLOCKED)
            } else {
                // Nobody asked for it: no dialog out of nowhere. The start page offers the update.
                val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
                runCatching { context.packageManager.packageInstaller.abandonSession(id) }
                if (byTap) AppUpdater.failed(null)
            }
            return
        }
        if (status == PackageInstaller.STATUS_SUCCESS || !byTap) return
        AppUpdater.failed(
            when (status) {
                PackageInstaller.STATUS_FAILURE_ABORTED -> null // the user said no
                PackageInstaller.STATUS_FAILURE_STORAGE -> AppUpdate.Problem.SPACE
                PackageInstaller.STATUS_FAILURE_BLOCKED -> AppUpdate.Problem.BLOCKED
                PackageInstaller.STATUS_FAILURE_INVALID -> AppUpdate.Problem.DAMAGED
                else -> AppUpdate.Problem.OTHER
            }
        )
    }

    companion object {
        const val BY_TAP = "by_tap"
    }
}

/** The new version is there. Whoever tapped "Update" was looking at the app: it opens again. */
class UpdateDone : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED || !AppUpdater.takeReopen(context)) return
        val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Android 10+ lets an app open itself only with the right to show over other apps.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(context)) {
            if (runCatching { context.startActivity(open) }.isSuccess) return
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel("slengine_update_channel", tx("Updates", "Updates"), NotificationManager.IMPORTANCE_DEFAULT))
        val n = NotificationCompat.Builder(context, "slengine_update_channel").setSmallIcon(R.drawable.ic_stat_slengine)
            .setContentTitle(tx("Slengine ist aktuell", "Slengine is up to date")).setContentText(tx("Tippen zum Öffnen.", "Tap to open."))
            .setContentIntent(PendingIntent.getActivity(context, 5, open, PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build()
        runCatching { nm.notify(47825, n) }
    }
}
