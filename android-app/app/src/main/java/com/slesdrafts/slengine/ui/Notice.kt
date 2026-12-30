package com.slesdrafts.slengine.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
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

/**
 * Once, before the first use: not approved by Supercell, used at one's own risk. Only tick and button let it go; back leaves the app.
 * Which wording was accepted and when stays on the phone; a new wording asks again.
 */
@Composable
fun OwnRiskNotice(onLeave: () -> Unit) {
    val prefs = LocalContext.current.getSharedPreferences("slengine_notice", Context.MODE_PRIVATE)
    var open by remember { mutableStateOf(prefs.getInt("accepted_terms", 0) < TERMS) }
    if (!open) return
    Dialog(onLeave, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        OwnRiskCard({ prefs.edit().putInt("accepted_terms", TERMS).putLong("accepted_at", System.currentTimeMillis()).apply(); open = false }, onLeave)
    }
}

/** Raise it whenever the meaning of the texts below changes. */
private const val TERMS = 2

@Composable
internal fun OwnRiskCard(onAccept: () -> Unit, onLeave: () -> Unit) {
    var read by rememberSaveable { mutableStateOf(false) }
    var terms by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.padding(20.dp).widthIn(max = 420.dp), padding = 20.dp, gap = 14.dp) {
        Text(t("Bevor du startest", "Before you start"), fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (terms) TermsOfUse() else {
                Text(com.slesdrafts.slengine.model.Edition.named(t("Slengine ist ein inoffizielles Fan-Projekt. Supercell hat die App nicht erlaubt oder freigegeben.", "Slengine is an unofficial fan project. Supercell has not allowed or approved this app.")), fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
                Text(t("Es ist nicht ausgeschlossen, dass die Nutzung gegen Spielregeln verstößt und Folgen für deinen Account hat.", "Using it may break the rules of the game and have consequences for your account."), color = SlesColors.TextSecondary, fontSize = 15.sp, lineHeight = 21.sp)
            }
        }
        Text(
            if (terms) t("Zurück", "Back") else t("Nutzungsbedingungen", "Terms of use"), fontSize = 14.sp, fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline,
            modifier = Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { terms = !terms }.wrapContentHeight()
        )
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(read, role = Role.Checkbox) { read = it },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val shape = RoundedCornerShape(7.dp)
            Box(
                Modifier.size(24.dp).clip(shape).background(if (read) SlesColors.TextPrimary else SlesColors.SurfaceElevated).border(1.5.dp, if (read) SlesColors.TextPrimary else SlesColors.TextSecondary, shape),
                contentAlignment = Alignment.Center
            ) { if (read) GlyphIcon(Glyph.Check, 16.dp, Color.Black) }
            Text(com.slesdrafts.slengine.model.Edition.named(t("Ich habe das gelesen und nutze Slengine auf eigene Gefahr.", "I have read this and use Slengine at my own risk.")), fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton(t("Weiter", "Continue"), Modifier.fillMaxWidth(), primary = true, enabled = read, onClick = onAccept)
            ActionButton(t("App schließen", "Close app"), Modifier.fillMaxWidth(), onClick = onLeave)
        }
    }
}

/** Also in the settings, to read again. */
@Composable
internal fun TermsOfUse() = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    for (s in listOf(
        com.slesdrafts.slengine.model.Edition.named(t("Slengine ist kostenlos. Vorschläge können falsch sein, und die App kann jederzeit ausfallen.", "Slengine is free. Suggestions can be wrong, and the app can stop working at any time.")),
        t("Du bist selbst dafür verantwortlich, dich an die Regeln des Spiels zu halten.", "You are responsible for following the rules of the game."),
        t("Bei Vorsatz, grober Fahrlässigkeit, Verletzungen von Leben, Körper oder Gesundheit und wo das Gesetz es verlangt, gilt die gesetzliche Haftung. Im Übrigen ist die Haftung ausgeschlossen, soweit das Gesetz es erlaubt.", "Statutory liability applies for intent, gross negligence, injury to life, body or health, and wherever the law requires it. Otherwise liability is excluded as far as the law allows."),
        t("Wenn du unter 18 bist, frag vorher deine Eltern.", "If you are under 18, ask your parents first.")
    )) Text(s, color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
}
