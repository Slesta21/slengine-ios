package com.slesdrafts.slengine.service

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File

/** Is this device likely to get hot when it draws over the game as well? A guess from its parts, only used to warn. */
object HeatRisk {
    fun of(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
        val media = if (Build.VERSION.SDK_INT >= 31) Build.VERSION.MEDIA_PERFORMANCE_CLASS else 0
        return isWeak(am.isLowRamDevice, mem, media, fastestCoreKhz())
    }

    /** [mediaClass]: Android's own mark for strong devices, 0 = none. [coreKhz]: the fastest core, 0 = unknown. */
    fun isWeak(lowRam: Boolean, memBytes: Long, mediaClass: Int, coreKhz: Long): Boolean = when {
        lowRam -> true
        mediaClass >= 31 -> false
        // Phones sold with 4 GB report about 3.7, those with 6 GB about 5.6.
        memBytes < 5_000_000_000L -> true
        else -> coreKhz in 1 until 2_400_000L
    }

    private fun fastestCoreKhz(): Long = (0 until Runtime.getRuntime().availableProcessors()).maxOfOrNull { i ->
        runCatching { File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrDefault(0L)
    } ?: 0L
}
