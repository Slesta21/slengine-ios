package com.slesdrafts.slengine.ui

import android.animation.ValueAnimator
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.slesdrafts.slengine.model.MarkStyle
import com.slesdrafts.slengine.model.OverlayStyle
import com.slesdrafts.slengine.model.SlengineSettings

private const val RATIO = PreviewView.W / PreviewView.H

/** Which moment of a draft the large picture shows. */
private val MOMENTS = listOf(PreviewScene.Ban, PreviewScene.Next, PreviewScene.Rated)

/** Choose the floating window by looking at it: the real window on top shows every change below at once. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OverlayPage(settings: SlengineSettings, onUpdate: ((SlengineSettings) -> SlengineSettings) -> Unit) {
    val style = settings.overlayStyle
    val prefs = LocalContext.current.getSharedPreferences("slengine_hud", Context.MODE_PRIVATE)
    var scale by remember(style) { mutableFloatStateOf(prefs.getFloat(style.scaleKey, style.defaultScale)) }
    fun resize(v: Float) { scale = v; prefs.edit().putFloat(style.scaleKey, v).apply() }
    val moves = remember(settings.reduceMotion) { !settings.reduceMotion && ValueAnimator.areAnimatorsEnabled() }
    val pager = rememberPagerState(style.ordinal) { OverlayStyle.entries.size }
    val now by rememberUpdatedState(style)
    LaunchedEffect(pager.settledPage) { OverlayStyle.entries[pager.settledPage].let { s -> if (s != now) onUpdate { it.copy(overlayStyle = s) } } }
    LaunchedEffect(style) { if (pager.settledPage != style.ordinal) { if (moves) pager.animateScrollToPage(style.ordinal) else pager.scrollToPage(style.ordinal) } }

    // The draft goes on by itself until a moment is chosen by hand.
    var held by remember { mutableStateOf(false) }
    var moment by remember { mutableIntStateOf(1) }
    /** What was just switched on is played in the large picture. */
    var demo by remember { mutableStateOf<PreviewScene?>(null) }
    if (moves && !held && demo == null) WhileVisible(Unit) { while (true) { delay(3_600); moment = (moment + 1) % MOMENTS.size } }
    var covered by remember { mutableIntStateOf(0) }
    val scene = demo ?: MOMENTS[moment]
    val shown = if (scene == PreviewScene.Scan) settings.copy(tapThrough = false) else settings

    var large by remember { mutableStateOf(false) }
    if (large) FullSize(settings, scale, MOMENTS[moment]) { large = false }
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Page {
        item("title") { PageTitle(t("Overlay", "Overlay")) }
        item("preview") {
            val shape = RoundedCornerShape(18.dp)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalPager(pager, Modifier.fillMaxWidth().aspectRatio(RATIO).clip(shape).border(1.dp, SlesColors.HairlineStrong, shape)) { i ->
                    val s = OverlayStyle.entries[i]
                    OverlayPreview(shown, s, if (s == style) scale else null, Modifier.fillMaxSize().clickable(onClickLabel = t("Volle Größe", "Full size")) { large = true },
                        scene = scene, moving = moves, onCovered = if (s == style) ({ covered = it }) else null)
                }
                Segmented(listOf(t("Ban-Phase", "Ban phase"), t("Dein Pick", "Your pick"), t("Bewertung", "Rating")), if (demo == null) moment else -1, Modifier.fillMaxWidth(), 40.dp) { moment = it; held = true; demo = null }
            }
        }
        item("tabs") { Tabs(listOf(t("Stil", "Style"), t("Markieren", "Marks"), t("Anzeige", "Display"), t("Verhalten", "Behavior")), tab) {
            tab = it; demo = null
            // The marks belong to the own pick: that moment stays while they are chosen.
            if (it == 1) { moment = 1; held = true }
        } }
        when (tab) {
            0 -> items(OverlayStyle.entries.chunked(2), { it[0].id }) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { s -> LookCard(settings, s, s == style, Modifier.weight(1f)) { onUpdate { it.copy(overlayStyle = s) } } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            1 -> item("marks") { MarkCards(settings, scale) { change -> onUpdate(change); moment = 1; held = true; demo = null } }
            2 -> {
                item("size") { SizeCard(style, scale, covered, { scale = it }) { resize(it) } }
                item("pictures") {
                    Group(t("Vorschläge", "Suggestions")) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((label, figures, mix) in listOf(Triple(t("Flach", "Flat"), false, false), Triple("Mix", true, true), Triple("3D", true, false))) {
                                val on = settings.overlayFigures == figures && (!figures || settings.overlayMix == mix)
                                ChoiceCard(label, on, Modifier.weight(1f), settings.copy(overlayFigures = figures, overlayMix = mix), scale, true) { onUpdate { it.copy(overlayFigures = figures, overlayMix = mix) } }
                            }
                        }
                    }
                }
                item("looks") {
                    Section(gap = 0.dp) {
                        SwitchRow(t("Brawler-Namen", "Brawler names"), null, settings.overlayNames) { v -> onUpdate { it.copy(overlayNames = v) } }
                        Hairline()
                        SwitchRow(t("Brawler-Farben", "Brawler colors"), t("Jeder Brawler bekommt seine eigene Farbe als Rahmen.", "Every brawler gets a frame in its own color."), settings.overlayColors) { v -> onUpdate { it.copy(overlayColors = v) } }
                        Hairline()
                        Text(t("Durchsichtiger Hintergrund", "See-through background"), fontSize = 15.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 17.dp))
                        FadeRow(settings.glass, t("Hintergrund", "Background"), 0..SlengineSettings.MAX_GLASS) { v -> onUpdate { it.copy(glass = v) }; demo = null }
                    }
                }
            }
            else -> {
                fun play(on: Boolean, s: PreviewScene) { demo = if (on) s else null }
                item("game") {
                    Section(gap = 0.dp) {
                        SwitchRow(t("Meldung nach jedem Pick", "Message after each pick"), t("Sagt sofort, wie gut der Pick war.", "Says at once how good the pick was."), settings.pickMessage) { v ->
                        onUpdate { it.copy(pickMessage = v) }; demo = null; moment = MOMENTS.indexOf(PreviewScene.Rated); held = true
                    }
                        Hairline()
                        SwitchRow(t("Im Match ausblenden", "Hide during the match"), t("Nach dem Draft verschwindet das Overlay und kommt beim nächsten zurück.", "After the draft the overlay disappears and comes back with the next one."), settings.hideInMatch) { v -> onUpdate { it.copy(hideInMatch = v) } }
                        Hairline()
                        SwitchRow(t("Durchtippen", "Tap through"), t("Tipper gehen durch das Fenster ins Spiel. Zum Bedienen auf das Schloss am Fenster tippen.", "Taps go through the window into the game. To use the window, tap its lock."), settings.tapThrough) { v ->
                        onUpdate { it.copy(tapThrough = v) }; play(v, PreviewScene.Tap)
                    }
                        if (settings.tapThrough) FadeRow(settings.tapFade, t("Transparenz", "Transparency"), SlengineSettings.MIN_FADE..SlengineSettings.MAX_FADE) { v -> onUpdate { it.copy(tapFade = v) }; play(true, PreviewScene.Tap) }
                    }
                }
                item("device") {
                    Group(t("Für dein Gerät", "For your device")) {
                        Section(gap = 0.dp) {
                            SwitchRow(t("Reduzierte Animationen", "Reduced animations"), t("Für langsame Geräte: Das Fenster wechselt sofort, ohne Übergänge.", "For slow devices: the window changes at once, without transitions."), settings.reduceMotion) { v -> onUpdate { it.copy(reduceMotion = v) } }
                            if (Build.VERSION.SDK_INT >= 34) {
                                Hairline()
                                SwitchRow(
                            t("Durch das Fenster lesen", "Read through the window"),
                            if (settings.seeThrough) t("Beim nächsten Live-Start in Android „Eine App“ und dann Brawl Stars wählen. So verdeckt das Fenster nichts mehr.", "At the next Live start, choose “A single app” in Android, then Brawl Stars. The window then hides nothing.")
                            else t("Liest den Draft auch unter dem Fenster.", "Also reads the draft underneath the window."),
                            settings.seeThrough, Tag.Trial) { v -> onUpdate { it.copy(seeThrough = v) }; play(v, PreviewScene.Scan) }
                            }
                        }
                    }
                }
                item("reset") {
                    var sure by remember { mutableStateOf(false) }
                    ActionButton(if (sure) t("Wirklich zurücksetzen?", "Really reset?") else t("Overlay zurücksetzen", "Reset overlay"), Modifier.fillMaxWidth()) {
                        if (sure) { onUpdate { it.withDefaultOverlay() }; resize(style.defaultScale); demo = null }
                        sure = !sure
                    }
                }
            }
        }
    }
}

@Composable
private fun SizeCard(style: OverlayStyle, scale: Float, covered: Int, onMove: (Float) -> Unit, onSet: (Float) -> Unit) = Section(gap = 6.dp) {
    val label = t("Größe", "Size")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (covered > 0) Text(t("Verdeckt", "Covers") + " $covered %", color = SlesColors.TextSecondary, fontSize = 13.sp)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val view = LocalView.current
        val percent = style.percentOf(scale)
        val span = OverlayStyle.MAX_SCALE - OverlayStyle.MIN_SCALE
        Box(Modifier.weight(1f)) {
            // The mark of 100 %, where the slider holds on.
            Box(Modifier.matchParentSize().padding(horizontal = 1.dp), contentAlignment = BiasAlignment((style.defaultScale - OverlayStyle.MIN_SCALE) / span * 2 - 1, 0f)) {
                Box(Modifier.size(2.dp, 26.dp).background(SlesColors.TextSecondary, CircleShape))
            }
            Slider(
                style.fingerOf(scale), {
                    val size = style.sizeOf(it)
                    if (percent != 100 && style.percentOf(size) == 100) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onMove(size)
                }, Modifier.semantics { contentDescription = label },
                valueRange = OverlayStyle.MIN_SCALE..OverlayStyle.MAX_SCALE,
                onValueChangeFinished = { onSet(scale) },
                colors = SliderDefaults.colors(thumbColor = SlesColors.TextPrimary, activeTrackColor = SlesColors.TextPrimary, inactiveTrackColor = SlesColors.Hairline),
            )
        }
        Text("$percent %", color = if (percent == 100) SlesColors.TextPrimary else SlesColors.TextSecondary, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, maxLines = 1,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = percent != 100, onClickLabel = "100 %") { onSet(style.defaultScale) }.width(54.dp).padding(vertical = 8.dp))
    }
    Text(
        if (style == OverlayStyle.SPIEL) t("Der runde Knopf öffnet im Spiel das Menü.", "In the game, the round button opens the menu.")
        else t("Im Spiel: mit einem Finger verschieben, mit zwei Fingern Größe ändern, an den rechten Rand wischen zum Weglegen.", "In the game: move it with one finger, resize it with two, swipe it to the right edge to put it aside."),
        color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
}

/** How much of the game shines through the window. */
@Composable
private fun FadeRow(fade: Int, label: String, range: IntRange, onSet: (Int) -> Unit) = Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    var at by remember(fade) { mutableIntStateOf(fade) }
    Text(label, fontSize = 13.5.sp, color = SlesColors.TextSecondary, maxLines = 1)
    Slider(
        at.toFloat(), { v -> val n = Math.round(v / 5) * 5; if (n != at) { at = n; onSet(n) } }, Modifier.weight(1f).semantics { contentDescription = label },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        colors = SliderDefaults.colors(thumbColor = SlesColors.TextPrimary, activeTrackColor = SlesColors.TextPrimary, inactiveTrackColor = SlesColors.Hairline),
    )
    Text("$at %", fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(46.dp))
}

/** The parts of the page; quieter than [Segmented], which belongs to the picture above. */
@Composable
private fun Tabs(names: List<String>, selected: Int, onSelect: (Int) -> Unit) = Box(Modifier.fillMaxWidth().padding(top = 6.dp)) {
    Hairline(Modifier.align(Alignment.BottomCenter))
    Row(Modifier.fillMaxWidth()) {
        names.forEachIndexed { i, name ->
            val on = i == selected
            Box(Modifier.weight(name.length + 3f).height(48.dp).selectable(on, role = Role.Tab) { onSelect(i) }, contentAlignment = Alignment.Center) {
                Text(name, color = if (on) SlesColors.TextPrimary else SlesColors.TextSecondary, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (on) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).background(SlesColors.TextPrimary))
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    SectionTitle(title, Modifier.padding(start = 4.dp))
    content()
}

/** Runs only while the page is really in front: nothing moves behind the game. */
@Composable
private fun WhileVisible(key: Any, block: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(key, owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { block() } }
}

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

/** The picture of a choice; a white frame around the chosen one. */
private fun Modifier.choice(selected: Boolean): Modifier {
    val shape = RoundedCornerShape(14.dp)
    return clip(shape).then(if (selected) Modifier.border(2.dp, SlesColors.TextPrimary, shape) else Modifier)
}

/** Classic shows the most; on a phone it covers too much of the grid. */
@Composable
private fun recommendedStyle() = if (LocalConfiguration.current.smallestScreenWidthDp >= 600) OverlayStyle.KLASSISCH else OverlayStyle.INSEL

/** One look: the whole screen with the window on it, what it is good for, and whether it is on. */
@Composable
private fun LookCard(settings: SlengineSettings, s: OverlayStyle, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.selectable(selected, role = Role.RadioButton, onClick = onClick).padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OverlayPreview(settings.copy(tapThrough = false, markGrid = false), s, null, Modifier.fillMaxWidth().aspectRatio(RATIO).choice(selected))
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(t(s.labelDe, s.labelEn), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(purpose(s), color = SlesColors.TextSecondary, fontSize = 12.5.sp, maxLines = 1)
                if (s == recommendedStyle()) TagLabel(Tag.Recommended)
            }
            Chosen(selected)
        }
    }
}

/** One of some variants, shown by the window of the chosen look or, with [grid], by the brawlers to choose from. */
@Composable
private fun ChoiceCard(label: String, selected: Boolean, modifier: Modifier, shown: SlengineSettings, scale: Float, picture: Boolean = false, grid: Boolean = false, onClick: () -> Unit) {
    Column(modifier.selectable(selected, role = Role.RadioButton, onClick = onClick).padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OverlayPreview(shown.copy(tapThrough = false), shown.overlayStyle, scale, Modifier.fillMaxWidth().aspectRatio(if (picture) 1f else if (grid) .82f else 1.35f).choice(selected), close = true, picture = picture, grid = grid)
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 14.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, modifier = Modifier.weight(1f))
            Chosen(selected)
        }
    }
}

/** An option that is on or off; the large picture on top shows what it does. */
@Composable
private fun SwitchRow(label: String, text: String?, on: Boolean, tag: Tag? = null, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 17.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
            if (text != null) Text(text, color = SlesColors.TextSecondary, fontSize = 13.5.sp, lineHeight = 18.5.sp)
            if (tag != null) Box(Modifier.padding(top = 3.dp)) { TagLabel(tag) }
        }
        Toggle(on)
    }

/** Marks in the grid of the game, chosen by looking at them. Weak devices get a warning before they are switched on, and it stays below. */
@Composable
private fun MarkCards(settings: SlengineSettings, scale: Float, onUpdate: ((SlengineSettings) -> SlengineSettings) -> Unit) {
    val context = LocalContext.current
    val weak = remember { com.slesdrafts.slengine.service.HeatRisk.of(context) }
    /** Waits for the answer to the warning. */
    var ask by rememberSaveable { mutableStateOf<MarkStyle?>(null) }
    fun choose(style: MarkStyle) = onUpdate { it.copy(markGrid = true, markStyle = style) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(t("Im Spiel markieren", "Mark in the game"), fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(t("Zeigt den besten Pick und die besten Bans groß auf den Brawlern in der Auswahl.", "Shows the best pick and the best bans in large on the brawlers in the selection."), color = SlesColors.TextSecondary, fontSize = 13.5.sp, lineHeight = 18.5.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceCard(t("Aus", "Off"), !settings.markGrid, Modifier.weight(1f), settings.copy(markGrid = false), scale, grid = true) { onUpdate { it.copy(markGrid = false) } }
            for ((style, label) in listOf(MarkStyle.RANK to t("Mit Rang", "With ranks"), MarkStyle.entries.first { it != MarkStyle.RANK } to t("Bester groß", "Best one large")))
                ChoiceCard(label, settings.markGrid && settings.markStyle == style, Modifier.weight(1f), settings.copy(markGrid = true, markStyle = style), scale, grid = true) {
                    if (weak && !settings.markGrid) ask = style else choose(style)
                }
        }
        if (settings.markGrid) Section(gap = 0.dp) {
            SwitchRow(t("Rest abdunkeln", "Darken the rest"), t("Nur die Vorschläge bleiben hell.", "Only the suggestions stay bright."), settings.markDim) { v -> onUpdate { it.copy(markDim = v) } }
            if (weak) Text(t("Dein Gerät wird damit wahrscheinlich heiß. Schalte es aus, wenn das Spiel ruckelt.", "This will probably make your device hot. Turn it off if the game stutters."), color = SlesColors.TextSecondary, fontSize = 13.5.sp, lineHeight = 18.5.sp, modifier = Modifier.padding(bottom = 14.dp))
        }
    }
    ask?.let { style -> Dialog({ ask = null }) { HeatCard({ ask = null; choose(style) }) { ask = null } } }
}

@Composable
internal fun HeatCard(onAccept: () -> Unit, onLeave: () -> Unit) = Card(padding = 20.dp, gap = 14.dp) {
    Text(t("Dein Gerät wird wahrscheinlich heiß", "Your device will probably get hot"), fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.ExtraBold)
    Text(t("Es ist nicht besonders stark. Mit den Markierungen kann es überhitzen, und das Spiel kann ruckeln.", "It is not very powerful. With the marks it can overheat, and the game can stutter."), color = SlesColors.TextSecondary, fontSize = 15.sp, lineHeight = 21.sp)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionButton(t("Auslassen", "Leave it off"), Modifier.fillMaxWidth(), primary = true, onClick = onLeave)
        ActionButton(t("Trotzdem einschalten", "Turn on anyway"), Modifier.fillMaxWidth(), onClick = onAccept)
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
    OverlayStyle.STRATEGE -> t("Denkt voraus", "Thinks ahead")
}

/** On the start page: which look is on, one tap away from another one. */
@Composable
fun OverlayRow(settings: SlengineSettings, onOpen: () -> Unit) {
    val s = settings.overlayStyle
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 4.dp, vertical = 8.dp),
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
