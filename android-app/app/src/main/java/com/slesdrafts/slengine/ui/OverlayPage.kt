package com.slesdrafts.slengine.ui

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.slesdrafts.slengine.model.OverlayStyle
import com.slesdrafts.slengine.model.SlengineSettings

/** Choose the floating window by looking at it: swipe or tap a name, everything else follows at once. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun OverlayPage(settings: SlengineSettings, onUpdate: ((SlengineSettings) -> SlengineSettings) -> Unit) {
    val style = settings.overlayStyle
    val prefs = LocalContext.current.getSharedPreferences("slengine_hud", Context.MODE_PRIVATE)
    var scale by remember(style) { mutableFloatStateOf(prefs.getFloat(style.scaleKey, style.defaultScale)) }
    val pager = rememberPagerState(style.ordinal) { OverlayStyle.entries.size }
    val now by rememberUpdatedState(style)
    LaunchedEffect(pager.settledPage) { OverlayStyle.entries[pager.settledPage].let { s -> if (s != now) onUpdate { it.copy(overlayStyle = s) } } }
    LaunchedEffect(style) { if (pager.settledPage != style.ordinal) pager.animateScrollToPage(style.ordinal) }

    var large by remember { mutableStateOf(false) }
    if (large) FullSize(settings, scale) { large = false }

    Page {
        item("title") { PageTitle(t("Dein Overlay", "Your overlay"), t("So liegt es über dem Spiel. Wischen zum Wechseln, antippen für volle Größe.", "This is how it lies over the game. Swipe to switch, tap for full size.")) }
        item("preview") {
            val shape = RoundedCornerShape(18.dp)
            HorizontalPager(pager, Modifier.fillMaxWidth().aspectRatio(PreviewView.W / PreviewView.H).clip(shape).border(1.dp, SlesColors.HairlineStrong, shape)) { i ->
                val s = OverlayStyle.entries[i]
                OverlayPreview(settings, s, if (s == style) scale else null, Modifier.fillMaxSize().clickable(onClickLabel = t("Volle Größe", "Full size")) { large = true })
            }
        }
        item("looks") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OverlayStyle.entries.forEach { s -> Pill(t(s.labelDe, s.labelEn), s == style) { onUpdate { it.copy(overlayStyle = s) } } }
                }
                Text(describe(style), color = SlesColors.TextSecondary, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
        item("size") {
            Card(padding = 14.dp, gap = 4.dp) {
                val label = t("Größe", "Size")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(label, fontSize = 15.sp)
                    Slider(
                        scale, { scale = it }, Modifier.weight(1f).semantics { contentDescription = label },
                        valueRange = OverlayStyle.MIN_SCALE..OverlayStyle.MAX_SCALE,
                        onValueChangeFinished = { prefs.edit().putFloat(style.scaleKey, scale).apply() },
                        colors = SliderDefaults.colors(thumbColor = SlesColors.TextPrimary, activeTrackColor = SlesColors.TextPrimary, inactiveTrackColor = SlesColors.Hairline),
                    )
                    Text("${Math.round(scale * 100)} %", color = SlesColors.TextSecondary, fontSize = 13.sp)
                }
                Segmented(listOf(t("Flache Icons", "Flat icons"), t("3D-Figuren", "3D figures")), if (settings.overlayFigures) 1 else 0, Modifier.fillMaxWidth()) { i -> onUpdate { it.copy(overlayFigures = i == 1) } }
                ToggleRow(t("Brawler-Namen", "Brawler names"), settings.overlayNames) { v -> onUpdate { it.copy(overlayNames = v) } }
                ToggleRow(t("Meldung nach jedem Pick", "Message after each pick"), settings.pickMessage) { v -> onUpdate { it.copy(pickMessage = v) } }
                ToggleRow(t("Durchtippen", "Tap through"), settings.tapThrough) { v -> onUpdate { it.copy(tapThrough = v) } }
                if (android.os.Build.VERSION.SDK_INT >= 34) {
                    ToggleRow(t("Durch das Fenster lesen", "Read through the window"), settings.seeThrough) { v -> onUpdate { it.copy(seeThrough = v) } }
                    if (settings.seeThrough) Text(
                        t("Beim nächsten Live-Start in Android „Eine App“ und dann Brawl Stars wählen. So verdeckt das Fenster nichts mehr.", "At the next Live start, choose “A single app” in Android, then Brawl Stars. The window then hides nothing."),
                        color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp,
                    )
                }
                Text(
                    if (settings.tapThrough) t("Tipper gehen durch das Fenster ins Spiel. Zum Bedienen auf das Schloss am Fenster tippen.", "Taps go through the window into the game. To use the window, tap its lock.")
                    else if (style == OverlayStyle.SPIEL) t("Der runde Knopf öffnet im Spiel das Menü.", "In the game, the round button opens the menu.")
                    else t("Im Spiel: mit einem Finger verschieben, mit zwei Fingern Größe ändern, an den rechten Rand wischen zum Weglegen.", "In the game: move it with one finger, resize it with two, swipe it to the right edge to put it aside."),
                    color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
    }
}

/** About as large as in the game: on a phone held upright the picture is turned. */
@Composable
private fun FullSize(settings: SlengineSettings, scale: Float, onClose: () -> Unit) =
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        val close = t("Schließen", "Close")
        BoxWithConstraints(Modifier.fillMaxSize().background(SlesColors.Background).clickable(onClickLabel = close, onClick = onClose), contentAlignment = Alignment.Center) {
            val turned = maxHeight > maxWidth
            val ratio = PreviewView.W / PreviewView.H
            val size = if (turned) minOf(maxWidth, maxHeight / ratio).let { Modifier.size(it, it * ratio) } else minOf(maxHeight, maxWidth / ratio).let { Modifier.size(it * ratio, it) }
            OverlayPreview(settings, settings.overlayStyle, scale, size, turned)
        }
    }

@Composable
private fun describe(s: OverlayStyle) = when (s) {
    OverlayStyle.KLASSISCH -> t("Alles auf einer Karte: Draft, Vorschläge und Siegchance.", "Everything on one card: draft, suggestions and win chance.")
    OverlayStyle.UEBERTRAGUNG -> t("Breites Band wie im Turnier-Stream.", "A wide band like in a tournament stream.")
    OverlayStyle.KARTEN -> t("Vorschläge als Karten, dazu die Antwort und die Duelle.", "Suggestions as cards, plus the reply and the matchups.")
    OverlayStyle.INSEL -> t("Kleine Leiste mit dem besten Pick.", "A small bar with the best pick.")
    OverlayStyle.SOCKEL -> t("Flache Leiste am unteren Rand.", "A flat bar at the bottom edge.")
    OverlayStyle.FUGE -> t("Schmale Spalte zwischen Teams und Brawlern.", "A narrow column between teams and brawlers.")
    OverlayStyle.SPIEL -> t("Kleine Schilder direkt an den Picks.", "Small labels right at the picks.")
}

/** On the start page: which look is on, one tap away from another one. */
@Composable
fun OverlayRow(settings: SlengineSettings, onOpen: () -> Unit) {
    val s = settings.overlayStyle
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).border(1.dp, SlesColors.Hairline, shape).clickable(onClick = onOpen).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        val inner = RoundedCornerShape(10.dp)
        OverlayPreview(settings, s, null, Modifier.width(132.dp).aspectRatio(PreviewView.W / PreviewView.H).clip(inner))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(t("Overlay im Spiel", "Overlay in the game"), color = SlesColors.TextSecondary, fontSize = 13.sp, maxLines = 1)
            Text(t(s.labelDe, s.labelEn), fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        GlyphIcon(Glyph.Down, 16.dp, SlesColors.TextSecondary, Modifier.rotate(-90f))
    }
}
