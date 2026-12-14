package com.slesdrafts.slengine.vision

import android.content.Context
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Android side of `ReferenceMatcher.swift` loading: cached files (updated from slesdrafts.com) win over
 * the bundled assets; a refresh runs at most every 6 hours. Blocking calls: run off the main thread.
 */
class ReferenceStore(context: Context, private val matcher: ReferenceMatcher = ReferenceMatcher.shared) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("slengine_refs", Context.MODE_PRIVATE)

    private fun cacheFile(name: String) = File(app.cacheDir, name)

    /** Cached `sle-ref.json` / `live-standard.json` / `live-community.json`, else the bundled assets. */
    fun loadBestAvailable() {
        val loadedRef = readCache(REF_FILE)?.let { matcher.loadRef(it) } ?: false
        if (!loadedRef) readAsset(REF_FILE)?.let { matcher.loadRef(it) }
        val loadedStd = readCache(STANDARD_FILE)?.let { matcher.loadStandard(it) } ?: false
        if (!loadedStd) readAsset(STANDARD_FILE)?.let { matcher.loadStandard(it) }
        readCache(COMMUNITY_FILE)?.let { matcher.loadCommunity(it) }
    }

    /** Downloads fresh vectors (`refreshFromRemoteIfNeeded`). */
    fun refreshFromRemoteIfNeeded(force: Boolean = false) {
        val now = System.currentTimeMillis()
        val last = prefs.getLong(KEY_LAST_REFRESH, 0L)
        if (!force && now - last < REFRESH_INTERVAL_MS && matcher.isLoaded && matcher.hasAuxiliaryMatrices) return

        var updated = false
        fetch(REF_URL, 12_000)?.let { if (matcher.loadRef(it)) { writeCache(REF_FILE, it); updated = true } }
        fetch(STANDARD_URL, 12_000)?.let { if (matcher.loadStandard(it)) { writeCache(STANDARD_FILE, it); updated = true } }
        fetch(COMMUNITY_URL, 15_000)?.let { if (matcher.loadCommunity(it)) { writeCache(COMMUNITY_FILE, it); updated = true } }
        if (updated) prefs.edit().putLong(KEY_LAST_REFRESH, now).apply()
    }

    private fun readAsset(name: String): String? =
        runCatching { app.assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()

    private fun readCache(name: String): String? =
        cacheFile(name).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    private fun writeCache(name: String, text: String) {
        runCatching {
            val tmp = File(app.cacheDir, "$name.tmp")
            tmp.writeText(text)
            tmp.renameTo(cacheFile(name))
        }
    }

    private fun fetch(url: String, timeoutMs: Int): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.useCaches = false
        try {
            if (c.responseCode in 200..299) c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } else null
        } finally {
            c.disconnect()
        }
    } catch (e: Exception) {
        Log.w(TAG, "fetch $url failed: ${e.message}")
        null
    }

    companion object {
        private const val TAG = "SlengineRefs"
        private const val REF_FILE = "sle-ref.json"
        private const val STANDARD_FILE = "live-standard.json"
        private const val COMMUNITY_FILE = "live-community.json"
        private const val KEY_LAST_REFRESH = "last_refresh_ms"
        private const val REFRESH_INTERVAL_MS = 6L * 3600 * 1000
        const val REF_URL = "https://slesdrafts.com/sle-ref.json?v=4"
        const val STANDARD_URL = "https://slesdrafts.com/.netlify/functions/bs-live-muster?standard=1"
        const val COMMUNITY_URL = "https://slesdrafts.com/.netlify/functions/bs-live-muster"
    }
}
