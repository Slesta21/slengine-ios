package com.slesdrafts.slengine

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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.slesdrafts.slengine.engine.SlengineSessionStore
import com.slesdrafts.slengine.service.LiveOverlayService
import com.slesdrafts.slengine.ui.MainActions
import com.slesdrafts.slengine.ui.MainScreen
import com.slesdrafts.slengine.ui.SlengineTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var hasOverlayPermission by mutableStateOf(false)
    private var screenshotFeedback by mutableStateOf<String?>(null)

    private val overlayPermLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        hasOverlayPermission = Settings.canDrawOverlays(this)
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val svcIntent = Intent(this, LiveOverlayService::class.java).apply {
                action = LiveOverlayService.ACTION_START
                putExtra(LiveOverlayService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(LiveOverlayService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, svcIntent)
        }
    }

    private val screenshotPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            screenshotFeedback = "Analysiere Screenshot …"
            val bmp = try {
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            } catch (_: Exception) {
                null
            }
            if (bmp == null) {
                screenshotFeedback = "Screenshot konnte nicht geladen werden."
                return@launch
            }
            screenshotFeedback = try {
                SlengineSessionStore.analyzeScreenshot(bmp)
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SlengineSessionStore.init(this)
        hasOverlayPermission = Settings.canDrawOverlays(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            val st by SlengineSessionStore.state.collectAsState()
            SlengineTheme(st.settings.english, st.settings.language) {
                MainScreen(
                    hasOverlayPermission = hasOverlayPermission,
                    screenshotFeedback = screenshotFeedback,
                    actions = MainActions(
                        onRequestOverlayPermission = { openOverlayPermissionSettings() },
                        onStartLive = { startLiveFlow() },
                        onStopLive = { LiveOverlayService.stop(this) },
                        onPickScreenshot = { screenshotPickerLauncher.launch("image/*") }
                    )
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasOverlayPermission = Settings.canDrawOverlays(this)
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        overlayPermLauncher.launch(intent)
    }

    private fun startLiveFlow() {
        if (!Settings.canDrawOverlays(this)) {
            openOverlayPermissionSettings()
            return
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCaptureLauncher.launch(mpm.createScreenCaptureIntent())
    }
}
