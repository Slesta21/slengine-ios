package com.slesdrafts.slengine.ui

import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.slesdrafts.slengine.model.SlesLang
import com.slesdrafts.slengine.model.L
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slesdrafts.slengine.engine.SlengineSessionStore
import com.slesdrafts.slengine.model.Bo3
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.BrawlerRole
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.PickRecommendation
import com.slesdrafts.slengine.model.SlengineEvaluation
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.model.formatPoints
import com.slesdrafts.slengine.model.teamAccuracy

private data class Slot(val team: TeamColor, val index: Int, val ban: Boolean)

enum class Panel { None, Map, Account, Settings, Favorites, Comfort, History }

/** Buttons that need the activity. */
class MainActions(
    val onRequestOverlayPermission: () -> Unit = {},
    val onStartLive: () -> Unit = {},
    val onStopLive: () -> Unit = {},
    val onPickScreenshot: () -> Unit = {}
)

@Composable
fun MainScreen(hasOverlayPermission: Boolean, screenshotFeedback: String?, actions: MainActions) {
    val state by SlengineSessionStore.state.collectAsState()
    MainContent(state, hasOverlayPermission, screenshotFeedback, actions)
}

/** The whole screen for one state, without own data access (also used by the screenshot tests). */
@Composable
fun MainContent(
    state: OverlayHudState, hasOverlayPermission: Boolean, screenshotFeedback: String?, actions: MainActions,
    initialPanel: Panel = Panel.None, initialManual: Boolean = false
) {
    val store = SlengineSessionStore
    var panel by rememberSaveable { mutableStateOf(initialPanel) }
    var manual by rememberSaveable { mutableStateOf(initialManual) }
    var slot by remember { mutableStateOf<Slot?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var role by rememberSaveable { mutableStateOf<BrawlerRole?>(null) }
    var byBest by rememberSaveable { mutableStateOf(false) }

    val snap = state.snapshot
    val eval = state.evaluation?.takeIf { snap != null && it.mapKey == snap.mapKey }
    val started = snap != null && (manual || state.isLiveActive || snap.totalPicks > 0 || snap.bans.isNotEmpty())
    val finished = snap != null && snap.totalPicks >= 6

    Box(Modifier.fillMaxSize().background(SlesColors.Background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Header(state) { panel = it }
            Hairline()
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!started) item("start") { StartCard(state, hasOverlayPermission, screenshotFeedback, actions) { manual = true; store.setBanPhase(true) } }
                else {
                    item("draft") {
                        Card(padding = 14.dp, gap = 14.dp) {
                            DraftHeader(state, snap, actions, onMap = { panel = Panel.Map }, onNew = { store.resetDraft(); if (!state.isLiveActive) { manual = true; store.setBanPhase(true) } })
                            Feedback(state, screenshotFeedback)
                            if (finished && eval != null) SetResult(eval, state) else ChanceHeader(state, snap, eval)
                            TeamRow(snap, TeamColor.BLUE, state.pickHistory) { i, ban -> slot = Slot(TeamColor.BLUE, i, ban) }
                            Hairline()
                            TeamRow(snap, TeamColor.RED, state.pickHistory) { i, ban -> slot = Slot(TeamColor.RED, i, ban) }
                            if (finished) FinishButtons(snap, eval) { store.resetDraft(); manual = !state.isLiveActive; if (manual) store.setBanPhase(true) }
                        }
                    }
                    if (finished) {
                        if (state.pickHistory.isNotEmpty()) item("report") { ReportCard(state.pickHistory) }
                        if (eval?.matchups?.cells?.isNotEmpty() == true) item("duels") { Card(padding = 14.dp) { Matchups(eval, snap) } }
                    } else if (eval != null) item("tips") { Suggestions(state, snap, eval) }
                    if (!finished && !state.isLiveActive) {
                        val used = (snap.bluePicks + snap.redPicks + snap.bans).map(BrawlerCatalog::canonicalKey).toSet()
                        val banTurn = snap.phase == DraftPhase.BAN && snap.totalPicks == 0
                        val chance = eval?.picks.orEmpty().associate { it.key to it.winPercent }
                        val rank = eval?.picks.orEmpty().withIndex().associate { (i, p) -> p.key to i }
                        item("search") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val n = if (banTurn) "Ban ${snap.bans.size + 1}" else "Pick ${snap.totalPicks + 1}"
                                    SearchField(query, "$n · " + t("Brawler suchen", "Search brawler"), Modifier.weight(1f)) { query = it }
                                    if (!banTurn && rank.isNotEmpty()) Segmented(listOf(t("A–Z", "A–Z"), t("Beste", "Best")), if (byBest) 1 else 0, Modifier.width(126.dp), 46.dp) { byBest = it == 1 }
                                }
                                RoleFilter(role) { role = it }
                            }
                        }
                        val list = filterBrawlers(query, role).let { l -> if (byBest && !banTurn) l.sortedBy { rank[it.key] ?: 999 } else l }
                        items(list.chunked(5), key = { "g" + it.first().key }) { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { b ->
                                    BrawlerCell(b, b.key in used, b.key in state.comfortKeys, Modifier.weight(1f), if (banTurn || !byBest) null else chance[b.key]?.let { "$it %" }) {
                                        store.placeNext(b.key, banTurn)
                                        query = ""
                                    }
                                }
                                repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                item("account") { AccountRow(state) { panel = Panel.Account } }
                item("relay") { RelayCard() }
            }
        }

        val close = { panel = Panel.None }
        when (panel) {
            Panel.None -> {}
            Panel.Map -> MapSheet(snap?.mapKey, { store.selectMap(it); manual = true; if (!state.isLiveActive) store.setBanPhase(true); close() }, close)
            Panel.Account -> AccountSheet(state.account, store::connectAccount, store::disconnectAccount, close)
            Panel.Settings -> SettingsSheet(state.settings, state.account, state.comfortKeys, store::updateSettings, { panel = Panel.Favorites }, { panel = Panel.Comfort }, close)
            Panel.Favorites -> {
                val favs = state.settings.favoriteBrawlerKeys.map(BrawlerCatalog::canonicalKey).toSet()
                val p11 = state.account?.ownedP11Keys.orEmpty()
                fun save(k: Set<String>) = store.updateSettings { it.copy(favoriteBrawlerKeys = k.sorted()) }
                ChooseBrawlersSheet(t("Favoriten", "Favorites"), favs, p11, { save(if (it in favs) favs - it else favs + it) }, { save(p11) }, { save(emptySet()) }) { panel = Panel.Settings }
            }
            Panel.Comfort -> ChooseBrawlersSheet(t("Komfort-Brawler", "Comfort brawlers"), state.comfortKeys, emptySet(), store::toggleComfort, null, null) { panel = Panel.Settings }
            Panel.History -> HistorySheet(state.savedDrafts, { store.openSaved(it); close() }, store::deleteSaved, close)
        }

        val s = slot
        if (s != null && snap != null) {
            val bans = snap.bans
            val at = if (s.ban) s.index + if (s.team == TeamColor.RED) 3 else 0 else s.index
            val held = if (s.ban) bans.getOrNull(at) else picks(snap, s.team).getOrNull(s.index)
            BrawlerSheet(
                title = (if (s.team == TeamColor.BLUE) t("Blau", "Blue") else t("Rot", "Red")) + (if (s.ban) " · Ban " else " · Pick ") + (s.index + 1),
                used = (snap.bluePicks + snap.redPicks + bans).map(BrawlerCatalog::canonicalKey).toSet(), comfort = state.comfortKeys,
                isMine = if (s.ban || s.team == TeamColor.RED) null else snap.myBlueSlot == s.index, canClear = held != null,
                onToggleMine = { store.toggleManualMyBlueSlot(s.index); slot = null },
                onSelect = { changeSlot(snap, s, at, it); slot = null }, onDismiss = { slot = null }
            )
        }
    }
}

private fun picks(s: DraftSnapshot, team: TeamColor) = if (team == TeamColor.BLUE) s.bluePicks else s.redPicks

private fun <T> List<T>.with(i: Int, v: T?): List<T> = toMutableList().also {
    if (v == null) { if (i < it.size) it.removeAt(i) } else if (i < it.size) it[i] = v else it.add(v)
}

private fun changeSlot(snap: DraftSnapshot, s: Slot, at: Int, chosen: String?) {
    if (s.ban) {
        val bans = snap.bans.with(at, chosen)
        SlengineSessionStore.applyManualDraft(snap.copy(bans = bans, blueBans = bans.take(3), redBans = bans.drop(3).take(3)))
        return
    }
    val blue = if (s.team == TeamColor.BLUE) snap.bluePicks.with(s.index, chosen) else snap.bluePicks
    val red = if (s.team == TeamColor.RED) snap.redPicks.with(s.index, chosen) else snap.redPicks
    SlengineSessionStore.applyManualDraft(snap.copy(bluePicks = blue, redPicks = red, phase = if (blue.size + red.size >= 6) DraftPhase.FINISHED else DraftPhase.PICK))
}

private fun applyPick(snap: DraftSnapshot, rec: PickRecommendation) {
    val team = snap.currentTurnTeam ?: return
    val add = (picks(snap, team) + listOfNotNull(rec.key, rec.partnerKey)).take(3)
    val blue = if (team == TeamColor.BLUE) add else snap.bluePicks
    val red = if (team == TeamColor.RED) add else snap.redPicks
    SlengineSessionStore.applyManualDraft(snap.copy(bluePicks = blue, redPicks = red, phase = if (blue.size + red.size >= 6) DraftPhase.FINISHED else DraftPhase.PICK))
}

@Composable
private fun Header(state: OverlayHudState, open: (Panel) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Logo(32.dp)
        Text(
            buildAnnotatedString { append("Sles"); withStyle(SpanStyle(color = SlesColors.TextSecondary)) { append("drafts") } },
            fontSize = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp, maxLines = 1, modifier = Modifier.weight(1f)
        )
        // On very narrow phones the language is in the settings only.
        if (LocalConfiguration.current.screenWidthDp >= 360) Box {
            var languages by remember { mutableStateOf(false) }
            val label = t("Sprache wechseln", "Switch language")
            Box(
                Modifier.size(40.dp).clip(CircleShape).border(1.dp, SlesColors.HairlineStrong, CircleShape).clickable { languages = true }.semantics { contentDescription = label },
                contentAlignment = Alignment.Center
            ) { Text(state.settings.language.uppercase(), fontSize = 13.sp, fontWeight = FontWeight.Bold) }
            DropdownMenu(languages, { languages = false }, containerColor = SlesColors.SurfaceElevated, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, SlesColors.HairlineStrong)) {
                SlesLang.all.forEach { (code, name) ->
                    val on = code == state.settings.language
                    DropdownMenuItem(
                        text = { Text(name, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) SlesColors.TextPrimary else SlesColors.TextSecondary) },
                        onClick = { languages = false; SlengineSessionStore.updateSettings { it.withLanguage(code) } }
                    )
                }
            }
        }
        SquareButton(Glyph.History, t("Letzte Drafts", "Recent drafts"), round = true) { open(Panel.History) }
        SquareButton(Glyph.Person, "Account", white = true, round = true) { open(Panel.Account) }
        SquareButton(Glyph.Sliders, t("Einstellungen", "Settings"), round = true) { open(Panel.Settings) }
    }
}

@Composable
private fun StartCard(state: OverlayHudState, hasPermission: Boolean, feedback: String?, actions: MainActions, onManual: () -> Unit) {
    Card(padding = 18.dp, gap = 12.dp) {
        Text(t("Dein Draft.\nLive gelesen.", "Your draft.\nRead live."), fontSize = 40.sp, lineHeight = 43.sp, letterSpacing = (-1.6).sp, fontWeight = FontWeight.ExtraBold)
        Text(
            t("Die Slengine liest mit und zeigt dir über dem Spiel den besten Pick.", "Slengine reads along and shows you the best pick on top of the game."),
            color = SlesColors.TextSecondary, fontSize = 15.sp, lineHeight = 21.sp
        )
        ActionButton(t("Live starten", "Start live"), Modifier.fillMaxWidth(), Glyph.Play, primary = true, height = 58.dp) { if (hasPermission) actions.onStartLive() else actions.onRequestOverlayPermission() }
        if (!hasPermission) Text(
            t("Beim ersten Mal fragt Android nach „Über anderen Apps einblenden“.", "The first time, Android asks for “Display over other apps”."),
            color = SlesColors.TextMuted, fontSize = 12.5.sp, lineHeight = 17.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton("Screenshot", Modifier.weight(1f), Glyph.Camera, onClick = actions.onPickScreenshot)
            ActionButton(t("Von Hand", "Manual"), Modifier.weight(1f), Glyph.Hand, onClick = onManual)
        }
        Feedback(state, feedback)
    }
}

@Composable
private fun Feedback(state: OverlayHudState, feedback: String?) {
    val err = state.evaluationError
    if (!feedback.isNullOrEmpty()) Text(feedback, color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
    if (state.isLiveActive) Text(state.statusText, color = SlesColors.TextSecondary, fontSize = 13.sp)
    if (err != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlyphIcon(Glyph.Warn, 14.dp, SlesColors.Yellow)
        Text(err, color = SlesColors.TextSecondary, fontSize = 13.sp)
    }
}

@Composable
private fun DraftHeader(state: OverlayHudState, snap: DraftSnapshot, actions: MainActions, onMap: () -> Unit, onNew: () -> Unit) {
    val map = MapCatalog.mapForKey(snap.mapKey)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClick = onMap), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MapThumb(map, 34.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(snap.mapName, fontSize = 16.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Caps(map?.modeDisplayName ?: "")
            }
        }
        SquareButton(Glyph.Camera, "Screenshot", white = !state.isLiveActive, size = 36.dp, onClick = actions.onPickScreenshot)
        if (!state.isLiveActive) SquareButton(Glyph.Undo, t("Rückgängig", "Undo"), size = 36.dp) { SlengineSessionStore.undo() }
        SquareButton(Glyph.Reload, t("Neuer Draft", "New draft"), size = 36.dp, onClick = onNew)
        if (state.isLiveActive) SquareButton(Glyph.Stop, t("Live stoppen", "Stop live"), size = 36.dp, tint = SlesColors.Red, onClick = actions.onStopLive)
        else SquareButton(Glyph.Play, t("Live starten", "Start live"), size = 36.dp, onClick = actions.onStartLive)
    }
}

@Composable
private fun BigPercent(value: Int, color: Color) = Text(
    buildAnnotatedString {
        append("$value")
        withStyle(SpanStyle(fontSize = 17.sp, color = color.copy(alpha = 0.6f), fontWeight = FontWeight.Bold, letterSpacing = 0.sp)) { append("%") }
    },
    color = color, fontSize = 42.sp, letterSpacing = (-2).sp, fontWeight = FontWeight.ExtraBold
)

private fun teamChance(e: SlengineEvaluation) = if (e.activeTeam == TeamColor.RED) 1 - e.blueWinChance else e.blueWinChance

@Composable
private fun ChanceHeader(state: OverlayHudState, snap: DraftSnapshot, eval: SlengineEvaluation?) {
    val turn = snap.currentTurnTeam
    val banTurn = snap.phase == DraftPhase.BAN && snap.totalPicks == 0
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BigPercent(eval?.bluePercent ?: 50, SlesColors.Blue)
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val best = eval?.picks?.firstOrNull()?.shownChance
            WinCurve(state.pickHistory, if (best == null) null else if (eval.activeTeam == TeamColor.RED) 1 - best else best)
            val color = if (turn == TeamColor.RED) SlesColors.Red else SlesColors.Green
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(color))
                Text(
                    if (banTurn) t("Bans", "Bans") else if (turn == TeamColor.RED) t("Gegner dran", "Enemy turn") else t("Ihr seid dran", "Your turn"),
                    color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1
                )
                if (!banTurn && LocalConfiguration.current.screenWidthDp >= 360) Text("· Pick ${snap.totalPicks + 1}", color = SlesColors.TextMuted, fontSize = 13.sp, maxLines = 1)
            }
        }
        BigPercent(eval?.redPercent ?: 50, SlesColors.Red)
    }
}

/** Blue win chance after every pick; dots in grade colours, dashed line to the best next pick. */
@Composable
private fun WinCurve(history: List<PickHistoryEntry>, forecast: Double?) {
    val pts = remember(history) { history.sortedBy { it.pickNumber } }
    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.weight(1f).height(34.dp)) {
            val vals = listOf(0.5) + pts.map { it.blueChanceAfter }
            val span = (vals + listOfNotNull(forecast)).maxOf { kotlin.math.abs(it - 0.5) }.coerceAtLeast(0.12) * 1.1
            fun x(i: Int) = size.width * i / 6f
            fun y(v: Double) = (size.height / 2 * (1 - (v - 0.5) / span)).toFloat()
            drawLine(SlesColors.HairlineStrong, Offset(0f, y(0.5)), Offset(size.width, y(0.5)), 1.dp.toPx())
            for (i in 1 until vals.size) drawLine(SlesColors.TextPrimary, Offset(x(i - 1), y(vals[i - 1])), Offset(x(i), y(vals[i])), 1.6.dp.toPx())
            if (forecast != null && vals.size <= 6) drawLine(
                SlesColors.TextSecondary, Offset(x(vals.size - 1), y(vals.last())), Offset(x(vals.size), y(forecast)), 1.6.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
            )
            pts.forEachIndexed { i, p ->
                drawCircle(SlesColors.Surface, 5.dp.toPx(), Offset(x(i + 1), y(vals[i + 1])))
                drawCircle(Color(p.grade.colorHex), 3.6.dp.toPx(), Offset(x(i + 1), y(vals[i + 1])))
            }
        }
        if (forecast != null) Text("${Math.round(forecast * 100)}", color = SlesColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 5.dp))
    }
}

@Composable
private fun SetResult(eval: SlengineEvaluation, state: OverlayHudState) {
    val en = LocalEnglish.current
    val blue = eval.bo3BlueSetPercent
    val probs = eval.bo3Probs
    val top = probs.indices.maxBy { probs[it] }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BigPercent(blue, SlesColors.Blue)
            Caps(t("Satz-Chance", "Set chance"), modifier = Modifier.weight(1f).padding(horizontal = 8.dp).align(Alignment.CenterVertically).centered())
            BigPercent(100 - blue, SlesColors.Red)
        }
        Row(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(Modifier.weight(blue.toFloat()).height(6.dp).background(SlesColors.Blue))
            Box(Modifier.weight(100f - blue).height(6.dp).background(SlesColors.Red))
        }
        val verdict = when {
            blue >= 60 -> t("Klar vorn", "Clearly ahead")
            blue >= 54 -> t("Leicht vorn", "Slightly ahead")
            blue > 46 -> t("Ausgeglichen", "Even")
            blue > 40 -> t("Leicht hinten", "Slightly behind")
            else -> t("Klar hinten", "Clearly behind")
        }
        Text(
            buildAnnotatedString {
                append("$verdict · ${if (en) L("most likely") else "am ehesten"} ")
                withStyle(SpanStyle(color = if (top < 2) SlesColors.Blue else SlesColors.Red, fontWeight = FontWeight.Bold)) { append(Bo3.LABELS[top]) }
            }, color = SlesColors.TextSecondary, modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        val stakes = state.eloEstimate?.stakes?.takeIf { it.size == 4 }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
            val colors = listOf(SlesColors.Blue, Color(0xFF3A5F96), Color(0xFF96404E), SlesColors.Red)
            for (i in 0..3) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${probs[i]} %", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Box(Modifier.fillMaxWidth().height((90f * probs[i] / probs.max()).coerceAtLeast(4f).dp).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(colors[i]))
                Text(Bo3.LABELS[i], color = if (i == top) SlesColors.TextPrimary else SlesColors.TextMuted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                if (stakes != null) Text(signed(stakes[i]), color = signColor(stakes[i].toDouble()), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        state.eloEstimate?.let { e ->
            val x = e.expectedElo(eval.blueWinChance)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(t("Erwartetes Elo", "Expected Elo"), color = SlesColors.TextSecondary)
                Text(signed(x), color = signColor(x.toDouble()), fontWeight = FontWeight.Bold)
            }
        }
        Hairline()
    }
}

private fun Modifier.centered() = layout { m, c ->
    val p = m.measure(c.copy(minWidth = 0))
    layout(c.maxWidth, p.height) { p.place((c.maxWidth - p.width) / 2, 0) }
}

private fun signed(v: Int) = if (v > 0) "+$v" else if (v < 0) "\u2212${-v}" else "0"
private fun signColor(v: Double) = if (v > 0.0005) SlesColors.Green else if (v < -0.0005) SlesColors.Red else SlesColors.TextSecondary

@Composable
private fun TeamRow(snap: DraftSnapshot, team: TeamColor, history: List<PickHistoryEntry>, onTap: (Int, Boolean) -> Unit) {
    val blue = team == TeamColor.BLUE
    val accent = if (blue) SlesColors.Blue else SlesColors.Red
    val picks = picks(snap, team)
    val bans = (if (blue) snap.blueBans else snap.redBans).ifEmpty { if (blue) snap.bans.take(3) else snap.bans.drop(3) }
    val first = snap.firstPick == team
    val numbers = snap.pickOrder.indices.filter { snap.pickOrder[it] == team }
    val turn = snap.currentTurnTeam == team && snap.phase != DraftPhase.BAN
    val open = if (!turn) 0 else if (snap.isDoublePickTurn) 2 else 1
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            Modifier.width(26.dp).clip(RoundedCornerShape(8.dp)).clickable { SlengineSessionStore.toggleFirstPick() },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(if (blue) t("BLAU", "BLUE") else t("ROT", "RED"), color = accent, fontSize = 11.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold, modifier = Modifier.vertical())
            Box(Modifier.size(24.dp).clip(CircleShape).background(if (first) SlesColors.TextPrimary else Color.Transparent), contentAlignment = Alignment.Center) {
                Text(if (first) "FP" else "LP", color = if (first) Color.Black else SlesColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        for (i in 0..2) {
            val key = picks.getOrNull(i)
            val mine = blue && snap.myBlueSlot == i
            Box(Modifier.weight(1f).padding(bottom = 12.dp).clickable { onTap(i, false) }) {
                if (key != null) {
                    BrawlerPortrait(key, corner = 18.dp, borderColor = if (mine) SlesColors.TextPrimary else SlesColors.Hairline, borderWidth = if (mine) 2.dp else 1.dp)
                    val h = history.firstOrNull { it.team == team && it.brawlerKey == BrawlerCatalog.canonicalKey(key) }
                    if (h != null) Row(
                        Modifier.align(Alignment.BottomCenter).offset(y = 12.dp).clip(CircleShape).background(SlesColors.Surface).border(1.dp, SlesColors.HairlineStrong, CircleShape)
                            .padding(start = 4.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        GradeIcon(h.grade, 16.dp)
                        Text(formatPoints(h.deltaPoints / 100, LocalEnglish.current), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                } else {
                    val active = i - picks.size in 0 until open
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp)).background(if (active) SlesColors.SurfaceElevated else Color.Transparent)
                            .dashedBorder(if (active) SlesColors.TextPrimary else SlesColors.HairlineStrong, 18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${(numbers.getOrNull(i) ?: i) + 1}", color = if (active) SlesColors.TextPrimary else SlesColors.TextMuted, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            if (active) Text(t("jetzt", "now"), color = SlesColors.TextSecondary, fontSize = 11.sp)
                        }
                    }
                }
                if (mine) Text(
                    t("DU", "YOU"), color = Color.Black, fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(6.dp).clip(RoundedCornerShape(6.dp)).background(SlesColors.TextPrimary).padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (i in 0..2) {
                val b = bans.getOrNull(i)
                if (b != null) BrawlerPortrait(b, Modifier.clickable { onTap(i, true) }, size = 30.dp, corner = 9.dp, banned = true)
                else Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).clickable { onTap(i, true) }.dashedBorder(SlesColors.HairlineStrong, 9.dp))
            }
        }
    }
}

private fun Modifier.vertical() = layout { m, _ ->
    val p = m.measure(Constraints())
    layout(p.height, p.width) { p.place(-(p.width - p.height) / 2, (p.width - p.height) / 2) }
}.rotate(-90f)

@Composable
private fun FinishButtons(snap: DraftSnapshot, eval: SlengineEvaluation?, onNew: () -> Unit) {
    val ctx = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionButton(t("Teilen", "Share"), Modifier.weight(1f), Glyph.Share, primary = true) {
            fun names(l: List<String>) = l.joinToString(", ") { BrawlerCatalog.displayName(it) }
            val text = "${snap.mapName}\n${names(snap.bluePicks)} (${eval?.bo3BlueSetPercent ?: 50} %)\nvs\n${names(snap.redPicks)} (${100 - (eval?.bo3BlueSetPercent ?: 50)} %)\nslesdrafts.com"
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
        }
        ActionButton(t("Neuer Draft", "New draft"), Modifier.weight(1f), onClick = onNew)
    }
}

@Composable
private fun Suggestions(state: OverlayHudState, snap: DraftSnapshot, eval: SlengineEvaluation) {
    val en = LocalEnglish.current
    Card(padding = 14.dp, gap = 0.dp) {
        val danger = eval.dangerWarning
        if (danger != null && eval.picks.isNotEmpty()) {
            Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                GlyphIcon(Glyph.Warn, 14.dp, SlesColors.Yellow)
                Text(
                    buildAnnotatedString {
                        val own = danger.ownKey?.let(BrawlerCatalog::displayName)
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(if (own != null) (if (en) L("${danger.counterName} counters $own") else "${danger.counterName} kontert $own") else (if (en) L("Open counter: ") else "Offener Konter: ") + danger.counterName)
                        }
                        withStyle(SpanStyle(color = SlesColors.TextSecondary)) { append("  " + formatPoints(-kotlin.math.abs(danger.costPoints) / 100, en)) }
                    }, fontSize = 13.5.sp, modifier = Modifier.weight(1f)
                )
                BrawlerPortrait(danger.counterKey, size = 28.dp, corner = 9.dp)
            }
            Hairline(Modifier.padding(bottom = 12.dp))
        }
        val hasFilters = state.account != null || state.settings.favoriteBrawlerKeys.isNotEmpty()
        if (hasFilters && eval.picks.isNotEmpty()) Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (state.account != null) Pill("Power 11", state.settings.onlyPower11) { SlengineSessionStore.updateSettings { it.copy(onlyPower11 = !it.onlyPower11) } }
            if (state.settings.favoriteBrawlerKeys.isNotEmpty()) Pill(t("Favoriten", "Favorites"), state.settings.onlyFavorites) { SlengineSessionStore.updateSettings { it.copy(onlyFavorites = !it.onlyFavorites) } }
        }
        val best = eval.picks.firstOrNull()
        if (best != null) {
            val before = teamChance(eval)
            BestMove(best, before, eval) { applyPick(snap, best) }
            eval.picks.drop(1).take(5).forEachIndexed { i, p ->
                if (i > 0) Hairline()
                PickRow(i + 2, p, before, eval) { applyPick(snap, p) }
            }
        } else if (eval.bans.isNotEmpty()) BanTips(snap, eval)
        else Text(t("Keine Vorschläge für diese Lage.", "No suggestions here."), color = SlesColors.TextSecondary)
        if (eval.matchups?.cells?.isNotEmpty() == true && best != null) {
            Hairline(Modifier.padding(bottom = 12.dp))
            Matchups(eval, snap)
        }
    }
}

@Composable
private fun Next(p: PickRecommendation, eval: SlengineEvaluation, size: Int) {
    for ((k, own) in p.nextPicks.take(1)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        val blue = (eval.activeTeam != TeamColor.RED) == own
        Box(Modifier.size(5.dp).clip(CircleShape).background(if (blue) SlesColors.Blue else SlesColors.Red))
        BrawlerPortrait(k, size = size.dp, corner = (size / 2).dp)
    }
}

@Composable
private fun Portraits(p: PickRecommendation, size: Int, corner: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy((-size / 5).dp)) {
        BrawlerPortrait(p.key, size = size.dp, corner = corner.dp)
        p.partnerKey?.let { BrawlerPortrait(it, size = size.dp, corner = corner.dp, borderColor = SlesColors.Surface, borderWidth = 2.dp) }
    }
}

private fun title(p: PickRecommendation) = if (p.partnerName != null) "${p.displayName} + ${p.partnerName}" else p.displayName

@Composable
private fun BestMove(p: PickRecommendation, before: Double, eval: SlengineEvaluation, onClick: () -> Unit) {
    val en = LocalEnglish.current
    val gain = p.shownChance - before
    Column(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(18.dp)).background(SlesColors.SurfaceElevated).border(1.dp, SlesColors.Yellow.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .clickable(onClick = onClick).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Portraits(p, if (p.partnerKey != null) 56 else 64, 16)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlyphIcon(Glyph.Crown, 13.dp, SlesColors.Yellow)
                    Caps(if (eval.activeTeam == TeamColor.RED) t("Gegner", "Enemy") else t("Bester Zug", "Best move"), SlesColors.Yellow)
                }
                Text(title(p), fontSize = if (p.partnerKey != null) 16.sp else 19.sp, lineHeight = 21.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.4).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(formatPoints(gain, en), color = signColor(gain), fontSize = 27.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.ExtraBold)
                Text((if (en) L("to ") else "auf ") + "${p.winPercent} %", color = SlesColors.TextMuted, fontSize = 13.sp)
            }
        }
        if (p.reasons.isNotEmpty() || p.nextPicks.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(p.reasons.take(2).joinToString(" · "), color = SlesColors.TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (p.nextPicks.isNotEmpty()) Text(t("Danach", "Then"), color = SlesColors.TextMuted, fontSize = 13.sp)
            Next(p, eval, 26)
        }
        p.lastPickDanger?.let {
            Text((if (en) L("Last-pick risk: ") else "Last-Pick-Risiko: ") + it.counterName + " " + formatPoints(-it.costPoints / 100, en), color = SlesColors.Yellow, fontSize = 13.sp)
        }
        if (eval.p11LostWinPoints != null && eval.p11SkippedBestName != null) Text(
            (if (en) L("Without Power 11 filter: ") else "Ohne Power-11-Filter: ") + eval.p11SkippedBestName + " " + formatPoints(eval.p11LostWinPoints / 100, en), color = SlesColors.TextMuted, fontSize = 13.sp
        )
    }
}

@Composable
private fun PickRow(n: Int, p: PickRecommendation, before: Double, eval: SlengineEvaluation, onClick: () -> Unit) {
    val gain = p.shownChance - before
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("$n", color = SlesColors.TextMuted, fontSize = 12.sp, modifier = Modifier.width(12.dp))
        Portraits(p, 40, 12)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title(p), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            p.reasons.firstOrNull()?.let { Text(it, color = SlesColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Next(p, eval, 24)
        Text(formatPoints(gain, LocalEnglish.current), color = signColor(gain), fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun BanTips(snap: DraftSnapshot, eval: SlengineEvaluation) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Caps(t("Gute Bans", "Good bans"))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            eval.bans.take(8).forEach { b ->
                Column(Modifier.width(84.dp).clickable { SlengineSessionStore.placeNext(b.key, true) }, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    BrawlerPortrait(b.key, corner = 18.dp)
                    Text(b.displayName, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(b.reason, color = SlesColors.TextMuted, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        ActionButton(t("Weiter zu den Picks", "Go to picks"), Modifier.fillMaxWidth()) { SlengineSessionStore.setBanPhase(false) }
    }
}

@Composable
private fun Matchups(eval: SlengineEvaluation, snap: DraftSnapshot) {
    val en = LocalEnglish.current
    val cells = eval.matchups?.cells.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Matchups", fontWeight = FontWeight.Bold)
            Text(t("Punkte je Duell", "Points per duel"), color = SlesColors.TextMuted, fontSize = 12.5.sp)
        }
        for (own in snap.bluePicks.map(BrawlerCatalog::canonicalKey)) {
            val row = cells.filter { it.blueKey == own }
            if (row.isEmpty()) continue
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BrawlerPortrait(own, size = 32.dp, corner = 10.dp)
                for (c in row) Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).border(1.dp, SlesColors.Hairline, RoundedCornerShape(10.dp)).padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)
                ) {
                    BrawlerPortrait(c.redKey, size = 22.dp, corner = 7.dp)
                    Text(formatPoints(c.points / 100, en), color = signColor(c.points / 100), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                val sum = row.sumOf { it.points } / 100
                Text(formatPoints(sum, en), color = signColor(sum), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(42.dp))
            }
        }
    }
}

@Composable
private fun ReportCard(history: List<PickHistoryEntry>) {
    val en = LocalEnglish.current
    Card(padding = 14.dp, gap = 0.dp) {
        Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t("Draft-Zeugnis", "Draft report"), fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            for ((team, c) in listOf(TeamColor.BLUE to SlesColors.Blue, TeamColor.RED to SlesColors.Red)) teamAccuracy(history, team)?.let {
                Text("$it %", color = c, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 14.dp))
            }
        }
        history.sortedBy { it.pickNumber }.forEach { h ->
            Hairline()
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${h.pickNumber}", color = SlesColors.TextMuted, fontSize = 12.sp, modifier = Modifier.width(12.dp))
                BrawlerPortrait(h.brawlerKey, size = 38.dp, corner = 12.dp, borderColor = if (h.team == TeamColor.BLUE) SlesColors.Blue else SlesColors.Red)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(BrawlerCatalog.displayName(h.brawlerKey), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    val better = h.betterKey?.let { (if (en) L(" · better: ") else " · besser: ") + BrawlerCatalog.displayName(it) } ?: ""
                    Text(h.grade.label(en) + better, color = SlesColors.TextMuted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                GradeIcon(h.grade, 20.dp)
                Text(formatPoints(h.deltaPoints / 100, en), color = signColor(h.deltaPoints), fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun AccountRow(state: OverlayHudState, onClick: () -> Unit) {
    val a = state.account
    Card(Modifier.clickable(onClick = onClick), padding = 14.dp) {
        if (a != null) AccountLine(a)
        else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Account", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(t("nicht verbunden", "not connected"), color = SlesColors.TextMuted, modifier = Modifier.weight(1f))
            GlyphIcon(Glyph.Down, 16.dp, SlesColors.TextMuted, Modifier.rotate(-90f))
        }
    }
}
