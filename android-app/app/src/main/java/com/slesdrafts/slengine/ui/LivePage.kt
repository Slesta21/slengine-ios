package com.slesdrafts.slengine.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import com.slesdrafts.slengine.service.teamTip
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.service.CaptureWatch
import com.slesdrafts.slengine.update.AppUpdate

@Composable
internal fun LivePage(
    state: OverlayHudState, hasPermission: Boolean, feedback: String?, actions: MainActions,
    onUpdate: ((SlengineSettings) -> SlengineSettings) -> Unit, onOverlay: () -> Unit, onBoard: () -> Unit
) {
    val settings = state.settings
    val live = state.isLiveActive
    val snap = state.snapshot
    val wide = isWide()
    val space = barSpace()
    val preview = @Composable {
        LivePreview(state, onOverlay, onBoard)
        Spacer(Modifier.height(16.dp))
        val start = t("Live starten", "Start live")
        val open = t("Brawl Stars öffnen", "Open Brawl Stars")
        val action = when {
            !hasPermission -> actions.onRequestOverlayPermission
            live -> actions.onOpenGame
            else -> actions.onStartLive
        }
        ActionButton(if (live && hasPermission) open else start, Modifier.fillMaxWidth(), Glyph.Play,
            primary = true, height = 56.dp, onClick = action)
        if (live && hasPermission) {
            ActionButton(t("Overlay zeigen", "Show overlay"), Modifier.fillMaxWidth().padding(top = 8.dp),
                Glyph.Eye, onClick = actions.onShowOverlay)
        }
        val hint = when {
            !hasPermission -> t("Beim ersten Mal fragt Android nach „Über anderen Apps einblenden“.", "The first time, Android asks for “Display over other apps”.")
            state.captureProblem == CaptureWatch.Problem.BLACK -> t("Live neu starten und den ganzen Bildschirm freigeben", "Restart Live and share the whole screen")
            state.captureProblem != CaptureWatch.Problem.NONE -> t("Andere Aufnahme beenden, dann Live neu starten", "Stop other recordings, then restart Live")
            snap == null || state.mapUnreadable -> t("Stell Brawl Stars auf Englisch, sonst erkennt die Slengine manche Maps nicht.", "Set Brawl Stars to English, otherwise Slengine misses some maps.")
            else -> null
        }
        if (hint != null) Text(hint, Modifier.padding(top = 12.dp), color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
        if (live) {
            if (settings.overlayStyle == com.slesdrafts.slengine.model.OverlayStyle.FROST) TeamLiveStatus(state)
            Feedback(state, feedback)
        }
        else state.update?.takeUnless { it.popup || it.step == AppUpdate.Step.DONE }?.let { UpdateRow(it, actions) }
    }
    val controls = @Composable {
        if (wide) SectionTitle(t("Im Spiel", "In game"), Modifier.padding(vertical = 12.dp))
        MarkRows(settings, onUpdate, compact = true)
        Hairline()
        SwitchRow(t("Build anzeigen", "Show the build"), "", settings.showBuild) { v -> onUpdate { it.copy(showBuild = v) } }
        Hairline()
        SwitchRow(t("Durchtippen", "Tap through"), "", settings.tapThrough) { v -> onUpdate { it.copy(tapThrough = v) } }
        Hairline()
        SwitchRow(t("Im Match ausblenden", "Hide during the match"), "", settings.hideInMatch) { v -> onUpdate { it.copy(hideInMatch = v) } }
        Hairline()
        Text(t("Durchsichtiger Hintergrund", "See-through background"), Modifier.padding(top = 16.dp), fontWeight = FontWeight.Bold, fontSize = 15.5.sp)
        FadeRow(settings.glass, t("Durchsichtiger Hintergrund", "See-through background"), 0..SlengineSettings.MAX_GLASS, showLabel = false) { v -> onUpdate { it.copy(glass = v) } }
        if (!live && snap != null) ActionButton(t("Draft", "Draft") + " · " + MapCatalog.shownName(snap.mapKey, snap.mapName), Modifier.fillMaxWidth(), Glyph.Swords, onClick = onBoard)
    }
    val scroll = Modifier.verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = space)
    if (wide) Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        Column(Modifier.weight(1.5f).then(scroll)) { preview() }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = space)) { controls() }
    } else Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).then(scroll)) {
        preview()
        Spacer(Modifier.height(8.dp))
        controls()
    }
}

@Composable
private fun LivePreview(state: OverlayHudState, onOverlay: () -> Unit, onBoard: () -> Unit) {
    val settings = state.settings
    val style = settings.overlayStyle
    val live = if (state.isLiveActive) state.copy(diagnosticText = "") else null
    var ban by rememberSaveable { mutableStateOf(false) }
    var large by rememberSaveable { mutableStateOf(false) }
    val showBans = if (live == null) ban else live.snapshot?.phase == DraftPhase.BAN
    val scene = if (showBans) PreviewScene.Ban else PreviewScene.Next
    if (large) FullSize(settings, null, scene, live) { large = false }
    val previewLabel = t("Overlay-Vorschau", "Overlay preview")
    val styleName = t(style.labelDe, style.labelEn)
    val compactTitle = LocalDensity.current.fontScale > 1.2f
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOverlay).padding(bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            if (live == null) Text(previewLabel, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = SlesColors.TextSecondary)
            Text(styleName, fontSize = if (compactTitle) 26.sp else 36.sp, lineHeight = if (compactTitle) 30.sp else 40.sp,
                letterSpacing = (-1).sp, fontWeight = FontWeight.ExtraBold)
        }
        Text(t("Stil", "Style"), fontSize = 15.sp, fontWeight = FontWeight.Bold)
        GlyphIcon(Glyph.Next)
    }
    val fullSize = t("Volle Größe", "Full size")
    val expand = { large = true }
    Box(Modifier.fillMaxWidth().aspectRatio(PreviewView.W / PreviewView.H).clip(RoundedCornerShape(16.dp))
        .semantics { contentDescription = "$previewLabel: $styleName" }
        .clickable(onClickLabel = fullSize, role = Role.Button, onClick = expand)) {
        OverlayPreview(settings, style, null, Modifier.fillMaxSize(), scene = scene, live = live)
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (live == null) Tabs(listOf(t("Ban-Phase", "Ban phase"), t("Dein Pick", "Your pick")),
            if (ban) 0 else 1, Modifier.weight(1f)) { ban = it == 0 }
        else if (live.snapshot != null) Row(
            Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = t("Draft", "Draft"), onClick = onBoard).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(MapCatalog.shownName(live.snapshot.mapKey, live.snapshot.mapName), Modifier.weight(1f, fill = false), fontWeight = FontWeight.Bold, fontSize = 17.sp)
            GlyphIcon(Glyph.Next)
        } else Text(t("Warte auf Brawl Stars …", "Waiting for Brawl Stars …"),
            Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = expand).semantics { contentDescription = fullSize },
            contentAlignment = Alignment.Center) { GlyphIcon(Glyph.Grow, 22.dp) }
    }
}

/** Frost: what the team could take next. */
@Composable
private fun TeamLiveStatus(state: OverlayHudState) {
    val tip = teamTip(state) ?: return
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(t("Team-Pick live", "Team pick live"), fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(tip.names, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, lineHeight = 18.sp)
    }
}
