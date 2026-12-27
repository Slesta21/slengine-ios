package com.slesdrafts.slengine.ui

import coil.compose.AsyncImage
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.draw.alpha
import com.slesdrafts.slengine.engine.PickPool
import com.slesdrafts.slengine.engine.BuildPart
import com.slesdrafts.slengine.engine.BuildAdvice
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.slesdrafts.slengine.model.teamAccuracy
import com.slesdrafts.slengine.update.AppUpdate
import com.slesdrafts.slengine.update.AppUpdater

private data class Slot(val team: TeamColor, val index: Int, val ban: Boolean)

/** Sheets on top of the pages. */
enum class Panel { None, Map, Favorites, Comfort, Language, Protect }

/** "Me" has no place in the bar: the button at the top right opens it. */
enum class Tab(val inBar: Boolean = true) { Live, Overlay, History, Settings, Me(false), Draft(false) }

/** Buttons that need the activity. */
class MainActions(
    val onRequestOverlayPermission: () -> Unit = {},
    val onStartLive: () -> Unit = {},
    val onShowOverlay: () -> Unit = {},
    val onStopLive: () -> Unit = {},
    val onPickScreenshot: () -> Unit = {},
    val onOpenGame: () -> Unit = {},
    val onOpenUrl: (String) -> Unit = {},
    val onReminder: (Boolean) -> Unit = {},
    val onUpdate: () -> Unit = {},
    val onShowUpdate: () -> Unit = {},
    val onUpdateLater: () -> Unit = {},
    val onUpdateSeen: () -> Unit = {}
)

/** The whole screen for one state, without own data access (also used by the screenshot tests). */
@Composable
fun MainContent(
    state: OverlayHudState, hasOverlayPermission: Boolean, screenshotFeedback: String?, actions: MainActions,
    initialPanel: Panel = Panel.None, initialTab: Tab = Tab.Live,
    /** Android tells us which app is open: needed for the reminder. */
    canSeeGame: Boolean = false, screenshotId: Int = 0
) {
    val store = SlengineSessionStore
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var panel by rememberSaveable { mutableStateOf(initialPanel) }
    var wasLive by rememberSaveable { mutableStateOf(state.isLiveActive) }
    var slot by remember { mutableStateOf<Slot?>(null) }
    LaunchedEffect(state.isLiveActive) {
        if (state.isLiveActive && !wasLive) {
            panel = Panel.None
            slot = null
            tab = Tab.Live
        }
        wasLive = state.isLiveActive
    }
    var openedScreenshot by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(screenshotId) {
        if (!state.isLiveActive && screenshotId != 0 && openedScreenshot != screenshotId) {
            openedScreenshot = screenshotId
            tab = Tab.Draft
        }
    }

    val page = rememberGlassSource()
    val snap = state.snapshot
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Box(Modifier.fillMaxSize().background(SlesColors.Background)) {
        Column(Modifier.fillMaxSize().glassSource(page).statusBarsPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            val wide = isWide()
            Box(Modifier.widthIn(max = if (wide) 1180.dp else 720.dp)) { Header(state, actions) { tab = Tab.Me } }
            Box(Modifier.weight(1f).widthIn(max = if (wide && (tab == Tab.Live || tab == Tab.Draft || tab == Tab.Overlay)) 1180.dp else 720.dp).fillMaxWidth()) {
                when (tab) {
                    Tab.Live -> LivePage(state, hasOverlayPermission, screenshotFeedback, actions, store::updateSettings,
                        onOverlay = { tab = Tab.Overlay }, onBoard = { tab = Tab.Draft })
                    Tab.Draft -> if (snap != null) DraftPage(state, snap, screenshotFeedback,
                        onClose = { tab = Tab.Live }, onMap = { panel = Panel.Map }, onSlot = { slot = it })
                    else LaunchedEffect(Unit) { tab = Tab.Live }
                    Tab.Overlay -> OverlayPage(state.settings, store::updateSettings)
                    Tab.History -> HistoryPage(state.savedDrafts, state.isLiveActive, screenshotFeedback,
                        onManual = { store.resetDraft(DraftPhase.BAN); tab = Tab.Draft },
                        onScreenshot = actions.onPickScreenshot,
                        onOpen = { store.openSaved(it); tab = Tab.Draft }, onDelete = store::deleteSaved)
                    Tab.Me -> MePage(state, store::connectAccount, { store.refreshAccount(onlyIfOld = false) }, store::disconnectAccount, store::updateSettings,
                        { panel = Panel.Favorites }, { panel = Panel.Comfort }, { panel = Panel.Protect })
                    Tab.Settings -> SettingsPage(state, store::updateSettings, actions.onOpenUrl, actions.onShowUpdate, hasOverlayPermission && canSeeGame, actions.onReminder, { tab = Tab.Me }, { tab = Tab.Overlay }) { panel = Panel.Language }
                }
            }
        }
        if (!typing) BottomBar(tab, page, state.settings.reduceMotion, Modifier.align(Alignment.BottomCenter)) { tab = it }
        if (tab != Tab.Live) BackHandler { tab = Tab.Live }

        val close = { panel = Panel.None }
        when (panel) {
            Panel.None -> {}
            Panel.Language -> LanguageSheet(state.settings, store::updateSettings, close)
            Panel.Map -> MapSheet(snap?.mapKey, { store.selectMap(it, if (state.isLiveActive) DraftPhase.PICK else DraftPhase.BAN); close() }, close)
            Panel.Favorites -> {
                val favs = state.settings.favoriteBrawlerKeys.map(BrawlerCatalog::canonicalKey).toSet()
                val p11 = state.account?.ownedP11Keys.orEmpty()
                val top = remember(state.account) { state.account?.mostPlayed(12).orEmpty() }
                fun save(k: Set<String>) = store.updateSettings { it.copy(favoriteBrawlerKeys = k.sorted()) }
                ChooseBrawlersSheet(t("Favoriten", "Favorites"), favs, p11, { save(if (it in favs) favs - it else favs + it) }, { save(p11) }, { save(emptySet()) }, close, top, { save(top) })
            }
            Panel.Comfort -> ChooseBrawlersSheet(t("Komfort-Brawler", "Comfort brawlers"), state.comfortKeys, emptySet(), store::toggleComfort, null, null, close)
            Panel.Protect -> {
                val selected = state.settings.protectedBrawler
                fun choose(key: String?) {
                    store.updateSettings { it.copy(protectedBrawler = key) }
                    close()
                }
                ChooseBrawlersSheet(t("Geplanter Pick", "Planned pick"), setOfNotNull(selected), state.account?.ownedP11Keys.orEmpty(),
                    { choose(it.takeUnless { key -> key == selected }) }, null, { choose(null) }, close)
            }
        }

        // Not over a draft: whoever is in one sees it afterwards.
        val drafting = tab == Tab.Draft || slot != null || panel != Panel.None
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
                onSelect = { store.changeSlot(s.team, at, s.ban, it); slot = null }, onDismiss = { slot = null }
            )
        }
    }
}

@Composable
private fun DraftPage(
    state: OverlayHudState, snap: DraftSnapshot, feedback: String?, onClose: () -> Unit,
    onMap: () -> Unit, onSlot: (Slot) -> Unit
) {
    val store = SlengineSessionStore
    var query by rememberSaveable { mutableStateOf("") }
    var role by rememberSaveable { mutableStateOf<BrawlerRole?>(null) }
    var byBest by rememberSaveable { mutableStateOf(false) }
    val eval = state.evaluation?.takeIf { it.mapKey == snap.mapKey }
    val finished = snap.totalPicks >= 6
    val space = barSpace()
    val gap = Arrangement.spacedBy(12.dp)
    fun newDraft() { query = ""; role = null; store.resetDraft(DraftPhase.BAN) }
    fun LazyListScope.stage(snap: DraftSnapshot) {
        item("tools") {
            DraftTools(state, onNew = ::newDraft, onClose = onClose)
        }
        item("stage") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Feedback(state, feedback)
                DraftStage(
                    snap, StageChance(if (finished) state.setBluePercent else eval?.bluePercent), state.pickHistory,
                    onMap = onMap, onFirstPick = { if (it != snap.firstPick) store.toggleFirstPick() }, onSlot = { team, i, ban -> onSlot(Slot(team, i, ban)) }
                )
                if (!finished) TurnLine(state, snap, eval)
            }
        }
    }
    fun LazyListScope.advice(snap: DraftSnapshot) {
        if (finished) {
            if (eval != null) item("result") { Section(Modifier.padding(vertical = 8.dp)) { SetResult(eval, state) } }
            item("buttons") { FinishButtons(snap, eval, ::newDraft) }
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
    if (isWide()) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, space), verticalArrangement = gap) { stage(snap) }
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, space), verticalArrangement = gap) { advice(snap) }
    }
    else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, space), verticalArrangement = gap) {
        stage(snap); advice(snap)
    }
}

private fun picks(s: DraftSnapshot, team: TeamColor) = if (team == TeamColor.BLUE) s.bluePicks else s.redPicks

@Composable
private fun Header(state: OverlayHudState, actions: MainActions, openMe: () -> Unit) {
    val width = LocalConfiguration.current.screenWidthDp
    val textWidth = width / LocalDensity.current.fontScale
    val compact = textWidth < if (state.isLiveActive) 480 else 300
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!state.isLiveActive || textWidth >= 280) Logo(32.dp)
        if (state.isLiveActive) {
            Text(t("Live läuft", "Live is on"), Modifier.weight(1f), color = SlesColors.Green,
                fontSize = 14.sp, fontWeight = FontWeight.Medium)
            val stopLabel = t("Live stoppen", "Stop live")
            Box(Modifier.widthIn(min = 48.dp, max = (width * .42f).dp)
                .heightIn(min = 48.dp).clickable(role = Role.Button, onClick = actions.onStopLive)
                .semantics { contentDescription = stopLabel }.padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center) {
                Text(t("Stoppen", "Stop"), color = SlesColors.Red, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        } else Text(
            buildAnnotatedString { append("Sles"); withStyle(SpanStyle(color = SlesColors.TextSecondary)) { append("drafts") } },
            fontSize = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp, maxLines = 1, modifier = Modifier.weight(1f)
        )
        val a = state.account
        val rank = RankedRank.of(a?.rankedElo)
        if (compact) {
            val label = a?.name ?: t("Verbinden", "Connect")
            Box(Modifier.size(48.dp).clip(CircleShape).border(1.dp, SlesColors.HairlineStrong, CircleShape)
                .clickable(role = Role.Button, onClick = openMe).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                if (rank != null) OfficialImage(rank.asset, 25.dp) else GlyphIcon(Glyph.Person, 20.dp)
            }
        } else if (a == null) Box(
            Modifier.height(48.dp).clip(CircleShape).border(1.dp, SlesColors.HairlineStrong, CircleShape).clickable(role = Role.Button, onClick = openMe).padding(horizontal = 14.dp), contentAlignment = Alignment.Center
        ) { Text(t("Verbinden", "Connect"), fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
        else Row(
            Modifier.height(48.dp).widthIn(max = if (state.isLiveActive) 106.dp else 170.dp).clip(CircleShape).background(SlesColors.SurfaceElevated).border(1.dp, SlesColors.Hairline, CircleShape).clickable(role = Role.Button, onClick = openMe).padding(start = 8.dp, end = 13.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (rank != null) OfficialImage(rank.asset, 25.dp) else GlyphIcon(Glyph.Person, 18.dp)
            Text(a.name, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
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
internal fun UpdateRow(u: AppUpdate, actions: MainActions) {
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
                height = 48.dp, onClick = actions.onUpdate
            )
        }
        Text(text, color = if (u.problem != null || u.step == AppUpdate.Step.RIGHT) SlesColors.TextPrimary else SlesColors.TextSecondary, fontSize = 13.5.sp, lineHeight = 19.sp)
        if (u.step == AppUpdate.Step.LOADING) UpdateBar(u.percent)
        UpdateByHand(u, actions)
    }
}

@Composable
internal fun Feedback(state: OverlayHudState, feedback: String?) {
    val err = state.evaluationError
    if (!feedback.isNullOrEmpty()) Text(feedback, color = SlesColors.TextSecondary, fontSize = 13.5.sp, lineHeight = 18.sp)
    if (err != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlyphIcon(Glyph.Warn, 14.dp, SlesColors.Yellow)
        Text(err, Modifier.weight(1f), color = SlesColors.TextSecondary, fontSize = 13.5.sp)
        if (!state.isEvaluating && !com.slesdrafts.slengine.engine.SlesdraftsApp.isPaused && "403" !in err) {
            SquareButton(Glyph.Reload, t("Erneut versuchen", "Retry"), onClick = SlengineSessionStore::retryEvaluation)
        }
    }
}

@Composable
private fun DraftTools(state: OverlayHudState, onNew: () -> Unit, onClose: () -> Unit) {
    val live = state.isLiveActive
    Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(if (live) t("Live", "Live") else t("Von Hand", "Manual"), fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.9).sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (!live) SquareButton(Glyph.Undo, t("Rückgängig", "Undo")) { SlengineSessionStore.undo() }
        SquareButton(Glyph.Plus, t("Neuer Draft", "New draft"), onClick = onNew)
        SquareButton(Glyph.Close, t("Schließen", "Close"), onClick = onClose)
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
    val blue = state.setBluePercent ?: 50
    val ends = state.setEnds
    val top = ends.maxBy { it.percent }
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
                withStyle(SpanStyle(color = if (top.index < 2) SlesColors.Blue else SlesColors.Red, fontWeight = FontWeight.Bold)) { append(top.label) }
            }, fontSize = 22.sp, lineHeight = 27.sp, letterSpacing = (-0.7).sp, fontWeight = FontWeight.Bold
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
            val colors = listOf(SlesColors.Blue, Color(0xFF3A5F96), Color(0xFF96404E), SlesColors.Red)
            for (e in ends) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${e.percent} %", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Box(Modifier.fillMaxWidth().height((120f * e.percent / top.percent).coerceAtLeast(4f).dp).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(colors[e.index]))
                Text(e.label, color = if (e == top) SlesColors.TextPrimary else SlesColors.TextMuted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                if (e.elo != null) Text(signed(e.elo), color = signColor(e.elo.toDouble()), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        state.eloEstimate?.let { e ->
            // Below Masters the numbers would not be exact, so none stand there.
            if (e.inexact) Text("Elo " + t("ungenau", "inaccurate"), color = SlesColors.TextSecondary)
        }
    }
}

private fun signed(v: Int) = signFirst(if (v > 0) "+$v" else if (v < 0) "\u2212${-v}" else "0")
private fun signColor(v: Double) = if (v > 0.0005) SlesColors.Green else if (v < -0.0005) SlesColors.Red else SlesColors.TextSecondary

@Composable
private fun FinishButtons(snap: DraftSnapshot, eval: SlengineEvaluation?, onNew: () -> Unit) {
    val ctx = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionButton(t("Teilen", "Share"), Modifier.weight(1f), Glyph.Share, primary = true) {
            fun names(l: List<String>) = l.joinToString(", ") { BrawlerCatalog.displayName(it) }
            val chance = eval?.bo3BlueSetPercent
            fun score(percent: Int?) = percent?.let { " ($it %)" }.orEmpty()
            val text = "${com.slesdrafts.slengine.model.MapCatalog.shownName(snap.mapKey, snap.mapName)}\n${names(snap.bluePicks)}${score(chance)}\nvs\n${names(snap.redPicks)}${score(chance?.let { 100 - it })}\nslesdrafts.com"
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
    fun tap(p: PickRecommendation): (() -> Unit)? = if (state.isLiveActive) null else { -> SlengineSessionStore.placeNext(p.key, false, p.partnerKey) }
    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
        val hasFilters = state.account?.ownedP11Keys?.isNotEmpty() == true || state.settings.favoriteBrawlerKeys.isNotEmpty()
        if (hasFilters && snap.phase != DraftPhase.BAN) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (state.account?.ownedP11Keys?.isNotEmpty() == true) Pill(t("Power 11", "Power 11"), state.settings.onlyPower11) { SlengineSessionStore.updateSettings { it.copy(onlyPower11 = !it.onlyPower11) } }
            if (state.settings.favoriteBrawlerKeys.isNotEmpty()) Pill(t("Favoriten", "Favorites"), state.settings.onlyFavorites) { SlengineSessionStore.updateSettings { it.copy(onlyFavorites = !it.onlyFavorites) } }
        }
        if (snap.phase == DraftPhase.BAN || best == null) {
            if (eval.bans.isNotEmpty() && snap.phase == DraftPhase.BAN) BanTips(eval, !state.isLiveActive) else Text(t("Keine Vorschläge für diese Lage.", "No suggestions here."), color = SlesColors.TextSecondary)
            return@Column
        }
        if (eval.poolMissed) Text(
            if (eval.pool?.favorites == true) t("Kein Favorit passt hier. Das sind die besten von allen.", "No favorite fits here. These are the best of all.") else if (eval.pool?.equipped == true) t("Hier hat keiner alles, was du willst. Das sind die besten von allen.", "None here has everything you asked for. These are the best of all.") else t("Kein Power 11 passt hier. Das sind die besten von allen.", "No Power 11 fits here. These are the best of all."),
            color = SlesColors.Yellow, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 4.dp)
        )
        val before = teamChance(eval)
        // The build only matters for the player's own pick.
        val kit = { key: String? -> if (key.isNullOrEmpty() || !state.settings.showBuild || !PickPool.appliesTo(snap, eval.activeTeam)) emptyList() else BuildAdvice.of(key, snap.mapKey, state.account) }
        BestMove(best, before, eval, snap, kit, tap(best))
        val more = eval.picks.drop(1).take(5)
        if (more.isNotEmpty()) Section(gap = 0.dp) {
            Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SectionTitle(t("Weitere Picks", "More picks"))
                Text(t("Abstand zum besten Pick", "Gap to the best pick"), color = SlesColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            more.forEachIndexed { i, p ->
                if (i > 0) Hairline()
                PickRow(i + 2, p, before, eval, kit, tap(p))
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
private fun BestMove(p: PickRecommendation, before: Double, eval: SlengineEvaluation, snap: DraftSnapshot, kit: (String?) -> List<BuildPart>, onClick: (() -> Unit)?) {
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
                Caps(if (eval.activeTeam == TeamColor.RED) t("Gegner", "Enemy") else eval.pool?.takeIf { !eval.poolMissed }?.title ?: t("Bester Zug", "Best move"), SlesColors.TextSecondary)
                Text(title(p), fontSize = if (double) 21.sp else 32.sp, lineHeight = if (double) 24.sp else 34.sp, fontWeight = FontWeight.Bold, letterSpacing = if (double) (-0.7).sp else (-1.4).sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                p.reasons.firstOrNull()?.let { Text(it, color = SlesColors.TextSecondary, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                Text(shownPoints(gain, en), color = signColor(gain), fontSize = 46.sp, lineHeight = 50.sp, letterSpacing = (-2.4).sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text((if (en) L("to ") else "auf ") + "${p.winPercent} %", color = SlesColors.TextSecondary, fontSize = 14.sp, maxLines = 1)
            }
        }
        val notes = buildList {
            if (eval.p11LostWinPoints != null && eval.p11SkippedBestName != null) add((if (en) L("Without filter: ") else "Ohne Filter: ") + eval.p11SkippedBestName + " " + shownPoints(eval.p11LostWinPoints / 100, en))
        }
        val builds = listOfNotNull(p.key, p.partnerKey).map { it to kit(it) }.filter { it.second.isNotEmpty() }
        if (builds.isNotEmpty()) {
            Hairline()
            Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((key, parts) in builds) FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (double) Text(BrawlerCatalog.displayName(key), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.align(Alignment.CenterVertically))
                    // Hypercharge has no choice, so it is only there when it is missing.
                    for (part in parts) if (part.kind != BuildPart.Kind.HYPERCHARGE || !part.owned) FooterPart {
                        BuildIcon(part, 28.dp)
                        Text(part.note ?: part.kind.label, color = if (part.owned) SlesColors.TextPrimary else SlesColors.TextSecondary, fontSize = 13.sp, maxLines = 1)
                    }
                }
            }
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
                    Text(shownPoints(-kotlin.math.abs(counter.costPoints) / 100, en), color = SlesColors.Red, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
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

/** Grey = the player does not own it, rainbow edge = with its Buffie. */
@Composable
private fun BuildIcon(part: BuildPart, size: Dp) {
    var url by remember(part) { mutableStateOf(part.url) }
    AsyncImage(url, part.note ?: part.kind.label, Modifier.size(size).alpha(if (part.owned) 1f else .45f), onError = { url = part.plain },
        colorFilter = if (part.owned) null else androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) }))
}

@Composable
private fun PickRow(n: Int, p: PickRecommendation, before: Double, eval: SlengineEvaluation, kit: (String?) -> List<BuildPart>, onClick: (() -> Unit)?) {
    val gain = com.slesdrafts.slengine.model.pointsOf(p, before)
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("$n", color = SlesColors.TextMuted, fontSize = 12.sp, modifier = Modifier.width(12.dp))
        Portraits(p, 40, 12)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title(p), fontSize = 16.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            p.reasons.firstOrNull()?.let { Text(it, color = SlesColors.TextSecondary, fontSize = 12.5.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        if (p.partnerKey == null) kit(p.key).filter { it.kind != BuildPart.Kind.HYPERCHARGE }.takeIf { it.isNotEmpty() }?.let { parts ->
            // Small on narrow phones, so that the name keeps its line.
            val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360
            Row(horizontalArrangement = Arrangement.spacedBy(if (narrow) 1.dp else 3.dp)) { for (part in parts) BuildIcon(part, if (narrow) 18.dp else 24.dp) }
        }
        Next(p, eval, 24)
        Text(shownPoints(gain, LocalEnglish.current), color = if (gain <= -0.03) SlesColors.Red else SlesColors.TextPrimary, fontSize = 19.sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.Bold)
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
                    Text(shownPoints(c.points / 100, en), color = signColor(c.points / 100), fontSize = if (narrow) 11.sp else 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                val sum = row.sumOf { it.points } / 100
                Text(shownPoints(sum, en), color = signColor(sum), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(42.dp))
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
                Text(shownPoints(h.shownPoints / 100, en), color = signColor(h.shownPoints), fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
