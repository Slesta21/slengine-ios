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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SlesColors.Surface)
            .border(1.dp, if (enabled) SlesColors.Blue.copy(alpha = 0.45f) else SlesColors.Hairline, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("PC WLAN-Spiegelung (100% Live)", color = SlesColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Slengine bleibt live & sendet dein Handy-Bild an den PC-Browser – für Discord oder OBS.",
                    color = SlesColors.TextSecondary, fontSize = 11.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = enabled,
                onCheckedChange = {
                    enabled = it
                    MirrorRelay.setEnabled(context, it)
                },
                colors = SwitchDefaults.colors(checkedTrackColor = SlesColors.Blue, checkedThumbColor = SlesColors.TextPrimary)
            )
        }
        if (!enabled) return@Column

        val port = MirrorRelayServer.RELAY_PORT
        val status = when {
            !relay.isRunning -> "Starte Server auf Port $port …"
            relay.viewerCount > 0 && relay.isReceivingFrames ->
                "Überträgt live an ${relay.viewerCount} PC" + if (relay.fps > 0) " · ${relay.fps} FPS" else ""
            relay.isReceivingFrames -> "Stream bereit" + (if (relay.fps > 0) " (${relay.fps} FPS)" else "") + " · Link im PC-Browser öffnen"
            relay.viewerCount > 0 -> "PC verbunden · Jetzt „Live-Overlay starten“ tippen"
            else -> "Server bereit (Port $port) · Selbes WLAN nötig"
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
                        url == null -> "Handy mit WLAN verbinden …"
                        reveal -> url!!
                        else -> NetworkAddresses.maskedUrl()
                    },
                    color = SlesColors.Blue, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(status, color = if (relay.isReceivingFrames) SlesColors.Green else SlesColors.TextMuted, fontSize = 10.5.sp)
            }
            if (url != null) {
                Box(
                    Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)).background(SlesColors.SurfaceElevated)
                        .clickable { reveal = !reveal },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (reveal) "IP verbergen" else "IP anzeigen",
                        tint = SlesColors.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    if (copied == "") "Kopiert" else "Link kopieren",
                    color = Color.Black, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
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
                    color = if (sel) Color.Black else SlesColors.TextSecondary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp))
                        .background(if (sel) SlesColors.TextPrimary else SlesColors.SurfaceElevated)
                        .clickable { quality = q; MirrorRelay.setQuality(context, q) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            if (url != null) {
                Text(
                    if (copied == "/obs") "OBS kopiert" else "OBS-Link",
                    color = SlesColors.TextPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(SlesColors.SurfaceElevated)
                        .border(1.dp, SlesColors.Hairline, RoundedCornerShape(6.dp))
                        .clickable { copy("/obs") }.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
        Text(
            "Am PC im selben WLAN den Link öffnen. Die IP bleibt hier verdeckt (Auge zum Anzeigen). Am PC öffnet " +
                "„App-Fenster ohne Leiste (.bat)“ ein Fenster ohne Adressleiste – so ist auch dort keine IP zu sehen.",
            color = SlesColors.TextMuted, fontSize = 10.5.sp
        )
        val err = relay.errorMessage
        if (!err.isNullOrEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(err, color = SlesColors.Yellow, fontSize = 10.5.sp, maxLines = 2, modifier = Modifier.weight(1f))
                Text(
                    "Neu starten", color = Color.Black, fontSize = 10.5.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(SlesColors.Yellow)
                        .clickable { MirrorRelay.restart() }.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}
