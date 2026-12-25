package com.slesdrafts.slengine.service

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process

/** Which app is in front, as far as the game is concerned. Asks only Android's usage events, never the screen or the game. */
class GameWatch(private val now: () -> Long = System::currentTimeMillis) {
    var gameInFront = false
        private set
    private var since = now() - LOOK_BACK_MS

    fun update(stats: UsageStatsManager) {
        val until = now()
        val events = stats.queryEvents(since, until) ?: return
        val e = UsageEvents.Event()
        while (events.getNextEvent(e)) {
            see(e.packageName, e.eventType)
            since = maxOf(since, e.timeStamp + 1)
        }
    }

    internal fun see(app: String?, type: Int) {
        when (type) {
            UsageEvents.Event.MOVE_TO_FOREGROUND -> gameInFront = app == GAME
            UsageEvents.Event.MOVE_TO_BACKGROUND -> if (app == GAME) gameInFront = false
        }
    }

    companion object {
        const val GAME = "com.supercell.brawlstars"
        /** The service can start while the game has already been open for a while. */
        private const val LOOK_BACK_MS = 3 * 60 * 60_000L

        fun allowed(context: Context): Boolean {
            val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            else @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            return mode == AppOpsManager.MODE_ALLOWED
        }
    }
}

/** One reminder per visit to the game: a short trip to another app is not a new visit. */
class ReminderRule {
    private var reminded = false
    private var leftAt: Long? = null

    fun shouldShow(gameInFront: Boolean, liveOn: Boolean, now: Long): Boolean {
        if (!gameInFront) {
            if (leftAt == null) leftAt = now
            return false
        }
        leftAt?.let { if (now - it >= NEW_VISIT_MS) reminded = false }
        leftAt = null
        if (liveOn || reminded) return false
        reminded = true
        return true
    }

    companion object {
        const val NEW_VISIT_MS = 30_000L
    }
}
