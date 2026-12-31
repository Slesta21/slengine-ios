package com.slesdrafts.slengine.engine

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * iOS 89156ba `SlesdraftsApp`: every request to slesdrafts.com carries `x-sd-app: android/<versionName>+<versionCode>`
 * so the website's server switch (Build 819–821, D1 `sd_schalter`) can pause the apps or single versions.
 * A 503 whose body contains "paus" pauses all slesdrafts.com requests for 5 minutes (no retries).
 */
object SlesdraftsApp {
    const val PAUSE_MS = 5 * 60_000L

    @Volatile
    var tag: String = "android/0+0"
        private set

    @Volatile
    var versionName: String = "0"
        private set

    @Volatile
    var versionCode: Long = 0L
        private set

    @Volatile
    var pausedUntilMs: Long = 0L
        private set

    val isPaused: Boolean get() = System.currentTimeMillis() < pausedUntilMs

    class PausedException : IOException("Slengine pausiert")

    /** Called once at start (from `SlengineSessionStore.init`) with the installed versionName/versionCode. */
    fun setVersion(name: String?, code: Long) {
        versionName = name ?: "0"
        versionCode = code
        tag = "android/$versionName+$versionCode"
    }

    fun isSlesdraftsHost(host: String): Boolean = host == "slesdrafts.com" || host.endsWith(".slesdrafts.com")

    /** Only this answer obeys the server switch for the apps. */
    private fun ofSlengine(u: okhttp3.HttpUrl) = u.encodedPath.endsWith("/bs-slengine")

    /** Add to every OkHttpClient that may call slesdrafts.com. */
    val interceptor = Interceptor { chain ->
        val req = chain.request()
        if (!isSlesdraftsHost(req.url.host)) return@Interceptor chain.proceed(req)
        if (isPaused) throw PausedException()
        val resp: Response = chain.proceed(req.newBuilder().header("x-sd-app", tag).build())
        if (resp.code == 503) {
            val body = runCatching { resp.peekBody(8192).string() }.getOrDefault("")
            if (body.contains("paus", ignoreCase = true)) {
                pausedUntilMs = System.currentTimeMillis() + PAUSE_MS
                if (ofSlengine(req.url)) Break.answered(false)
                resp.close()
                throw PausedException()
            }
        }
        if (resp.isSuccessful && ofSlengine(req.url)) Break.answered(true)
        resp
    }
}
