package com.slesdrafts.slengine.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slesdrafts.slengine.engine.SlengineSessionStore
import com.slesdrafts.slengine.model.Bo3
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.BrawlerRole
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.L
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.PickRecommendation
import com.slesdrafts.slengine.model.RankedRank
import com.slesdrafts.slengine.model.SlengineEvaluation
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.model.formatPoints
import com.slesdrafts.slengine.model.teamAccuracy
import com.slesdrafts.slengine.update.AppUpdate
import com.slesdrafts.slengine.update.AppUpdater

private data class Slot(val team: TeamColor, val index: Int, val ban: Boolean)

/** Sheets on top of the pages. */
enum class Panel { None, Map, Favorites, Comfort, Language }

/** "Me" has no place in the bar: the button at the top right opens it. */
enum class Tab(val inBar: Boolean = true) { Draft, Overlay, History, Settings, Me(false) }

/** Buttons that need the activity. */
class MainActions(
    val onRequestOverlayPermission: () -> Unit = {},
    val onStartLive: () -> Unit = {},
    val onStopLive: () -> Unit = {},
    val onPickScreenshot: () -> Unit = {},
    val onOpenGame: () -> Unit = {},
    val onOpenUrl: (String) -> Unit = {},
    val onReminder: (Boolean) -> Unit = {},
    val onUpdate: () -> Unit = {},
    val onUpdateLater: () -> Unit = {},
    val onUpdateSeen: () -> Unit = {}
)

@Composable
fun MainScreen(hasOverlayPermission: Boolean, screenshotFeedback: String?, actions: MainActions, canSeeGame: Boolean) {
    val state by SlengineSessionStore.state.collectAsState()
    MainContent(state, hasOverlayPermission, screenshotFeedback, actions, canSeeGame = canSeeGame)
}

/** The whole screen for one state, without own data access (also used by the screenshot tests). */
@Composable
fun MainContent(
    state: OverlayHudState, hasOverlayPermission: Boolean, screenshotFeedback: String?, actions: MainActions,
    initialPanel: Panel = Panel.None, initialManual: Boolean = false, initialTab: Tab = Tab.Draft,
    /** Android tells us which app is open: needed for the reminder. */
    canSeeGame: Boolean = false
) {
    val store = SlengineSessionStore
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var panel by rememberSaveable { mutableStateOf(initialPanel) }
    var manual by rememberSaveable { mutableStateOf(initialManual) }
    var slot by remember { mutableStateOf<Slot?>(null) }

    val page = rememberGlassSource()
    val snap = state.snapshot
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Box(Modifier.fillMaxSize().background(SlesColors.Background)) {
        Column(Modifier.fillMaxSize().glassSource(page).statusBarsPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            val wide = isWide()
            Box(Modifier.widthIn(max = if (wide) 1180.dp else 720.dp)) { Header(state, actions) { tab = Tab.Me } }
            Box(Modifier.weight(1f).widthIn(max = if (wide && tab == Tab.Draft) 1180.dp else 720.dp).fillMaxWidth()) {
                when (tab) {
                    Tab.Draft -> DraftPage(state, hasOverlayPermission, screenshotFeedback, actions, manual, { manual = it }, { panel = Panel.Map }, { tab = Tab.Overlay }) { slot = it }
                    Tab.Overlay -> OverlayPage(state.settings, store::updateSettings)
                    Tab.History -> HistoryPage(state.savedDrafts, { manual = true; store.applyManualDraft(EXAMPLE); tab = Tab.Draft }, { store.openSaved(it); tab = Tab.Draft }, store::deleteSaved)
                    Tab.Me -> MePage(state, store::connectAccount, { store.refreshAccount(onlyIfOld = false) }, store::disconnectAccount, store::updateSettings, { panel = Panel.Favorites }) { panel = Panel.Comfort }
                    Tab.Settings -> SettingsPage(state, store::updateSettings, actions.onOpenUrl, { tab = Tab.Draft }, hasOverlayPermission && canSeeGame, actions.onReminder, { tab = Tab.Me }, { tab = Tab.Overlay }) { panel = Panel.Language }
                }
            }
        }
        if (!typing) BottomBar(tab, page, state.settings.reduceMotion, Modifier.align(Alignment.BottomCenter)) { tab = it }
        if (tab != Tab.Draft) BackHandler { tab = Tab.Draft }

        val close = { panel = Panel.None }
        when (panel) {
            Panel.None -> {}
            Panel.Language -> LanguageSheet(state.settings, store::updateSettings, close)
            Panel.Map -> MapSheet(snap?.mapKey, { store.selectMap(it); if (!state.isLiveActive) { manual = true; store.setBanPhase(true) }; close() }, close)
            Panel.Favorites -> {
                val favs = state.settings.favoriteBrawlerKeys.map(BrawlerCatalog::canonicalKey).toSet()
                val p11 = state.account?.ownedP11Keys.orEmpty()
                val top = remember(state.account) { state.account?.mostPlayed(12).orEmpty() }
                fun save(k: Set<String>) = store.updateSettings { it.copy(favoriteBrawlerKeys = k.sorted()) }
                ChooseBrawlersSheet(t("Favoriten", "Favorites"), favs, p11, { save(if (it in favs) favs - it else favs + it) }, { save(p11) }, { save(emptySet()) }, close, top, { save(top) })
            }
            Panel.Comfort -> ChooseBrawlersSheet(t("Komfort-Brawler", "Comfort brawlers"), state.comfortKeys, emptySet(), store::toggleComfort, null, null, close)
        }

        // Not over a draft: whoever is in one sees it afterwards.
        val drafting = snap != null && (snap.totalPicks > 0 || snap.bans.isNotEmpty())
        state.update?.let { if (it.popup && !state.isLiveActive && !drafting) UpdateWindow(it, !state.settings.reduceMotion, actions) }

        val s = slot
        if (s != null && snap != null) {
            val bans = snap.bans
            val at = if (s.ban) s.index + if (s.team == TeamColor.RED) 3 else 0 else s.index
            val held = if (s.ban) bans.getOrNull(at) else picks(snap, s.team).getOrNull(s.index)
            BrawlerSheet(
                title = (if (s.team == TeamColor.BLUE) t("Ihr", "You") else t("Gegner", "Enemy")) + (if (s.ban) " · Ban " else " · Pick ") + (s.index + 1),
                used = (snap.bluePicks + snap.redPicks + bans).map(BrawlerCatalog::canonicalKey).toSet(), comfort = state.comfortKeys,
                isMine = if (s.ban || s.team == TeamColor.RED) null else snap.myBlueSlot == s.index, canClear = held != null,
                onToggleMine = { store.toggleManualMyBlueSlot(s.index); slot = null },
                onSelect = { changeSlot(snap, s, at, it); slot = null }, onDismiss = { slot = null }
            )
        }
    }
}

@Composable
private fun DraftPage(
    state: OverlayHudState, hasOverlayPermission: Boolean, feedback: String?, actions: MainActions,
    manual: Boolean, setManual: (Boolean) -> Unit, onMap: () -> Unit, onOverlay: () -> Unit, onSlot: (Slot) -> Unit
) {
    val store = SlengineSessionStore
    var query by rememberSaveable { mutableStateOf("") }
    var role by rememberSaveable { mutableStateOf<BrawlerRole?>(null) }
    var byBest by rememberSaveable { mutableStateOf(false) }
    val snap = state.snapshot
    val eval = state.evaluation?.takeIf { snap != null && it.mapKey == snap.mapKey }
    val hasDraft = snap != null && (snap.totalPicks > 0 || snap.bans.isNotEmpty())
    val finished = snap != null && snap.totalPicks >= 6
    fun startManual() { setManual(true); store.setBanPhase(true) }

    val space = barSpace()
    val gap = Arrangement.spacedBy(12.dp)
    fun LazyListScope.intro(): Boolean {
        if (snap == null || (!hasDraft && !manual)) {
            if (state.isLiveActive) item("wait") { LiveWaiting(state, actions) }
            else item("start") { StartHero(state, hasOverlayPermission, feedback, actions, ::startManual) }
            if (!state.isLiveActive) state.update?.takeIf { !it.popup && it.step != AppUpdate.Step.DONE }?.let { u -> item("update") { UpdateCard(u, actions) } }
            if (!state.isLiveActive) item("example") { Example { setManual(true); store.applyManualDraft(EXAMPLE) } }
            item("look") { Box(Modifier.padding(top = 8.dp)) { OverlayRow(state.settings, onOverlay) } }
            return true
        }
        return false
    }
    fun LazyListScope.stage(snap: DraftSnapshot) {
        item("tools") {
            DraftTools(state, onNew = { store.resetDraft(); if (!state.isLiveActive) startManual() }) { setManual(false); query = ""; store.resetDraft() }
        }
        item("stage") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Feedback(state, feedback)
                DraftStage(
                    snap, StageChance(if (finished) eval?.bo3BlueSetPercent else eval?.bluePercent), state.pickHistory,
                    onMap = onMap, onFirstPick = { if (it != snap.firstPick) store.toggleFirstPick() }, onSlot = { team, i, ban -> onSlot(Slot(team, i, ban)) }
                )
                if (!finished) TurnLine(state, snap, eval)
            }
        }
    }
    fun LazyListScope.advice(snap: DraftSnapshot) {
        if (finished) {
            if (eval != null) item("result") { Section(Modifier.padding(vertical = 8.dp)) { SetResult(eval, state) } }
            item("buttons") { FinishButtons(snap, eval) { store.resetDraft(); if (!state.isLiveActive) startManual() } }
            if (state.pickHistory.isNotEmpty()) item("report") { ReportCard(state.pickHistory) }
            if (eval?.matchups?.cells?.isNotEmpty() == true) item("duels") { Section(Modifier.padding(top = 12.dp)) { Matchups(eval, snap) } }
            return
        }
        if (eval != null) item("tips") { Suggestions(state, snap, eval) }
        if (state.isLiveActive) return
        val used = (snap.bluePicks + snap.redPicks + snap.bans).map(BrawlerCatalog::canonicalKey).toSet()
        val banTurn = snap.phase == DraftPhase.BAN && snap.totalPicks == 0
        val chance = eval?.picks.orEmpty().associate { it.key to it.winPercent }
        val rank = eval?.picks.orEmpty().withIndex().associate { (i, p) -> p.key to i }
        item("search") {
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val n = if (banTurn) "Ban ${snap.bans.size + 1}" else "Pick ${snap.totalPicks + 1}"
                    SearchField(query, "$n · " + t("Brawler suchen", "Search brawler"), Modifier.weight(1f)) { query = it }
                    if (!banTurn && rank.isNotEmpty()) Segmented(listOf(t("A–Z", "A–Z"), t("Beste", "Best")), if (byBest) 1 else 0, Modifier.width(126.dp), 46.dp) { byBest = it == 1 }
                }
                RoleFilter(role) { role = it }
            }
        }
        val list = filterBrawlers(query, role).let { l -> if (byBest && !banTurn) l.sortedBy { rank[it.key] ?: 999 } else l }
        if (list.isEmpty()) item("none") { Text(t("Kein Brawler gefunden.", "No brawler found."), color = SlesColors.TextSecondary) }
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
    // On a wide screen the draft stays in view while the suggestions scroll next to it.
    if (isWide() && snap != null && (hasDraft || manual)) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, space), verticalArrangement = gap) { stage(snap) }
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, space), verticalArrangement = gap) { advice(snap) }
    }
    else if (isWide()) Row(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 24.dp, bottom = space), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
        Column(Modifier.weight(0.85f)) {
            if (state.isLiveActive) LiveWaiting(state, actions) else StartHero(state, hasOverlayPermission, feedback, actions, ::startManual)
            if (!state.isLiveActive) state.update?.takeIf { !it.popup && it.step != AppUpdate.Step.DONE }?.let { UpdateCard(it, actions) }
            Box(Modifier.padding(top = 20.dp)) { OverlayRow(state.settings, onOverlay) }
        }
        if (!state.isLiveActive) Box(Modifier.weight(1f)) { Example { setManual(true); store.applyManualDraft(EXAMPLE) } }
    }
    else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, space), verticalArrangement = gap) {
        if (!intro() && snap != null) { stage(snap); advice(snap) }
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
private fun Header(state: OverlayHudState, actions: MainActions, openMe: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Logo(32.dp)
        Text(
            buildAnnotatedString { append("Sles"); withStyle(SpanStyle(color = SlesColors.TextSecondary)) { append("drafts") } },
            fontSize = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp, maxLines = 1, modifier = Modifier.weight(1f)
        )
        if (state.isLiveActive) Row(
            Modifier.height(40.dp).clip(CircleShape).background(SlesColors.SurfaceElevated).border(1.dp, SlesColors.HairlineStrong, CircleShape)
                .clickable(onClickLabel = t("Live stoppen", "Stop live"), onClick = actions.onStopLive).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(SlesColors.Green))
            Text("Live", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
            GlyphIcon(Glyph.Stop, 15.dp, SlesColors.TextSecondary)
        }
        val a = state.account
        val rank = RankedRank.of(a?.rankedElo)
        if (a == null) Box(
            Modifier.height(40.dp).clip(CircleShape).border(1.dp, SlesColors.HairlineStrong, CircleShape).clickable(onClick = openMe).padding(horizontal = 14.dp), contentAlignment = Alignment.Center
        ) { Text(t("Verbinden", "Connect"), fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
        else Row(
            Modifier.height(40.dp).widthIn(max = 170.dp).clip(CircleShape).background(SlesColors.SurfaceElevated).border(1.dp, SlesColors.Hairline, CircleShape).clickable(onClick = openMe).padding(start = 8.dp, end = 13.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (rank != null) OfficialImage(rank.asset, 25.dp) else GlyphIcon(Glyph.Person, 18.dp)
            Text(a.name, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun StartHero(state: OverlayHudState, hasPermission: Boolean, feedback: String?, actions: MainActions, onManual: () -> Unit) {
    Column(Modifier.padding(start = 4.dp, end = 4.dp, top = 26.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val small = LocalConfiguration.current.screenWidthDp < 360
        Text(t("Live-Draft", "Live draft"), fontSize = if (small) 42.sp else 54.sp, lineHeight = if (small) 44.sp else 54.sp, letterSpacing = if (small) (-1.8).sp else (-2.8).sp, fontWeight = FontWeight.Bold)
        Text(
            t("Zeigt dir über dem Spiel den besten Pick.", "Shows the best pick on top of the game."),
            color = SlesColors.TextSecondary, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(bottom = 6.dp)
        )
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(CircleShape).background(SlesColors.TextPrimary)
                .clickable { if (hasPermission) actions.onStartLive() else actions.onRequestOverlayPermission() }.padding(horizontal = 24.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            GlyphIcon(Glyph.Play, 24.dp, Color.Black)
            Text(t("Live starten", "Start live"), color = Color.Black, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
        }
        EnglishTip()
        if (!hasPermission) Text(
            t("Beim ersten Mal fragt Android nach „Über anderen Apps einblenden“.", "The first time, Android asks for “Display over other apps”."),
            color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton("Screenshot", Modifier.weight(1f), Glyph.Camera, onClick = actions.onPickScreenshot)
            ActionButton(t("Von Hand", "Manual"), Modifier.weight(1f), Glyph.Hand, onClick = onManual)
        }
        Feedback(state, feedback)
    }
}

/** The game shows map names in its own language; Slengine knows the English ones. */
@Composable
private fun EnglishTip() = Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    GlyphIcon(Glyph.Globe, 20.dp, SlesColors.TextPrimary)
    Text(t("Stell Brawl Stars auf Englisch, sonst erkennt die Slengine manche Maps nicht.", "Set Brawl Stars to English, otherwise Slengine misses some maps."), fontSize = 14.sp, lineHeight = 19.sp)
}

/** Live is running, no draft on the screen yet. */
@Composable
private fun LiveWaiting(state: OverlayHudState, actions: MainActions) {
    Column(Modifier.padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(t("Live läuft", "Live is on"), fontSize = 40.sp, lineHeight = 43.sp, letterSpacing = (-1.8).sp, fontWeight = FontWeight.Bold)
        Text(
            t("Sobald der Draft beginnt, zeigt das schwebende Fenster den besten Pick.", "As soon as the draft starts, the floating window shows the best pick."),
            color = SlesColors.TextSecondary, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(bottom = 6.dp)
        )
        EnglishTip()
        ActionButton(t("Brawl Stars öffnen", "Open Brawl Stars"), Modifier.fillMaxWidth(), Glyph.Play, primary = true, height = 58.dp, onClick = actions.onOpenGame)
        ActionButton(t("Live stoppen", "Stop live"), Modifier.fillMaxWidth(), Glyph.Stop, onClick = actions.onStopLive)
        Feedback(state, null)
    }
}

private val EXAMPLE = DraftSnapshot(
    "BELLESROCK", "Belle's Rock", "KNOCKOUT", DraftPhase.PICK, TeamColor.BLUE,
    listOf("MANDY", "MAX"), listOf("NAJIA", "BERRY"), emptyList()
)

/** A real position to try out; tapping opens it with the Slengine's numbers. */
@Composable
private fun Example(onOpen: () -> Unit) {
    Box(Modifier.clickable(onClickLabel = t("Beispiel öffnen", "Open example"), onClick = onOpen)) {
        DraftStage(EXAMPLE, StageChance(null), emptyList(), badge = t("Beispiel testen", "Try example"))
    }
}

internal val AppUpdate.label get() = name + if (megabytes > 0) " · $megabytes MB" else ""

@Composable
internal fun updateText(u: AppUpdate): String {
    return when (u.step) {
        AppUpdate.Step.LOADING -> t("Wird geladen … ${u.percent} %", "Downloading … ${u.percent}%")
        AppUpdate.Step.DONE -> t("Viel Spaß beim Draften.", "Have fun drafting.")
        AppUpdate.Step.INSTALLING -> t("Wird installiert. Die App schließt sich dabei kurz.", "Installing. The app closes for a moment.")
        AppUpdate.Step.RIGHT -> t("Android fragt nur einmal: Schalte auf der nächsten Seite den Schalter bei Slengine ein und geh zurück.", "Android asks only once: turn on the switch for Slengine on the next page, then go back.")
        AppUpdate.Step.OFFER -> when (u.problem) {
            null -> if (u.ready) t("Schon geladen. Ein Tipp genügt.", "Already loaded. One tap is enough.") else t("Einmal tippen, den Rest macht die App.", "One tap, the app does the rest.")
            AppUpdate.Problem.NET -> t("Keine Verbindung. Versuch es noch einmal.", "No connection. Try again.")
            AppUpdate.Problem.SPACE -> t("Zu wenig Speicher. Mach etwa 100 MB frei.", "Not enough storage. Free up about 100 MB.")
            AppUpdate.Problem.DAMAGED -> t("Der Download war unvollständig. Versuch es noch einmal.", "The download was incomplete. Try again.")
            AppUpdate.Problem.BLOCKED -> t("Dein Handy hat die Installation blockiert.", "Your phone blocked the installation.")
            AppUpdate.Problem.OTHER -> t("Das hat nicht geklappt.", "That did not work.")
        }
    }
}

@Composable
private fun UpdateBar(percent: Int) = Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(SlesColors.HairlineStrong)) {
    Box(Modifier.fillMaxWidth(percent / 100f).fillMaxHeight().background(SlesColors.TextPrimary))
}

/** The old way stays for phones that do not let the app install. */
@Composable
internal fun UpdateByHand(u: AppUpdate, actions: MainActions) {
    if (!u.busy && (u.problem != null || u.step == AppUpdate.Step.RIGHT)) Text(
        t("Lieber im Browser laden", "Download in the browser instead"), fontSize = 13.5.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clickable { actions.onOpenUrl(AppUpdater.APK) }.padding(vertical = 6.dp)
    )
}

/** A newer version of the app: one tap, the rest happens by itself. Never while Live runs, the app ends for it. */
@Composable
private fun UpdateCard(u: AppUpdate, actions: MainActions) {
    val text = updateText(u)
    Section(Modifier.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlyphIcon(Glyph.Download, 20.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(t("Neue Version da", "New version available"), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(u.label, color = SlesColors.TextSecondary, fontSize = 13.sp)
            }
            if (!u.busy) ActionButton(
                if (u.step == AppUpdate.Step.RIGHT) t("Weiter", "Continue") else if (u.problem != null) t("Nochmal", "Try again") else t("Aktualisieren", "Update"),
                primary = true, height = 44.dp, onClick = actions.onUpdate
            )
        }
        Text(text, color = if (u.problem != null || u.step == AppUpdate.Step.RIGHT) SlesColors.TextPrimary else SlesColors.TextSecondary, fontSize = 13.5.sp, lineHeight = 19.sp)
        if (u.step == AppUpdate.Step.LOADING) UpdateBar(u.percent)
        UpdateByHand(u, actions)
    }
}

@Composable
private fun Feedback(state: OverlayHudState, feedback: String?) {
    val err = state.evaluationError
    if (!feedback.isNullOrEmpty()) Text(feedback, color = SlesColors.TextSecondary, fontSize = 13.5.sp, lineHeight = 18.sp)
    if (err != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlyphIcon(Glyph.Warn, 14.dp, SlesColors.Yellow)
        Text(err, color = SlesColors.TextSecondary, fontSize = 13.5.sp)
    }
}

@Composable
private fun DraftTools(state: OverlayHudState, onNew: () -> Unit, onClose: () -> Unit) {
    val live = state.isLiveActive
    Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(if (live) "Live" else t("Von Hand", "Manual"), fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.9).sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (!live) SquareButton(Glyph.Undo, t("Rückgängig", "Undo")) { SlengineSessionStore.undo() }
        SquareButton(Glyph.Plus, t("Neuer Draft", "New draft"), onClick = onNew)
        if (!live) SquareButton(Glyph.Close, t("Schließen", "Close"), onClick = onClose)
    }
}

private fun teamChance(e: SlengineEvaluation) = if (e.activeTeam == TeamColor.RED) 1 - e.blueWinChance else e.blueWinChance

/** "Pick 5/6 · ihr wählt", the win curve so far, and the switch between bans and picks. */
@Composable
private fun TurnLine(state: OverlayHudState, snap: DraftSnapshot, eval: SlengineEvaluation?) {
    val turn = snap.currentTurnTeam
    val banTurn = snap.phase == DraftPhase.BAN && snap.totalPicks == 0
    Row(Modifier.padding(horizontal = 4.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (banTurn) "Ban ${minOf(6, snap.bans.size + 1)}/6".let { t(it, it) } else "Pick ${snap.totalPicks + 1}/6".let { t(it, it) },
                color = if (banTurn) SlesColors.TextPrimary else if (turn == TeamColor.RED) SlesColors.Red else SlesColors.Blue, fontSize = 22.sp, letterSpacing = (-0.6).sp, fontWeight = FontWeight.Bold, maxLines = 1
            )
            Text(
                if (state.isEvaluating) t("Rechnet …", "Calculating …") else if (banTurn) t("Bans eintragen", "Enter bans") else if (turn == TeamColor.RED) t("Gegner dran", "Enemy turn") else t("Ihr seid dran", "Your turn"),
                color = SlesColors.TextSecondary, fontSize = 13.sp, maxLines = 1
            )
        }
        if (banTurn && !state.isLiveActive) ActionButton(t("Weiter zu den Picks", "Go to picks")) { SlengineSessionStore.setBanPhase(false) }
        else if (snap.totalPicks == 0 && !state.isLiveActive) ActionButton(t("Bans eintragen", "Enter bans")) { SlengineSessionStore.setBanPhase(true) }
        else if (snap.totalPicks > 0) Box(Modifier.width(150.dp)) {
            val best = eval?.picks?.firstOrNull()?.shownChance
            WinCurve(state.pickHistory, if (best == null) null else if (eval.activeTeam == TeamColor.RED) 1 - best else best)
        }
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
                drawCircle(SlesColors.Background, 5.dp.toPx(), Offset(x(i + 1), y(vals[i + 1])))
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
            }, fontSize = 22.sp, lineHeight = 27.sp, letterSpacing = (-0.7).sp, fontWeight = FontWeight.Bold
        )
        val stakes = state.eloEstimate?.stakes?.takeIf { it.size == 4 }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
            val colors = listOf(SlesColors.Blue, Color(0xFF3A5F96), Color(0xFF96404E), SlesColors.Red)
            for (i in 0..3) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${probs[i]} %", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Box(Modifier.fillMaxWidth().height((120f * probs[i] / probs.max()).coerceAtLeast(4f).dp).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(colors[i]))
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
    }
}

private fun signed(v: Int) = if (v > 0) "+$v" else if (v < 0) "\u2212${-v}" else "0"
private fun signColor(v: Double) = if (v > 0.0005) SlesColors.Green else if (v < -0.0005) SlesColors.Red else SlesColors.TextSecondary

@Composable
private fun FinishButtons(snap: DraftSnapshot, eval: SlengineEvaluation?, onNew: () -> Unit) {
    val ctx = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionButton(t("Teilen", "Share"), Modifier.weight(1f), Glyph.Share, primary = true) {
            fun names(l: List<String>) = l.joinToString(", ") { BrawlerCatalog.displayName(it) }
            val text = "${com.slesdrafts.slengine.model.MapCatalog.shownName(snap.mapKey, snap.mapName)}\n${names(snap.bluePicks)} (${eval?.bo3BlueSetPercent ?: 50} %)\nvs\n${names(snap.redPicks)} (${100 - (eval?.bo3BlueSetPercent ?: 50)} %)\nslesdrafts.com"
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
        }
        ActionButton(t("Neuer Draft", "New draft"), Modifier.weight(1f), onClick = onNew)
    }
}

@Composable
private fun Suggestions(state: OverlayHudState, snap: DraftSnapshot, eval: SlengineEvaluation) {
    val en = LocalEnglish.current
    val best = eval.picks.firstOrNull()
    // In a live draft the screen decides what is picked, not a tap here.
    fun tap(p: PickRecommendation): (() -> Unit)? = if (state.isLiveActive) null else { -> applyPick(snap, p) }
    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
        val hasFilters = state.account?.ownedP11Keys?.isNotEmpty() == true || state.settings.favoriteBrawlerKeys.isNotEmpty()
        if (hasFilters && snap.phase != DraftPhase.BAN) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (state.account?.ownedP11Keys?.isNotEmpty() == true) Pill(t("Power 11", "Power 11"), state.settings.onlyPower11) { SlengineSessionStore.updateSettings { it.copy(onlyPower11 = !it.onlyPower11) } }
            if (state.settings.favoriteBrawlerKeys.isNotEmpty()) Pill(t("Favoriten", "Favorites"), state.settings.onlyFavorites) { SlengineSessionStore.updateSettings { it.copy(onlyFavorites = !it.onlyFavorites) } }
        }
        if (best == null) {
            if (eval.bans.isNotEmpty()) BanTips(eval, !state.isLiveActive) else Text(t("Keine Vorschläge für diese Lage.", "No suggestions here."), color = SlesColors.TextSecondary)
            return@Column
        }
        if (eval.poolMissed) Text(
            if (eval.pool?.favorites == true) t("Kein Favorit passt hier. Das sind die besten von allen.", "No favorite fits here. These are the best of all.") else t("Kein Power 11 passt hier. Das sind die besten von allen.", "No Power 11 fits here. These are the best of all."),
            color = SlesColors.Yellow, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 4.dp)
        )
        val before = teamChance(eval)
        BestMove(best, before, eval, snap, tap(best))
        val more = eval.picks.drop(1).take(5)
        if (more.isNotEmpty()) Section(gap = 0.dp) {
            Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SectionTitle(t("Weitere Picks", "More picks"))
                Text(t("Abstand zum besten Pick", "Gap to the best pick"), color = SlesColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            more.forEachIndexed { i, p ->
                if (i > 0) Hairline()
                PickRow(i + 2, p, before, eval, tap(p))
            }
        }
        if (eval.matchups?.cells?.isNotEmpty() == true) Section { Matchups(eval, snap) }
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
        p.partnerKey?.let { BrawlerPortrait(it, size = size.dp, corner = corner.dp, borderColor = SlesColors.Background, borderWidth = 2.dp) }
    }
}

private fun title(p: PickRecommendation) = if (p.partnerName != null) "${p.displayName} + ${p.partnerName}" else p.displayName

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BestMove(p: PickRecommendation, before: Double, eval: SlengineEvaluation, snap: DraftSnapshot, onClick: (() -> Unit)?) {
    val en = LocalEnglish.current
    val gain = p.shownChance - before
    val double = p.partnerKey != null
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)) {
        Row(Modifier.fillMaxWidth().height(212.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.weight(if (double) 1.15f else 0.85f).fillMaxHeight(), horizontalArrangement = Arrangement.Center) {
                BrawlerFigure(p.key, Modifier.weight(1f).fillMaxHeight(), if (double) 0.17f else 0.27f, 200.dp)
                p.partnerKey?.let { BrawlerFigure(it, Modifier.weight(1f).fillMaxHeight(), 0.17f, 200.dp) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Caps(if (eval.activeTeam == TeamColor.RED) t("Gegner", "Enemy") else eval.pool?.takeIf { !eval.poolMissed }?.let { p -> if (p.power11 && p.favorites) t("Favorit mit P11", "Favorite with P11") else if (p.favorites) t("Dein Favorit", "Your favorite") else t("Dein Power 11", "Your Power 11") } ?: t("Bester Zug", "Best move"), SlesColors.TextSecondary)
                Text(title(p), fontSize = if (double) 21.sp else 32.sp, lineHeight = if (double) 24.sp else 34.sp, fontWeight = FontWeight.Bold, letterSpacing = if (double) (-0.7).sp else (-1.4).sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                p.reasons.firstOrNull()?.let { Text(it, color = SlesColors.TextSecondary, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                Text(formatPoints(gain, en), color = signColor(gain), fontSize = 46.sp, lineHeight = 50.sp, letterSpacing = (-2.4).sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text((if (en) L("to ") else "auf ") + "${p.winPercent} %", color = SlesColors.TextSecondary, fontSize = 14.sp, maxLines = 1)
            }
        }
        val notes = buildList {
            if (eval.p11LostWinPoints != null && eval.p11SkippedBestName != null) add((if (en) L("Without filter: ") else "Ohne Filter: ") + eval.p11SkippedBestName + " " + formatPoints(eval.p11LostWinPoints / 100, en))
        }
        // What the other team most likely takes next, and the strongest counter that is still free.
        val counter = eval.openCounter(p, snap)
        if (p.replies.isNotEmpty() || counter != null) {
            Hairline()
            val red = eval.activeTeam == TeamColor.RED
            val other = if (red) SlesColors.Blue else SlesColors.Red
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (p.replies.isNotEmpty()) FooterPart {
                    Text(if (red) t("Ihr danach", "You next") else t("Gegner danach", "Enemy next"), color = SlesColors.TextSecondary, fontSize = 13.sp, maxLines = 1)
                    p.replies.forEach { BrawlerPortrait(it, size = 28.dp, corner = 14.dp, borderColor = other, borderWidth = 1.5.dp) }
                    if (p.replies.size == 1) Text(BrawlerCatalog.displayName(p.replies[0]), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                if (counter != null) FooterPart {
                    BrawlerPortrait(counter.counterKey, size = 28.dp, corner = 14.dp, borderColor = other, borderWidth = 1.5.dp)
                    Text(t("kontert", "counters"), color = SlesColors.TextSecondary, fontSize = 13.sp, maxLines = 1)
                    counter.ownKey?.let { BrawlerPortrait(it, size = 28.dp, corner = 14.dp, borderColor = if (red) SlesColors.Red else SlesColors.Blue, borderWidth = 1.5.dp) }
                    Text(formatPoints(-kotlin.math.abs(counter.costPoints) / 100, en), color = SlesColors.Red, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        if (notes.isNotEmpty()) {
            Hairline()
            Text(notes.joinToString("\n"), color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp))
        }
    }
}

@Composable
private fun FooterPart(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.height(28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp), content = content)

@Composable
private fun PickRow(n: Int, p: PickRecommendation, before: Double, eval: SlengineEvaluation, onClick: (() -> Unit)?) {
    val gain = com.slesdrafts.slengine.model.pointsOf(p, before)
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("$n", color = SlesColors.TextMuted, fontSize = 12.sp, modifier = Modifier.width(12.dp))
        Portraits(p, 40, 12)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title(p), fontSize = 16.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            p.reasons.firstOrNull()?.let { Text(it, color = SlesColors.TextSecondary, fontSize = 12.5.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        Next(p, eval, 24)
        Text(formatPoints(gain, LocalEnglish.current), color = if (gain <= -0.03) SlesColors.Red else SlesColors.TextPrimary, fontSize = 19.sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun BanTips(eval: SlengineEvaluation, canPlace: Boolean) {
    val tips = eval.bans.take(6)
    // The same reason under every brawler says it once, next to the title.
    val shared = tips.first().reason.takeIf { r -> r.isNotBlank() && tips.all { it.reason == r } }
    val columns = if (tips.size == 4) 4 else 3
    Section(gap = 14.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SectionTitle(t("Gute Bans", "Good bans"))
            if (shared != null) Text(shared, color = SlesColors.TextSecondary, fontSize = 13.sp)
        }
        tips.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { b ->
                    Column(
                        Modifier.weight(1f).then(if (canPlace) Modifier.clickable { SlengineSessionStore.placeNext(b.key, true) } else Modifier),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        BrawlerFigure(b.key, Modifier.fillMaxWidth().height(116.dp).clipToBounds(), if (columns == 4) 0.115f else 0.14f, 112.dp)
                        Text(b.displayName, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                        if (shared == null) Text(b.reason, color = SlesColors.TextSecondary, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Matchups(eval: SlengineEvaluation, snap: DraftSnapshot) {
    val en = LocalEnglish.current
    val cells = eval.matchups?.cells.orEmpty()
    val narrow = LocalConfiguration.current.screenWidthDp < 360
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(t("Matchups", "Matchups"))
            Text(t("Punkte je Duell", "Points per duel"), color = SlesColors.TextMuted, fontSize = 12.5.sp)
        }
        for (own in snap.bluePicks.map(BrawlerCatalog::canonicalKey)) {
            val row = cells.filter { it.blueKey == own }
            if (row.isEmpty()) continue
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BrawlerPortrait(own, size = 38.dp, corner = 12.dp)
                for (c in row) Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)
                ) {
                    BrawlerPortrait(c.redKey, size = if (narrow) 22.dp else 28.dp, corner = 9.dp)
                    Text(formatPoints(c.points / 100, en), color = signColor(c.points / 100), fontSize = if (narrow) 11.sp else 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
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
    Section(Modifier.padding(top = 12.dp), gap = 0.dp) {
        Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(t("Draft-Zeugnis", "Draft report"), Modifier.weight(1f))
            for ((team, c) in listOf(TeamColor.BLUE to SlesColors.Blue, TeamColor.RED to SlesColors.Red)) teamAccuracy(history, team)?.let {
                Text("$it %", color = c, fontSize = 22.sp, letterSpacing = (-0.6).sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 14.dp))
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
                Text(formatPoints(h.shownPoints / 100, en), color = signColor(h.shownPoints), fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
