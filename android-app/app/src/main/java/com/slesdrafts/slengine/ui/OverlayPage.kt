package com.slesdrafts.slengine.ui

import android.animation.ValueAnimator
import android.os.Build
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.platform.LocalLifecycleOwner
import kotlinx.coroutines.delay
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

private const val RATIO = PreviewView.W / PreviewView.H

/** Which moment of a draft the large picture shows. */
private val MOMENTS = listOf(PreviewScene.Ban, PreviewScene.Next, PreviewScene.Rated)

/** Choose the floating window by looking at it: every look and every option is shown by the real window. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OverlayPage(settings: SlengineSettings, onUpdate: ((SlengineSettings) -> SlengineSettings) -> Unit) {
    val style = settings.overlayStyle
    val prefs = LocalContext.current.getSharedPreferences("slengine_hud", Context.MODE_PRIVATE)
    var scale by remember(style) { mutableFloatStateOf(prefs.getFloat(style.scaleKey, style.defaultScale)) }
    fun resize(v: Float) { scale = v; prefs.edit().putFloat(style.scaleKey, v).apply() }
    val pager = rememberPagerState(style.ordinal) { OverlayStyle.entries.size }
    val now by rememberUpdatedState(style)
    LaunchedEffect(pager.settledPage) { OverlayStyle.entries[pager.settledPage].let { s -> if (s != now) onUpdate { it.copy(overlayStyle = s) } } }
    LaunchedEffect(style) { if (pager.settledPage != style.ordinal) pager.animateScrollToPage(style.ordinal) }
    val gallery = rememberLazyListState(style.ordinal)
    LaunchedEffect(style) { if (gallery.layoutInfo.visibleItemsInfo.none { it.index == style.ordinal && it.offset >= 0 && it.offset + it.size <= gallery.layoutInfo.viewportEndOffset }) gallery.animateScrollToItem(style.ordinal) }

    val moves = remember { ValueAnimator.areAnimatorsEnabled() }
    // The draft goes on by itself until a moment is chosen by hand.
    var held by remember { mutableStateOf(!moves) }
    var moment by remember { mutableIntStateOf(1) }
    if (!held) WhileVisible(Unit) { while (true) { delay(3_600); moment = (moment + 1) % MOMENTS.size } }
    var covered by remember { mutableIntStateOf(0) }

    var large by remember { mutableStateOf(false) }
    if (large) FullSize(settings, scale, MOMENTS[moment]) { large = false }

    Page {
        item("title") { PageTitle(t("Dein Overlay", "Your overlay"), t("So liegt es über dem Spiel. Wischen zum Wechseln, antippen für volle Größe.", "This is how it lies over the game. Swipe to switch, tap for full size.")) }
        item("preview") {
            val shape = RoundedCornerShape(18.dp)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalPager(pager, Modifier.fillMaxWidth().aspectRatio(RATIO).clip(shape).border(1.dp, SlesColors.HairlineStrong, shape)) { i ->
                    val s = OverlayStyle.entries[i]
                    OverlayPreview(settings, s, if (s == style) scale else null, Modifier.fillMaxSize().clickable(onClickLabel = t("Volle Größe", "Full size")) { large = true },
                        scene = MOMENTS[moment], onCovered = if (s == style) ({ covered = it }) else null)
                }
                Segmented(listOf(t("Ban-Phase", "Ban phase"), t("Dein Pick", "Your pick"), t("Bewertung", "Rating")), moment, Modifier.fillMaxWidth(), 40.dp) { moment = it; held = true }
            }
        }
        item("looks") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Section(t("Stil", "Style"))
                LazyRow(state = gallery, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(OverlayStyle.entries, { it.id }) { s -> LookCard(settings, s, s == style) { onUpdate { it.copy(overlayStyle = s) } } }
                }
                Text(describe(style), color = SlesColors.TextSecondary, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
        item("size") {
            Card(padding = 14.dp, gap = 6.dp) {
                val label = t("Größe", "Size")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (covered > 0) Text(t("Verdeckt", "Covers") + " $covered %", color = SlesColors.TextSecondary, fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Slider(
                        scale, { scale = it }, Modifier.weight(1f).semantics { contentDescription = label },
                        valueRange = OverlayStyle.MIN_SCALE..OverlayStyle.MAX_SCALE,
                        onValueChangeFinished = { resize(scale) },
                        colors = SliderDefaults.colors(thumbColor = SlesColors.TextPrimary, activeTrackColor = SlesColors.TextPrimary, inactiveTrackColor = SlesColors.Hairline),
                    )
                    val usual = kotlin.math.abs(scale - style.defaultScale) < .005f
                    Text(if (usual) "Standard" else "${Math.round(scale * 100)} %", color = if (usual) SlesColors.TextSecondary else SlesColors.TextPrimary, fontSize = 13.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !usual, onClickLabel = "Standard") { resize(style.defaultScale) }.padding(vertical = 8.dp))
                }
                Text(
                    if (style == OverlayStyle.SPIEL) t("Der runde Knopf öffnet im Spiel das Menü.", "In the game, the round button opens the menu.")
                    else t("Im Spiel: mit einem Finger verschieben, mit zwei Fingern Größe ändern, an den rechten Rand wischen zum Weglegen.", "In the game: move it with one finger, resize it with two, swipe it to the right edge to put it aside."),
                    color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
        item("pictures") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Section(t("Vorschläge", "Suggestions"))
                Pair2(
                    { m -> ChoiceCard(t("Flache Icons", "Flat icons"), !settings.overlayFigures, true, m, settings.copy(overlayFigures = false), scale) { onUpdate { it.copy(overlayFigures = false) } } },
                    { m -> ChoiceCard(t("3D-Figuren", "3D figures"), settings.overlayFigures, false, m, settings.copy(overlayFigures = true), scale) { onUpdate { it.copy(overlayFigures = true) } } },
                )
            }
        }
        item("names") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Section(t("Brawler-Namen", "Brawler names"))
                Pair2(
                    { m -> ChoiceCard(t("Mit Namen", "With names"), settings.overlayNames, true, m, settings.copy(overlayNames = true), scale) { onUpdate { it.copy(overlayNames = true) } } },
                    { m -> ChoiceCard(t("Ohne Namen", "Without names"), !settings.overlayNames, false, m, settings.copy(overlayNames = false), scale) { onUpdate { it.copy(overlayNames = false) } } },
                )
            }
        }
        item("message") {
            var rated by remember { mutableStateOf(true) }
            if (moves) WhileVisible(style) { while (true) { delay(if (rated) 4_200 else 1_400); rated = !rated } }
            FeatureCard(
                t("Meldung nach jedem Pick", "Message after each pick"), t("Sagt sofort, wie gut der Pick war.", "Says at once how good the pick was."),
                settings.pickMessage, Tag.Recommended, { v -> onUpdate { it.copy(pickMessage = v) } },
            ) { m -> OverlayPreview(settings.copy(pickMessage = true, tapThrough = false), style, scale, m, scene = if (rated) PreviewScene.Rated else PreviewScene.Next, close = true) }
        }
        item("tap") {
            FeatureCard(
                t("Durchtippen", "Tap through"), t("Tipper gehen durch das Fenster ins Spiel. Zum Bedienen auf das Schloss am Fenster tippen.", "Taps go through the window into the game. To use the window, tap its lock."),
                settings.tapThrough, Tag.Recommended, { v -> onUpdate { it.copy(tapThrough = v) } },
            ) { m -> OverlayPreview(settings.copy(tapThrough = true), style, scale, m, scene = PreviewScene.Tap, moving = moves) }
        }
        if (Build.VERSION.SDK_INT >= 34) item("through") {
            FeatureCard(
                t("Durch das Fenster lesen", "Read through the window"),
                if (settings.seeThrough) t("Beim nächsten Live-Start in Android „Eine App“ und dann Brawl Stars wählen. So verdeckt das Fenster nichts mehr.", "At the next Live start, choose “A single app” in Android, then Brawl Stars. The window then hides nothing.")
                else t("Liest den Draft auch unter dem Fenster.", "Also reads the draft underneath the window."),
                settings.seeThrough, Tag.Trial, { v -> onUpdate { it.copy(seeThrough = v) } },
            ) { m -> OverlayPreview(settings.copy(tapThrough = false), style, scale, m, scene = PreviewScene.Scan, moving = moves) }
        }
    }
}

/** Runs only while the page is really in front: nothing moves behind the game. */
@Composable
private fun WhileVisible(key: Any, block: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(key, owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { block() } }
}

@Composable
private fun Section(text: String) = Text(text, fontSize = 20.sp, letterSpacing = (-0.4).sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp, top = 8.dp))

private enum class Tag { Recommended, Trial }

@Composable
private fun TagLabel(tag: Tag) {
    val shape = RoundedCornerShape(7.dp)
    val strong = tag == Tag.Recommended
    Text(
        if (strong) t("Empfohlen", "Recommended") else t("Im Test", "In testing"),
        color = if (strong) Color.Black else SlesColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        modifier = Modifier.clip(shape).background(if (strong) SlesColors.TextPrimary else Color.Transparent)
            .then(if (strong) Modifier else Modifier.border(1.dp, SlesColors.HairlineStrong, shape)).padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

/** The mark of the chosen card; an empty ring on the others. */
@Composable
private fun Chosen(on: Boolean) = Box(
    Modifier.size(20.dp).clip(CircleShape).background(if (on) SlesColors.TextPrimary else Color.Transparent).border(1.5.dp, if (on) SlesColors.TextPrimary else SlesColors.HairlineStrong, CircleShape),
    contentAlignment = Alignment.Center,
) { if (on) GlyphIcon(Glyph.Check, 13.dp, Color.Black) }

private fun Modifier.card(selected: Boolean): Modifier {
    val shape = RoundedCornerShape(18.dp)
    return clip(shape).background(SlesColors.Surface).border(if (selected) 2.dp else 1.dp, if (selected) SlesColors.TextPrimary else SlesColors.Hairline, shape)
}

/** One look in the gallery: the whole screen with the window on it, what it is good for, and whether it is on. */
@Composable
private fun LookCard(settings: SlengineSettings, s: OverlayStyle, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.width(196.dp).card(selected).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OverlayPreview(settings.copy(tapThrough = false), s, null, Modifier.fillMaxWidth().aspectRatio(RATIO).clip(RoundedCornerShape(11.dp)))
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(t(s.labelDe, s.labelEn), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Box(Modifier.height(21.dp), contentAlignment = Alignment.CenterStart) {
                    if (s == OverlayStyle.KLASSISCH) TagLabel(Tag.Recommended) else Text(purpose(s), color = SlesColors.TextSecondary, fontSize = 12.5.sp, maxLines = 1)
                }
            }
            Chosen(selected)
        }
    }
}

/** Two cards next to each other. */
@Composable
private fun Pair2(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { a(Modifier.weight(1f)); b(Modifier.weight(1f)) }

/** One of two variants, shown by the window of the chosen look. */
@Composable
private fun ChoiceCard(label: String, selected: Boolean, recommended: Boolean, modifier: Modifier, shown: SlengineSettings, scale: Float, onClick: () -> Unit) {
    Column(modifier.card(selected).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OverlayPreview(shown.copy(tapThrough = false), shown.overlayStyle, scale, Modifier.fillMaxWidth().aspectRatio(1.35f).clip(RoundedCornerShape(11.dp)), close = true)
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(label, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Box(Modifier.height(21.dp), contentAlignment = Alignment.CenterStart) { if (recommended) TagLabel(Tag.Recommended) }
            }
            Chosen(selected)
        }
    }
}

/** An option that is on or off, with a moving example of what it does. */
@Composable
private fun FeatureCard(label: String, text: String, on: Boolean, tag: Tag, onChange: (Boolean) -> Unit, example: @Composable (Modifier) -> Unit) {
    Column(Modifier.fillMaxWidth().card(false).toggleable(on, role = Role.Switch, onValueChange = onChange).padding(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        example(Modifier.fillMaxWidth().aspectRatio(RATIO).clip(RoundedCornerShape(11.dp)))
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TagLabel(tag)
                Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(text, color = SlesColors.TextSecondary, fontSize = 13.5.sp, lineHeight = 18.5.sp)
            }
            Toggle(on)
        }
    }
}

/** About as large as in the game: on a phone held upright the picture is turned. */
@Composable
private fun FullSize(settings: SlengineSettings, scale: Float, scene: PreviewScene, onClose: () -> Unit) =
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        val close = t("Schließen", "Close")
        BoxWithConstraints(Modifier.fillMaxSize().background(SlesColors.Background).clickable(onClickLabel = close, onClick = onClose), contentAlignment = Alignment.Center) {
            val turned = maxHeight > maxWidth
            val ratio = PreviewView.W / PreviewView.H
            val size = if (turned) minOf(maxWidth, maxHeight / ratio).let { Modifier.size(it, it * ratio) } else minOf(maxHeight, maxWidth / ratio).let { Modifier.size(it * ratio, it) }
            OverlayPreview(settings, settings.overlayStyle, scale, size, turned, scene)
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

/** In two words, for whom a look is made. */
@Composable
private fun purpose(s: OverlayStyle) = when (s) {
    OverlayStyle.KLASSISCH -> t("Zeigt alles", "Shows everything")
    OverlayStyle.UEBERTRAGUNG -> t("Für Streams", "For streams")
    OverlayStyle.KARTEN -> t("Mit Duellen", "With matchups")
    OverlayStyle.INSEL -> t("Klein und knapp", "Small and brief")
    OverlayStyle.SOCKEL -> t("Ganz flach", "Very flat")
    OverlayStyle.FUGE -> t("Schmal", "Narrow")
    OverlayStyle.SPIEL -> t("Direkt am Pick", "Right at the pick")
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
