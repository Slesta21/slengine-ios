package com.slesdrafts.slengine.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Installed without a store, so the app looks for a newer release itself (small file next to the APK). */
object Updates {
    const val PAGE = "https://github.com/Slesta21/slengine-ios/releases/tag/android-latest"
    private const val BASE = "https://github.com/Slesta21/slengine-ios/releases/download/android-latest"
    const val APK = "$BASE/Slengine.apk"

    /** Version name of a release that is newer than [installed], null = up to date or file not readable. */
    fun newer(json: String, installed: Long): String? = runCatching {
        val o = JSONObject(json)
        o.getString("name").takeIf { it.isNotBlank() && o.getLong("code") > installed }
    }.getOrNull()

    suspend fun check(installed: Long): String? = withContext(Dispatchers.IO) {
        try {
            val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
            client.newCall(Request.Builder().url("$BASE/android.json").header("Cache-Control", "no-cache").build()).execute().use { r ->
                if (r.isSuccessful) r.body?.string()?.let { newer(it, installed) } else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
