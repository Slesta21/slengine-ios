package com.slesdrafts.slengine

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.graphics.Color
import android.media.projection.MediaProjectionConfig
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import com.slesdrafts.slengine.model.tx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.slesdrafts.slengine.engine.Break
import com.slesdrafts.slengine.engine.SlengineApiClient
import com.slesdrafts.slengine.engine.SlengineSessionStore
import com.slesdrafts.slengine.service.GameWatch
import com.slesdrafts.slengine.service.LiveOverlayService
import com.slesdrafts.slengine.service.LiveReminderService
import com.slesdrafts.slengine.ui.BreakPage
import com.slesdrafts.slengine.ui.MainActions
import com.slesdrafts.slengine.ui.MainContent
import com.slesdrafts.slengine.ui.OwnRiskNotice
import com.slesdrafts.slengine.ui.SlengineTheme
import com.slesdrafts.slengine.update.AppUpdater
import com.slesdrafts.slengine.update.UpdateNote
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var hasOverlayPermission by mutableStateOf(false)
    private var canSeeGame by mutableStateOf(false)
    private var screenshotId by mutableStateOf(0)
    private var screenshotFeedback by mutableStateOf<String?>(null)

    private val overlayPermLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        hasOverlayPermission = Settings.canDrawOverlays(this)
        // The user tapped "Start live" to get here: go on without a second tap.
        if (hasOverlayPermission) {
            if (SlengineSessionStore.state.value.isLiveActive) showOverlay() else startLiveFlow()
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { askForCapture() } // Live also works without the notification.

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null && !Break.active.value) {
            val svcIntent = Intent(this, LiveOverlayService::class.java).apply {
                action = LiveOverlayService.ACTION_START
                putExtra(LiveOverlayService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(LiveOverlayService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, svcIntent)
            if (backToGame) openGame()
        }
        backToGame = false
    }

    private var opening: Job? = null
    /** Live was started from the notice over the game: go back there afterwards. */
    private var backToGame = false
    /** The reminder was just switched on and may still need a second right. */
    private var askForReminder = false

    private val screenshotPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            screenshotFeedback = tx("Liest den Screenshot …", "Reading the screenshot …")
            val bmp = withContext(Dispatchers.IO) { loadScreenshot(uri) }
            if (bmp == null) {
                screenshotFeedback = tx("Das Bild konnte nicht geladen werden.", "The image could not be loaded.")
                return@launch
            }
            screenshotFeedback = try {
                SlengineSessionStore.analyzeScreenshot(bmp) { screenshotId++ }
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        screenshotId = savedInstanceState?.getInt("screenshotId") ?: 0
        SlengineSessionStore.init(this)
        hasOverlayPermission = Settings.canDrawOverlays(this)

        setContent {
            val st by SlengineSessionStore.state.collectAsStateWithLifecycle()
            SlengineTheme(st.settings.english, st.settings.language) {
                val rests by Break.active.collectAsStateWithLifecycle()
                val actions = MainActions(
                    onRequestOverlayPermission = { openOverlayPermissionSettings() },
                    onStartLive = { startLiveFlow() },
                    onShowOverlay = { showOverlay(); openGame() },
                    onStopLive = { LiveOverlayService.stop(this) },
                    onPickScreenshot = { screenshotPickerLauncher.launch("image/*") },
                    onOpenGame = { openGame() },
                    onOpenUrl = { open(Intent(Intent.ACTION_VIEW, Uri.parse(it))) },
                    onReminder = { setReminder(it) },
                    onUpdate = { AppUpdater.tapped(::allowInstalls) },
                    onShowUpdate = AppUpdater::askAgain,
                    onUpdateLater = { AppUpdater.later() },
                    onUpdateSeen = { AppUpdater.welcomed() }
                )
                if (rests) BreakPage(st.update, !st.settings.reduceMotion, actions) else {
                    MainContent(
                        state = st,
                        hasOverlayPermission = hasOverlayPermission,
                        screenshotFeedback = screenshotFeedback,
                        actions = actions,
                        screenshotId = screenshotId, canSeeGame = canSeeGame
                    )
                    OwnRiskNotice(onLeave = { finish() })
                }
            }
        }
        if (savedInstanceState == null) startFromReminder(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("screenshotId", screenshotId)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        startFromReminder(intent)
    }

    private fun startFromReminder(intent: Intent?) {
        if (intent?.action == UpdateNote.ACTION) AppUpdater.askAgain()
        if (intent?.action == UpdateNote.ACTION_DONE) AppUpdater.welcome()
        if (intent?.action != LiveReminderService.ACTION_START_LIVE || SlengineSessionStore.state.value.isLiveActive) return
        backToGame = true
        startLiveFlow()
    }

    private fun setReminder(on: Boolean) {
        SlengineSessionStore.updateSettings { it.copy(liveReminder = on) }
        askForReminder = on
        nextReminderRight()
        LiveReminderService.sync(this)
    }

    /** One right at a time; coming back from the first page opens the second one. */
    private fun nextReminderRight() {
        if (!askForReminder) return
        if (!Settings.canDrawOverlays(this)) {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        askForReminder = false
        if (!GameWatch.allowed(this)) open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
    }

    override fun onStart() {
        super.onStart()
        Break.look()
        askWhetherOpen()
        AppUpdater.onVisible()
    }

    /** Whoever opens the app finds out whether it may go on. */
    private fun askWhetherOpen() {
        opening?.cancel()
        opening = lifecycleScope.launch {
            repeat(Break.YES_NEEDED + 1) {
                if (!Break.active.value) return@launch
                SlengineApiClient.refreshMapCatalog()
                delay(Break.YES_APART_MS + 500)
            }
        }
    }

    override fun onStop() {
        opening?.cancel()
        AppUpdater.onHidden()
        super.onStop()
    }

    /** Android's page with the switch "Allow from this source". */
    private fun allowInstalls() {
        val page = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
        try {
            startActivity(page)
        } catch (_: Exception) { // Some phones hide it: then the file is loaded by hand.
            open(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdater.APK)))
        }
    }

    override fun onResume() {
        super.onResume()
        hasOverlayPermission = Settings.canDrawOverlays(this)
        canSeeGame = GameWatch.allowed(this)
        if (askForReminder && hasOverlayPermission) nextReminderRight()
        LiveReminderService.sync(this)
        LiveOverlayService.appInFront.value = !isInMultiWindowMode // Split screen: the game is visible too.
    }

    override fun onPause() {
        LiveOverlayService.appInFront.value = false
        super.onPause()
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        try {
            overlayPermLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            overlayPermLauncher.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun showOverlay() {
        startService(Intent(this, LiveOverlayService::class.java).setAction(LiveOverlayService.ACTION_SHOW))
    }

    private fun startLiveFlow() {
        if (Break.active.value) return
        screenshotFeedback = null
        if (!Settings.canDrawOverlays(this)) {
            openOverlayPermissionSettings()
            return
        }
        val needsNotice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !getPreferences(MODE_PRIVATE).getBoolean("asked_notice", false)
        if (needsNotice) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked_notice", true).apply()
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else askForCapture()
    }

    private fun askForCapture() {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        // Android 14+ can record a single app. Then our window is not in the picture, but the game has to be picked from a list.
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mpm.createScreenCaptureIntent(
                if (SlengineSessionStore.state.value.settings.seeThrough) MediaProjectionConfig.createConfigForUserChoice()
                else MediaProjectionConfig.createConfigForDefaultDisplay()
            )
        } else mpm.createScreenCaptureIntent()
        screenCaptureLauncher.launch(intent)
    }

    private fun openGame() {
        val game = packageManager.getLaunchIntentForPackage(GameWatch.GAME)
        if (game != null) open(game) else screenshotFeedback = tx("Brawl Stars ist nicht installiert.", "Brawl Stars is not installed.")
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
        }
    }

    /** Large photos are loaded smaller: the recognition works on about 1600 px anyway. */
    private fun loadScreenshot(uri: Uri): Bitmap? = try {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, size) }
        val o = BitmapFactory.Options()
        while (maxOf(size.outWidth, size.outHeight) / (o.inSampleSize.coerceAtLeast(1) * 2) >= 1600) o.inSampleSize = o.inSampleSize.coerceAtLeast(1) * 2
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}
