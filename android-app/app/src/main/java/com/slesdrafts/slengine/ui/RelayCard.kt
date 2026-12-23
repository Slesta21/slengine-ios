package com.slesdrafts.slengine.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slesdrafts.slengine.relay.MirrorRelay
import com.slesdrafts.slengine.relay.MirrorRelayServer
import com.slesdrafts.slengine.relay.NetworkAddresses
import com.slesdrafts.slengine.relay.RelayQualityProfile
import kotlinx.coroutines.delay

/**
 * "PC WLAN-Spiegelung" (iOS: PC WLAN-Stream-Relay in `BroadcastControlCard`). The phone's address is shown
 * masked (`http://•••.•••.•••.•••:47822`) unless the eye is tapped; "Link kopieren" copies the real link.
 */
@Composable
fun RelayCard() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(MirrorRelay.isEnabled) }
    var relay by remember { mutableStateOf(MirrorRelay.server.state) }
    var quality by remember { mutableStateOf(MirrorRelay.quality) }
    var reveal by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf(NetworkAddresses.streamUrl()) }
    var copied by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        val l: (MirrorRelayServer.State) -> Unit = { relay = it }
        MirrorRelay.observe(l)
        onDispose { MirrorRelay.remove(l) }
    }
    // Wi-Fi can change while the screen is open.
    LaunchedEffect(enabled) {
        while (enabled) {
            url = NetworkAddresses.streamUrl()
            delay(3000)
        }
    }
    LaunchedEffect(copied) {
        if (copied != null) {
            delay(1800)
            copied = null
        }
    }

    fun copy(suffix: String) {
        val u = NetworkAddresses.streamUrl() ?: return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Slengine Live", u + suffix))
        copied = suffix
    }

    Card(padding = 14.dp, gap = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { enabled = !enabled; MirrorRelay.setEnabled(context, enabled) }) {
            Column(Modifier.weight(1f)) {
                Text(t("Auf den PC spiegeln", "Mirror to PC"), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(t("Dein Handy-Bild im Browser, für Discord oder OBS", "Your phone screen in the browser, for Discord or OBS"), color = SlesColors.TextMuted, fontSize = 12.5.sp)
            }
            Spacer(Modifier.width(12.dp))
            Toggle(enabled)
        }
        if (!enabled) return@Card

        val status = when {
            !relay.isRunning -> t("Startet …", "Starting …")
            relay.viewerCount > 0 && relay.isReceivingFrames ->
                t("Überträgt an", "Streaming to") + " ${relay.viewerCount} PC" + if (relay.fps > 0) " · ${relay.fps} FPS" else ""
            relay.isReceivingFrames -> t("Bereit", "Ready") + (if (relay.fps > 0) " (${relay.fps} FPS)" else "") + t(" · Link im PC-Browser öffnen", " · open the link on your PC")
            relay.viewerCount > 0 -> t("PC verbunden · jetzt „Live starten“ tippen", "PC connected · now tap “Start live”")
            else -> t("Bereit · PC muss im selben WLAN sein", "Ready · PC must be on the same Wi-Fi")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(7.dp).clip(CircleShape)
                    .background(if (relay.isRunning) SlesColors.Green else SlesColors.Yellow)
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        url == null -> t("Handy mit WLAN verbinden", "Connect your phone to Wi-Fi")
                        reveal -> url!!
                        else -> NetworkAddresses.maskedUrl()
                    },
                    color = SlesColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(status, color = if (relay.isReceivingFrames) SlesColors.Green else SlesColors.TextMuted, fontSize = 12.sp)
            }
            if (url != null) {
                Box(
                    Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)).background(SlesColors.SurfaceElevated)
                        .clickable { reveal = !reveal },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (reveal) t("IP verbergen", "Hide IP") else t("IP anzeigen", "Show IP"),
                        tint = SlesColors.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    if (copied == "") t("Kopiert", "Copied") else t("Link kopieren", "Copy link"),
                    color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(SlesColors.TextPrimary)
                        .clickable { copy("") }.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (q in RelayQualityProfile.entries) {
                val sel = q == quality
                Text(
                    q.title,
                    color = if (sel) Color.Black else SlesColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp))
                        .background(if (sel) SlesColors.TextPrimary else SlesColors.SurfaceElevated)
                        .clickable { quality = q; MirrorRelay.setQuality(context, q) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            if (url != null) {
                Text(
                    if (copied == "/obs") t("Kopiert", "Copied") else t("OBS-Link", "OBS link"),
                    color = SlesColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(SlesColors.SurfaceElevated)
                        .border(1.dp, SlesColors.Hairline, RoundedCornerShape(6.dp))
                        .clickable { copy("/obs") }.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
        Text(
            t(
                "Die IP bleibt verdeckt, das Auge zeigt sie. „App-Fenster ohne Leiste (.bat)“ am PC versteckt auch dort die Adresse.",
                "Your IP stays hidden, tap the eye to show it. “App window without bar (.bat)” hides the address on the PC too."
            ),
            color = SlesColors.TextMuted, fontSize = 12.sp
        )
        val err = relay.errorMessage
        if (!err.isNullOrEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(err, color = SlesColors.Yellow, fontSize = 12.sp, maxLines = 2, modifier = Modifier.weight(1f))
                Text(
                    t("Neu starten", "Restart"), color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(SlesColors.Yellow)
                        .clickable { MirrorRelay.restart() }.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}
