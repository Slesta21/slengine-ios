package com.slesdrafts.slengine.service

import android.os.Build
import com.slesdrafts.slengine.engine.SlesdraftsApp
import com.slesdrafts.slengine.model.OverlayHudState

/** What helps to find a fault on a device we do not have. Numbers only: no pictures, no player names, nothing is sent by itself. */
object LiveReport {
    @Volatile var live = "Live was not started"

    fun text(state: OverlayHudState): String = listOf(
        "Slengine ${SlesdraftsApp.versionName}",
        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.DISPLAY})",
        "live ${state.isLiveActive}, window ${state.settings.overlayStyle}, compact ${state.settings.compactOverlay}, single app ${state.settings.seeThrough}",
        live,
        DraftDiagnostics.live.report(),
    ).joinToString("\n")
}
