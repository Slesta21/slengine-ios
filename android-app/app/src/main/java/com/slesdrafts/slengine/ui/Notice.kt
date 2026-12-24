package com.slesdrafts.slengine.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Once, before the first use: not approved by Supercell, used at one's own risk. Only the button lets it go; back leaves the app. */
@Composable
fun OwnRiskNotice(onLeave: () -> Unit) {
    val prefs = LocalContext.current.getSharedPreferences("slengine_notice", Context.MODE_PRIVATE)
    var open by remember { mutableStateOf(!prefs.getBoolean(OWN_RISK, false)) }
    if (!open) return
    Dialog(onLeave, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        OwnRiskCard({ prefs.edit().putBoolean(OWN_RISK, true).apply(); open = false }, onLeave)
    }
}

private const val OWN_RISK = "own_risk_1"

@Composable
internal fun OwnRiskCard(onAccept: () -> Unit, onLeave: () -> Unit) =
    Card(Modifier.padding(20.dp).widthIn(max = 420.dp), padding = 20.dp, gap = 18.dp) {
        Text(t("Bevor du startest", "Before you start"), fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t("Slengine ist ein inoffizielles Fan-Projekt. Supercell hat die App nicht erlaubt oder freigegeben.", "Slengine is an unofficial fan project. Supercell has not allowed or approved this app."), fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
            Text(t("Es ist nicht ausgeschlossen, dass die Nutzung gegen Spielregeln verstößt und Folgen für deinen Account hat.", "Using it may break the rules of the game and have consequences for your account."), color = SlesColors.TextSecondary, fontSize = 15.sp, lineHeight = 21.sp)
            Text(t("Du entscheidest selbst, ob du sie nutzt. Du nutzt sie auf eigene Gefahr und bist selbst dafür verantwortlich.", "You decide for yourself whether to use it. You use it at your own risk and are responsible for it yourself."), color = SlesColors.TextSecondary, fontSize = 15.sp, lineHeight = 21.sp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton(t("Verstanden, auf eigene Gefahr", "I understand, at my own risk"), Modifier.fillMaxWidth(), primary = true, onClick = onAccept)
            ActionButton(t("App schließen", "Close app"), Modifier.fillMaxWidth(), onClick = onLeave)
        }
    }
