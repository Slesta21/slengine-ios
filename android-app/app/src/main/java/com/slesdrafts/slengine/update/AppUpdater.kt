package com.slesdrafts.slengine.update

import com.slesdrafts.slengine.model.Edition
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.slesdrafts.slengine.engine.SlengineSessionStore
import com.slesdrafts.slengine.engine.SlesdraftsApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The app comes from no store, so it updates itself: looks for a newer release, loads it, checks it and hands it to Android.
 * Android only takes it if it is signed with the key of the installed app. Two ways: a tap on the start page, or quietly in
 * [UpdateJob] while the phone is not used (Android 12+; older ones always ask, there only the tap works).
 */
@SuppressLint("StaticFieldLeak") // the application context
object AppUpdater {
    const val PAGE = "https://github.com/Slesta21/slengine-ios/releases/tag/${Edition.RELEASE}"
    private const val BASE = "https://github.com/Slesta21/slengine-ios/releases/download/${Edition.RELEASE}"
    const val APK = "$BASE/${Edition.FILE}"
    private const val TAG = "SlengineUpdate"
    private const val JOB_REGULAR = 4711
    private const val JOB_SOON = 4712
    private const val LOOK_AGAIN_MS = 30 * 60_000L
    /** After this time without an answer from Android the page can be used again. */
    private const val NO_ANSWER_MS = 120_000L
    private const val RESUME_MS = 10 * 60_000L

    private lateinit var app: Context
    private val prefs by lazy { app.getSharedPreferences("slengine_update", Context.MODE_PRIVATE) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** One download or installation at a time, by tap or by job. */
    private val one = Mutex()
    private var release: Release? = null
    private var lookedAt = 0L
    private var running: Job? = null
    private var noAnswer: Job? = null

    /** Our activity can be seen. */
    @Volatile var inFront = false
        private set

    /** The attempt Android was asked for last; answers to older ones do not count. -1 = none yet. */
    @Volatile internal var session = -1

    private class Failed(val problem: AppUpdate.Problem, message: String) : Exception(message)

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            runCatching { forget(SlesdraftsApp.versionCode) }
            runCatching { schedule() }.onFailure { Log.w(TAG, "no regular look", it) }
        }
    }

    // ── What the page and the activity call (main thread) ──

    fun onVisible() {
        inFront = true
        UpdateNote.clear(app)
        greet()
        val now = System.currentTimeMillis()
        val u = SlengineSessionStore.state.value.update
        when {
            // Android can end the app when the right is given (Android 11 does): go on where the user was.
            canInstall() && now - prefs.getLong("resume", 0) in 0..RESUME_MS -> start()
            u?.step == AppUpdate.Step.RIGHT && canInstall() -> start()
            u?.busy != true && (release == null || now - lookedAt > LOOK_AGAIN_MS) -> scope.launch { look()?.let { ahead(it) } }
        }
    }

    fun onHidden() {
        inFront = false
        used()
    }

    /** Our app or Live was in use just now. */
    fun used() { if (::app.isInitialized) prefs.edit().putLong("used", System.currentTimeMillis()).apply() }

    /** "Later": the line on the start page stays. */
    fun later() {
        release?.let { prefs.edit().putLong("asked", it.code).apply() }
        show { it.copy(popup = false) }
    }

    /** From the notification: the window comes even after "Later". */
    fun askAgain() {
        prefs.edit().remove("asked").apply()
        show { it.copy(popup = true) }
    }

    /** The button in the window or on the start page. [allow] opens the page of Android with the one switch. */
    fun tapped(allow: () -> Unit) {
        val u = SlengineSessionStore.state.value.update ?: return
        when {
            u.busy -> {}
            canInstall() -> start()
            u.step != AppUpdate.Step.RIGHT -> show { it.copy(step = AppUpdate.Step.RIGHT, problem = null) }
            else -> {
                prefs.edit().putLong("resume", System.currentTimeMillis()).commit() // the app may be ended at once
                allow()
            }
        }
    }

    private fun start() {
        prefs.edit().remove("resume").apply()
        if (running?.isActive == true || SlengineSessionStore.state.value.isLiveActive) return
        running = scope.launch {
            try {
                // Always the newest: the one shown may have been replaced since.
                val r = look() ?: throw Failed(AppUpdate.Problem.NET, "no answer about the newest version")
                // Keeps the percent: it may be loading already.
                show { it.copy(step = AppUpdate.Step.LOADING, problem = null) }
                one.withLock {
                    val f = load(r) { p -> percent(p) }
                    // Live may have been started while it was loading.
                    if (SlengineSessionStore.state.value.isLiveActive) { show { it.copy(step = AppUpdate.Step.OFFER) }; return@withLock }
                    show { it.copy(step = AppUpdate.Step.INSTALLING, percent = 100, ready = true) }
                    waitForAnswer()
                    // Read after the update by UpdateDone: the user is looking at the app, so it comes back.
                    prefs.edit().putLong("reopen", System.currentTimeMillis()).commit()
                    install(f, byTap = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "update by tap", e)
                failed((e as? Failed)?.problem ?: if (e is IOException) AppUpdate.Problem.NET else AppUpdate.Problem.OTHER)
            }
        }
    }

    /** Loads it before anybody taps, on Wi-Fi only. Then the tap only installs. */
    private suspend fun ahead(r: Release) {
        val s = SlengineSessionStore.state.value
        if (s.isLiveActive || !s.settings.autoUpdate || metered()) return
        try {
            one.withLock { load(r) { p -> percent(p) } }
            show { if (it.name == r.name) it.copy(ready = true) else it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i(TAG, "not loaded ahead: $e") // The tap tries again and says why.
        }
    }

    private fun percent(p: Int) {
        scope.launch { show { it.copy(percent = p) } }
    }

    private fun metered() = app.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered != false

    /** The new version was opened after a tap on "Update". */
    fun welcome() = SlengineSessionStore.setUpdate { AppUpdate(SlesdraftsApp.versionName, step = AppUpdate.Step.DONE, popup = true, news = News.ofThisVersion()) }

    /** Once per version, however it got here: by a tap, by itself or by hand. Not after the very first installation. */
    private fun greet() {
        val before = prefs.getLong("greeted", 0)
        if (before == SlesdraftsApp.versionCode) return
        prefs.edit().putLong("greeted", SlesdraftsApp.versionCode).apply()
        val info = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
        if (before != 0L || info != null && info.firstInstallTime != info.lastUpdateTime) welcome()
    }

    fun welcomed() = SlengineSessionStore.setUpdate { if (it?.step == AppUpdate.Step.DONE) null else it }

    private suspend fun look(): Release? {
        lookedAt = System.currentTimeMillis()
        val r = fetch()
        if (r != null) {
            release = r
            SlengineSessionStore.setUpdate { old -> if (old?.name == r.name) old else AppUpdate(r.name, r.megabytes, popup = prefs.getLong("asked", 0) != r.code, news = r.news) }
        }
        return r
    }

    private fun show(change: (AppUpdate) -> AppUpdate) = SlengineSessionStore.setUpdate { it?.let(change) }

    fun failed(problem: AppUpdate.Problem?) {
        noAnswer?.cancel()
        prefs.edit().remove("reopen").apply()
        show { it.copy(step = AppUpdate.Step.OFFER, percent = 0, problem = problem, ready = false) }
        lookedAt = 0L // The release may have been replaced in the meantime.
        release = null
    }

    private fun waitForAnswer() {
        noAnswer?.cancel()
        noAnswer = scope.launch {
            delay(NO_ANSWER_MS)
            if (SlengineSessionStore.state.value.update?.step == AppUpdate.Step.INSTALLING) failed(null)
        }
    }

    // ── Quietly ──

    private fun schedule() {
        val js = app.getSystemService(JobScheduler::class.java) ?: return
        if (js.getPendingJob(JOB_REGULAR) != null) return
        js.schedule(
            // Only in the last two of the eight hours. Without that Android runs it at once, in the middle of the very first
            // start, gets no answer in time and says that the app isn't responding.
            JobInfo.Builder(JOB_REGULAR, ComponentName(app, UpdateJob::class.java)).setPeriodic(8 * 3_600_000L, 2 * 3_600_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()
        )
    }

    /** The phone is in use: once more in an hour. */
    private fun soon() {
        val js = app.getSystemService(JobScheduler::class.java) ?: return
        js.schedule(
            JobInfo.Builder(JOB_SOON, ComponentName(app, UpdateJob::class.java)).setMinimumLatency(3_600_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).build()
        )
    }

    /** Called by [UpdateJob]. Shows nothing but one silent notification per version, if it cannot go on without the user. */
    suspend fun quietly() {
        Log.i(TAG, "looks in the background")
        if (!one.tryLock()) return
        try {
            val r = fetch() ?: return
            val state = SlengineSessionStore.state.value
            val auto = state.settings.autoUpdate
            val busy = state.isLiveActive || inFront
            if (QuietTime.needsUser(Build.VERSION.SDK_INT, canInstall(), auto, tries(r.code)) && !busy &&
                QuietTime.ripe(System.currentTimeMillis(), r.time, stage()) && prefs.getLong("noted", 0) != r.code && UpdateNote.show(app, r.name)
            ) prefs.edit().putLong("noted", r.code).apply()
            if (!auto || !canInstall() || state.isLiveActive) return
            if (tries(r.code) >= QuietTime.MAX_TRIES) { Log.i(TAG, "${r.name} failed too often, waits for a tap"); return }
            // The look is tiny, the file is not: only on Wi-Fi.
            if (metered()) { Log.i(TAG, "waits for Wi-Fi"); soon(); return }
            val f = load(r) {}
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) { Log.i(TAG, "${r.name} is loaded, waits for a tap"); return }
            if (!quiet(r)) { Log.i(TAG, "${r.name} is loaded, the phone is in use"); soon(); return }
            prefs.edit().putLong("tries_code", r.code).putInt("tries", tries(r.code) + 1).remove("reopen").commit()
            Log.i(TAG, "${r.name} installs quietly")
            install(f, byTap = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "quiet update", e)
        } finally {
            one.unlock()
        }
    }

    private fun tries(code: Long) = if (prefs.getLong("tries_code", 0) == code) prefs.getInt("tries", 0) else 0

    private fun stage(): Int = prefs.getInt("stage", -1).takeIf { it in 0..23 } ?: (0..23).random().also { prefs.edit().putInt("stage", it).apply() }

    private fun quiet(r: Release): Boolean = QuietTime.now(
        System.currentTimeMillis(), r.time, stage(), prefs.getLong("used", 0), SlengineSessionStore.state.value.isLiveActive, inFront,
        app.getSystemService(PowerManager::class.java)?.isInteractive != false
    )

    // ── Steps ──

    fun canInstall(): Boolean = runCatching { app.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    private val client by lazy {
        // Never from https to http.
        OkHttpClient.Builder().followSslRedirects(false).connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    }

    private suspend fun fetch(): Release? = withContext(Dispatchers.IO) {
        try {
            client.newCall(Request.Builder().url("$BASE/android.json").header("Cache-Control", "no-cache").build()).execute().use { r ->
                if (r.isSuccessful) r.body?.string()?.let { Release.newer(it, SlesdraftsApp.versionCode) } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun folder() = File(app.cacheDir, "update").apply { mkdirs() }

    /** The checked file, from the last time if it is still there. */
    private suspend fun load(r: Release, onPercent: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val f = File(folder(), "${r.code}.apk")
        if (f.exists() && isGood(f, r)) return@withContext f
        forget(Long.MAX_VALUE)
        val need = if (r.size > 0) r.size else 20_000_000L
        // The file, Android's copy of it and the unpacked app.
        if (folder().usableSpace < need * 4) throw Failed(AppUpdate.Problem.SPACE, "free: ${folder().usableSpace}")
        val part = File(folder(), "${r.code}.part")
        client.newCall(Request.Builder().url(APK).header("Cache-Control", "no-cache").build()).execute().use { a ->
            val body = a.body
            if (!a.isSuccessful || body == null) throw IOException("HTTP ${a.code}")
            val all = if (r.size > 0) r.size else body.contentLength()
            var got = 0L
            var told = -1
            body.byteStream().use { from ->
                part.outputStream().use { to ->
                    val b = ByteArray(1 shl 16)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = from.read(b)
                        if (n < 0) break
                        to.write(b, 0, n)
                        got += n
                        if (got > 300_000_000L) throw Failed(AppUpdate.Problem.DAMAGED, "far too big")
                        val p = if (all > 0) (got * 100 / all).toInt().coerceIn(0, 100) else 0
                        if (p != told) { told = p; onPercent(p) }
                    }
                }
            }
        }
        if (!isGood(part, r)) { part.delete(); throw Failed(AppUpdate.Problem.DAMAGED, "not the file that was announced") }
        if (!part.renameTo(f)) throw Failed(AppUpdate.Problem.OTHER, "cannot rename")
        f
    }

    /** The announced file, whole, and really our app in a newer version. The signature is checked by Android itself. */
    private fun isGood(f: File, r: Release): Boolean {
        if (!r.matchesFile(f)) return false
        val p = app.packageManager.getPackageArchiveInfo(f.path, 0) ?: return false
        val code = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()
        return r.matchesPackage(p.packageName, app.packageName, code, SlesdraftsApp.versionCode)
    }

    /** Removes files of versions up to [code], and everything half loaded. */
    private fun forget(code: Long) {
        folder().listFiles()?.forEach { f -> if (f.extension != "apk" || (f.nameWithoutExtension.toLongOrNull() ?: 0) <= code) f.delete() }
    }

    private suspend fun install(f: File, byTap: Boolean) = withContext(Dispatchers.IO) {
        val pi = app.packageManager.packageInstaller
        // Left over from an installation that never got an answer. Android reports each of them as aborted.
        session = -1
        pi.mySessions.forEach { s -> runCatching { pi.abandonSession(s.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(f.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        session = id
        try {
            pi.openSession(id).use { s ->
                s.openWrite(Edition.FILE, 0, f.length()).use { to ->
                    f.inputStream().use { it.copyTo(to) }
                    s.fsync(to)
                }
                // The last look: from here on Android ends the app whenever it is ready.
                val state = SlengineSessionStore.state.value
                if (state.isLiveActive || !byTap && (!state.settings.autoUpdate || inFront || metered() ||
                        app.getSystemService(PowerManager::class.java)?.isInteractive != false)) {
                    throw Failed(AppUpdate.Problem.OTHER, "Update deferred")
                }
                val answer = Intent(app, UpdateAnswer::class.java).putExtra(UpdateAnswer.BY_TAP, byTap)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                s.commit(PendingIntent.getBroadcast(app, id, answer, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { pi.abandonSession(id) }
            throw e
        }
    }

    /** True once if the app was updated by a tap a moment ago. */
    internal fun takeReopen(context: Context): Boolean {
        init(context)
        val at = prefs.getLong("reopen", 0)
        prefs.edit().remove("reopen").commit()
        return System.currentTimeMillis() - at in 0..RESUME_MS
    }
}
