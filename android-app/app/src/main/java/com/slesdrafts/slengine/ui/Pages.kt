package com.slesdrafts.slengine.ui

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.RowScope
import coil.compose.AsyncImage
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slesdrafts.slengine.engine.AccountEloService
import com.slesdrafts.slengine.engine.BuildPart
import com.slesdrafts.slengine.engine.PickPool
import com.slesdrafts.slengine.engine.SavedDraft
import com.slesdrafts.slengine.engine.SlesdraftsApp
import com.slesdrafts.slengine.update.AppUpdater
import com.slesdrafts.slengine.model.ConnectedAccount
import com.slesdrafts.slengine.model.L
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.RankedRank
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.SlesLang
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.model.teamAccuracy
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun Page(gap: Dp = 26.dp, content: LazyListScope.() -> Unit) =
    LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize(), contentPadding = PaddingValues(12.dp, 22.dp, 12.dp, barSpace()), verticalArrangement = Arrangement.spacedBy(gap), content = content)

@Composable
internal fun PageTitle(text: String, sub: String? = null) {
    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text, fontSize = 42.sp, lineHeight = 44.sp, letterSpacing = (-2).sp, fontWeight = FontWeight.Bold)
        if (sub != null) Text(sub, color = SlesColors.TextSecondary, fontSize = 15.sp, lineHeight = 21.sp)
    }
}

@Composable
fun HistoryPage(
    drafts: List<SavedDraft>, live: Boolean, feedback: String?, onManual: () -> Unit, onScreenshot: () -> Unit,
    onOpen: (SavedDraft) -> Unit, onDelete: (Long) -> Unit, analysis: @Composable () -> Unit = {}
) {
    val en = LocalEnglish.current
    val lang = LocalLang.current
    Page {
        item("title") { PageTitle(t("Letzte Drafts", "Recent drafts"), if (drafts.isEmpty()) t("Fertige Drafts landen hier.", "Finished drafts are saved here.") else null) }
        if (!live) item("tools") {
            Section {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton(t("Von Hand", "Manual"), Modifier.weight(1f), Glyph.Hand, onClick = onManual)
                    ActionButton(t("Screenshot", "Screenshot"), Modifier.weight(1f), Glyph.Camera, onClick = onScreenshot)
                }
                if (!feedback.isNullOrEmpty()) Text(feedback, color = SlesColors.TextSecondary)
            }
        }
        if (!live) item("web") { analysis() }
        if (drafts.isNotEmpty()) item("sum") {
            val acc = drafts.mapNotNull { teamAccuracy(it.history, TeamColor.BLUE) }
            Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("Drafts", drafts.size.toString(), Modifier.weight(1f))
                Stat(t("Genauigkeit", "accuracy").replaceFirstChar { it.uppercase() }, if (acc.isEmpty()) "–" else "${Math.round(acc.average())} %", Modifier.weight(1f))
                Stat(t("Vorn", "Ahead"), "${drafts.count { it.bluePercent > 50 }}/${drafts.size}", Modifier.weight(1f))
            }
        }
        items(drafts, key = { it.timeMs }) { d ->
            Section(Modifier.clickable(enabled = !live) { onOpen(d) }) {
                Hairline(Modifier.padding(bottom = 10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MapThumb(MapCatalog.mapForKey(d.mapKey), 34.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(com.slesdrafts.slengine.model.MapCatalog.shownName(d.mapKey, d.mapName), fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val acc = teamAccuracy(d.history, TeamColor.BLUE)
                        Text(
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag(lang)).format(Date(d.timeMs)) +
                                if (acc != null) "\n" + (if (en) L("accuracy") else "Genauigkeit") + " $acc %" else "",
                            color = SlesColors.TextSecondary, fontSize = 12.5.sp, lineHeight = 17.sp
                        )
                    }
                    Text("${d.bluePercent}%", color = if (d.bluePercent >= 50) SlesColors.Blue else SlesColors.Red, fontSize = 32.sp, letterSpacing = (-1.4).sp, fontWeight = FontWeight.Bold)
                    val delete = t("Löschen", "Delete")
                    Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClickLabel = delete, role = Role.Button) { onDelete(d.timeMs) }.semantics { contentDescription = delete }, contentAlignment = Alignment.Center) { GlyphIcon(Glyph.Trash, 17.dp, SlesColors.TextMuted) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val roomy = LocalConfiguration.current.screenWidthDp >= 600
                    val cell = if (roomy) Modifier.size(64.dp) else Modifier.weight(1f)
                    d.blue.forEach { BrawlerPortrait(it, cell, corner = 11.dp, borderColor = SlesColors.Blue) }
                    Spacer(if (roomy) Modifier.weight(1f) else Modifier.width(8.dp))
                    d.red.forEach { BrawlerPortrait(it, cell, corner = 11.dp, borderColor = SlesColors.Red) }
                }
            }
        }
    }
}

@Composable
fun MePage(
    state: OverlayHudState, onConnect: suspend (String) -> Result<ConnectedAccount>, onRefresh: suspend () -> Boolean, onDisconnect: () -> Unit,
    onUpdate: ((SlengineSettings) -> SlengineSettings) -> Unit, onFavorites: () -> Unit, onComfort: () -> Unit
) {
    val account = state.account
    val settings = state.settings
    Page {
        if (account == null) {
            item("title") { PageTitle(t("Dein Profil", "Your profile"), t("Mit deinem Spieler-Tag schlägt die Slengine auf Wunsch nur vor, was du wirklich spielst.", "With your player tag, Slengine can suggest only what you really play.")) }
            item("connect") { ConnectForm(onConnect) }
        } else {
            item("title") { ProfileHead(account, onRefresh) }
            item("stats") {
                Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Stat("Elo", account.rankedElo?.let(::grouped) ?: "–", Modifier.weight(1f))
                    Stat(t("Power 11", "Power 11"), account.ownedP11Keys.size.toString(), Modifier.weight(1f))
                    Stat(t("Trophäen", "Trophies"), grouped(account.trophies), Modifier.weight(1f))
                }
            }
        }
        item("filters") { PoolCard(state, onUpdate, onFavorites) }
        item("brawlers") {
            Section(gap = 0.dp) {
                BrawlerRow(t("Favoriten", "Favorites"), t("Für „Nur Favoriten“", "For “Only favorites”"), settings.favoriteBrawlerKeys, onFavorites)
                Hairline()
                BrawlerRow(t("Komfort-Brawler", "Comfort brawlers"), t("Zählen bei der Pick-Note milder", "Graded more gently"), state.comfortKeys.toList(), onComfort)
            }
        }
        if (account != null) item("off") { Text(t("Profil trennen", "Disconnect profile"), color = SlesColors.Red, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable(onClick = onDisconnect).padding(horizontal = 4.dp, vertical = 14.dp)) }
    }
}

@Composable
private fun ProfileHead(account: ConnectedAccount, onRefresh: suspend () -> Boolean) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val rank = RankedRank.of(account.rankedElo)
    val hours = ((System.currentTimeMillis() - account.loadedAtMs) / 3_600_000L).toInt()
    val state = when {
        loading -> t("Lädt …", "Loading …")
        failed -> t("Aktualisieren hat nicht geklappt", "Could not refresh")
        account.loadedAtMs == 0L -> null
        hours < 1 -> t("Gerade aktualisiert", "Just updated")
        hours < 48 -> t("Vor $hours Std. aktualisiert", "Updated $hours h ago")
        else -> t("Vor ${hours / 24} Tagen aktualisiert", "Updated ${hours / 24} days ago")
    }
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (rank != null) OfficialImage(rank.asset, 72.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(account.name, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(rank?.name(LocalEnglish.current), "#${account.tag}").joinToString(" · "), color = SlesColors.TextSecondary, fontSize = 15.sp)
            if (state != null) Text(state, color = if (failed) SlesColors.Red else SlesColors.TextMuted, fontSize = 13.sp)
        }
        SquareButton(Glyph.Reload, t("Aktualisieren", "Refresh"), size = 44.dp) {
            if (!loading) scope.launch {
                loading = true
                failed = !onRefresh()
                loading = false
            }
        }
    }
}

/** Only brawlers on which the player owns all of this are suggested. Each tile is on or off, the Buffies are counted. */
@Composable
internal fun MustHave(s: SlengineSettings, parts: Boolean, buffies: Boolean, onUpdate: ((SlengineSettings) -> SlengineSettings) -> Unit) {
    if (!parts && !buffies) return
    Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t("Muss haben", "Must have"), fontSize = 15.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (s.mustHave) Text(t("Egal", "Any"), color = SlesColors.TextSecondary, fontSize = 14.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button) { onUpdate { it.copy(needGadget = false, needStarPower = false, needHypercharge = false, minBuffies = 0) } }.padding(horizontal = 10.dp, vertical = 6.dp))
        }
        if (parts) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NeedTile("gadget", BuildPart.Kind.GADGET.label, s.needGadget) { v -> onUpdate { it.copy(needGadget = v) } }
            NeedTile("starpower", BuildPart.Kind.STAR_POWER.label, s.needStarPower) { v -> onUpdate { it.copy(needStarPower = v) } }
            NeedTile("hypercharge", BuildPart.Kind.HYPERCHARGE.label, s.needHypercharge) { v -> onUpdate { it.copy(needHypercharge = v) } }
        }
        if (buffies) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Buffies", color = SlesColors.TextSecondary, fontSize = 14.sp)
            Segmented(listOf("0+", "1+", "2+", t("Alle 3", "All 3")), s.minBuffies, Modifier.weight(1f), height = 40.dp) { n -> onUpdate { it.copy(minBuffies = n) } }
        }
    }
}

@Composable
private fun RowScope.NeedTile(picture: String, label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.weight(1f).fillMaxHeight().clip(shape).background(if (on) SlesColors.TextPrimary else SlesColors.SurfaceElevated)
            .toggleable(on, role = Role.Checkbox, onValueChange = onChange).padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        AsyncImage("https://slesdrafts.com/img/icons/$picture.png", null, Modifier.size(26.dp))
        Text(label, color = if (on) SlesColors.Background else SlesColors.TextPrimary, fontSize = 12.5.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** What Slengine may suggest for the player's own pick, with the brawlers that are left at once below it. */
@Composable
private fun PoolCard(state: OverlayHudState, onUpdate: ((SlengineSettings) -> SlengineSettings) -> Unit, onFavorites: () -> Unit) {
    val s = state.settings
    val account = state.account
    val ready = account?.readyKeys(s)
    val favs = s.favoriteBrawlerKeys.toSet()
    val pool = PickPool.of(s, ready, favs)
    Section(gap = 4.dp) {
        SectionTitle(t("Vorschläge für deinen Pick", "Suggestions for your pick"), Modifier.padding(bottom = 4.dp))
        if (ready != null) ToggleRow(t("Nur Power 11", "Only Power 11"), s.onlyPower11) { v -> onUpdate { it.copy(onlyPower11 = v) } }
        if (ready != null) MustHave(s, account.brawlerMissing.isNotEmpty(), account.brawlerBuffies.isNotEmpty(), onUpdate)
        ToggleRow(t("Nur Favoriten", "Only favorites"), s.onlyFavorites && favs.isNotEmpty()) { v ->
            onUpdate { it.copy(onlyFavorites = v) }
            // Nothing chosen yet: a switch that does nothing would only confuse.
            if (v && favs.isEmpty()) onFavorites()
        }
        Hairline()
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val text = when {
                pool == null -> t("Alle Brawler zur Wahl. Bei Mates und Gegnern zählen immer alle.", "All brawlers to choose from. Teammates and enemies always use all of them.")
                pool.keys.isEmpty() -> if (pool.favorites) t("Keiner deiner Favoriten passt zu diesen Filtern.", "None of your favorites fits these filters.") else t("Keiner deiner Brawler hat das alles.", "None of your brawlers has all of this.")
                pool.keys.size == 1 -> t("1 Brawler zur Wahl", "One brawler to choose from")
                else -> t("${pool.keys.size} Brawler zur Wahl", "${pool.keys.size} brawlers to choose from")
            }
            Text(text, color = if (pool?.keys?.isEmpty() == true) SlesColors.Red else SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f))
            val first = pool?.keys.orEmpty().sortedByDescending { state.account?.brawlerTrophies?.get(it) ?: 0 }.take(5)
            if (first.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) { first.forEach { BrawlerPortrait(it, size = 32.dp, corner = 10.dp, borderColor = SlesColors.Background, borderWidth = 2.dp) } }
        }
    }
}

private fun grouped(v: Int): String = NumberFormat.getIntegerInstance(Locale.forLanguageTag(SlesLang.current)).format(v)

@Composable
private fun BrawlerRow(title: String, sub: String, keys: List<String>, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 17.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 17.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) { keys.take(3).forEach { BrawlerPortrait(it, size = 32.dp, corner = 10.dp, borderColor = SlesColors.Background, borderWidth = 2.dp) } }
        if (keys.size > 3) Text("+${keys.size - 3}", color = SlesColors.TextSecondary, fontSize = 13.sp)
        GlyphIcon(Glyph.Down, 16.dp, SlesColors.TextSecondary, Modifier.rotate(-90f))
    }
}

@Composable
private fun ConnectForm(onConnect: suspend (String) -> Result<ConnectedAccount>) {
    var tag by rememberSaveable { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val failed = t("Verbindung fehlgeschlagen.", "Connection failed.")
    val noTag = t("In der Zwischenablage ist kein Tag.", "There is no tag in the clipboard.")
    val ready = AccountEloService.isTag(AccountEloService.cleanTag(tag))
    fun go(value: String) {
        if (loading) return
        scope.launch {
            loading = true
            error = null
            onConnect(value).onFailure { error = it.message ?: failed }
            loading = false
        }
    }
    Section(gap = 14.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchField(tag, "#2PP8Y9QR", Modifier.weight(1f), leading = Glyph.Person, code = true, onDone = { if (ready) go(tag) }) { tag = it.take(80); error = null }
            // A pasted tag is complete, so it connects at once.
            ActionButton(t("Einfügen", "Paste"), height = 46.dp, enabled = !loading) {
                val c = AccountEloService.cleanTag(clipboard.getText()?.text.orEmpty().take(200))
                if (AccountEloService.isTag(c)) { tag = "#$c"; go(c) } else error = noTag
            }
        }
        Text(error ?: t("Dein Tag steht in Brawl Stars im Profil unter deinem Namen. Im Spiel lässt er sich nicht kopieren, tipp ihn hier ein.", "Your tag is on your Brawl Stars profile, below your name. The game does not let you copy it, so type it in here."), color = if (error != null) SlesColors.Red else SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
        ActionButton(if (loading) t("Lädt …", "Loading …") else t("Verbinden", "Connect"), Modifier.fillMaxWidth(), primary = true, enabled = !loading && ready) { go(tag) }
        Hairline()
        Gain(Glyph.Check, t("Nur Vorschläge mit Power 11, wenn du willst", "Only Power 11 suggestions if you like"))
        Gain(Glyph.Person, t("Erkennt deinen Platz im Draft", "Finds your slot in the draft"))
        Gain(Glyph.Swords, t("Zeigt, wie viel Elo auf dem Spiel steht", "Shows how much Elo is at stake"))
    }
}

@Composable
private fun Gain(icon: Glyph, text: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    GlyphIcon(icon, 20.dp, SlesColors.TextSecondary)
    Text(text, fontSize = 14.sp, lineHeight = 18.sp)
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = SlesColors.TextSecondary, fontSize = 12.5.sp)
        Text(value, fontSize = if (LocalConfiguration.current.screenWidthDp < 360) 24.sp else 30.sp, letterSpacing = (-1.3).sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
fun SettingsPage(
    state: OverlayHudState, onUpdate: ((SlengineSettings) -> SlengineSettings) -> Unit, onOpenUrl: (String) -> Unit, onStart: () -> Unit,
    reminderAllowed: Boolean, onReminder: (Boolean) -> Unit,
    onProfile: () -> Unit, onOverlay: () -> Unit, onLanguage: () -> Unit
) {
    val settings = state.settings
    Page(gap = 0.dp) {
        item("title") { Box(Modifier.padding(bottom = 14.dp)) { PageTitle(t("Einstellungen", "Settings")) } }
        item("you") {
            Section(gap = 0.dp) {
                LinkRow(t("Profil und Favoriten", "Profile and favorites"), state.account?.name, onProfile)
                Hairline()
                LinkRow(t("Overlay", "Overlay"), t(settings.overlayStyle.labelDe, settings.overlayStyle.labelEn), onOverlay)
                Hairline()
                SwitchRow(t("Build anzeigen", "Show the build"), t("Gadget und Star Power neben dem Namen.", "Gadget and Star Power beside the name."), settings.showBuild) { v -> onUpdate { it.copy(showBuild = v) } }
                Hairline()
                LinkRow(t("Sprache", "Language"), SlesLang.all.firstOrNull { it.first == settings.language }?.second ?: "English", onLanguage)
                Hairline()
            }
        }
        item("live") { SectionTitle("Live", Modifier.padding(start = 4.dp, top = 30.dp, bottom = 4.dp)) }
        item("reminder") {
            val on = settings.liveReminder && reminderAllowed
            Section(gap = 0.dp) {
                Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onReminder).padding(vertical = 17.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        GroupTitle(t("An Live erinnern", "Remind me about Live"))
                        Text(
                            if (settings.liveReminder && !reminderAllowed) t("Erlaube dafür in Android „Über anderen Apps einblenden“ und „Nutzungsdatenzugriff“.", "For this, allow “Display over other apps” and “Usage access” in Android.")
                            else t("Hinweis über Brawl Stars, wenn Live aus ist. Slengine fragt nur Android, welche App offen ist.", "A notice over Brawl Stars when Live is off. Slengine only asks Android which app is open."),
                            color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp
                        )
                    }
                    Toggle(on)
                }
                Hairline()
            }
        }
        item("relay") { RelayCard() }
        item("app") { SectionTitle("App", Modifier.padding(start = 4.dp, top = 30.dp, bottom = 4.dp)) }
        item("about") {
            Section(gap = 0.dp) {
                Row(Modifier.fillMaxWidth().toggleable(settings.autoUpdate, role = Role.Switch, onValueChange = { v -> onUpdate { it.copy(autoUpdate = v) } }).padding(vertical = 17.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        GroupTitle(t("Automatisch aktualisieren", "Update automatically"))
                        Text(
                            if (android.os.Build.VERSION.SDK_INT >= 31) t("Im WLAN und nur, wenn du dein Handy gerade nicht benutzt.", "On Wi-Fi and only while you are not using your phone.")
                            else t("Lädt im WLAN vor. Zum Installieren tippst du einmal auf der Startseite.", "Downloads on Wi-Fi. To install, tap once on the start page."),
                            color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp
                        )
                    }
                    Toggle(settings.autoUpdate)
                }
                Hairline()
                ShareDrafts(settings.shareDrafts) { v -> onUpdate { it.copy(shareDrafts = v) } }
                Hairline()
                // The button for it is on the start page.
                val new = state.update != null && !state.isLiveActive
                LinkRow("Version ${SlesdraftsApp.versionName}", if (new) t("Neue Version da", "New version available") else "GitHub") { if (new) onStart() else onOpenUrl(AppUpdater.PAGE) }
                Hairline()
                LinkRow("slesdrafts.com", null) { onOpenUrl("https://slesdrafts.com") }
                Hairline()
            }
        }
        item("help") {
            var open by rememberSaveable { mutableStateOf(false) }
            val context = androidx.compose.ui.platform.LocalContext.current
            val phone = remember { PhoneFamily.of(android.os.Build.MANUFACTURER, android.os.Build.BRAND) }
            Section(gap = 0.dp) {
                Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 17.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        GroupTitle(t("Klappt nicht?", "Not working?"))
                    }
                    GlyphIcon(Glyph.Down, 18.dp, SlesColors.TextSecondary, Modifier.rotate(if (open) 180f else 0f))
                }
                if (open) {
                    HelpItem(t("Erlaubnis ist grau", "Permission is greyed out"), t("App-Info öffnen, oben rechts auf die drei Punkte tippen und eingeschränkte Einstellungen zulassen. Danach die Erlaubnis noch einmal einschalten.", "Open the app info, tap the three dots at the top right and allow restricted settings. Then turn the permission on again."))
                    HelpItem(t("Fenster verschwindet im Spiel", "Window disappears in the game"), t("Dein Handy beendet die App zum Stromsparen.", "Your phone stops the app to save power.") + " " + phone.let { t(it.de, it.en) })
                    HelpItem(t("Draft wird nicht erkannt", "Draft is not detected"), t("Beim Start den ganzen Bildschirm freigeben, nicht nur eine App. Das Fenster darf Picks kurz verdecken, aber nicht dauerhaft.", "Share the whole screen when starting, not a single app. The window may cover picks briefly, but not all the time."))
                    HelpItem(t("Es klappt immer noch nicht", "Still not working"), t("Live starten, einen Draft öffnen, dann hier den Fehlerbericht kopieren und schicken. Darin stehen nur Gerät und Messwerte, keine Bilder und keine Namen.", "Start Live, open a draft, then copy the error report here and send it. It only contains your device and measurements, no pictures and no names."))
                    var copied by remember { mutableStateOf(false) }
                    Text(if (copied) t("Kopiert", "Copied") else t("Fehlerbericht kopieren", "Copy error report"), fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().clickable {
                        val clip = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clip.setPrimaryClip(android.content.ClipData.newPlainText("Slengine", com.slesdrafts.slengine.service.LiveReport.text(state)))
                        copied = true
                    }.padding(vertical = 12.dp))
                    Hairline()
                    Text(t("App-Info öffnen", "Open app info"), fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().clickable {
                        runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }.padding(vertical = 12.dp))
                }
                Hairline()
            }
        }
        item("legal") {
            Text(
                t(
                    "Inoffizielles Fan-Projekt, nicht von Supercell unterstützt oder freigegeben. Die App kommt nicht aus dem Play Store: Du installierst und nutzt sie auf eigene Gefahr. Bildschirmbilder werden nur auf deinem Handy gelesen und nicht hochgeladen.",
                    "Unofficial fan content, not endorsed or approved by Supercell. This app does not come from the Play Store: you install and use it at your own risk. Screen images are read on your phone only and never uploaded."
                ), color = SlesColors.TextSecondary, fontSize = 12.5.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 22.dp)
            )
            Column(Modifier.padding(start = 4.dp, top = 16.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GroupTitle(t("Nutzungsbedingungen", "Terms of use"))
                TermsOfUse()
            }
        }
    }
}

/** The analysis on slesdrafts.com. Nothing leaves the phone before the first tap on the button. */
@Composable
internal fun WebAnalysis(connected: Boolean, onConnect: () -> Unit, onUrl: (String) -> Unit) {
    val web = com.slesdrafts.slengine.engine.SlengineSessionStore.webDrafts ?: return
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(web.on) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val failed = t("Hat nicht geklappt. Versuch es gleich nochmal.", "That did not work. Try again in a moment.")
    val gone = t("Gelöscht", "Deleted")
    Section {
        Text(t("Draft-Analyse", "Draft analysis"), fontSize = 21.sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.Bold)
        Text(
            when {
                !connected -> t("Verbinde dein Profil, dann siehst du auf slesdrafts.com, welcher Pick dich Chance kostet.", "Connect your profile to see on slesdrafts.com which pick costs you chance.")
                on -> t("Neue Drafts, die Slengine live mitliest, kommen von selbst dazu.", "New drafts Slengine reads live are added by themselves.")
                else -> t("Sieh auf slesdrafts.com, welcher Pick dich Chance kostet. Die Drafts, die Slengine live mitliest, werden dafür auf unserem Server gespeichert.", "See on slesdrafts.com which pick costs you chance. For this, the drafts Slengine reads live are stored on our server.")
            },
            color = SlesColors.TextSecondary, fontSize = 14.sp, lineHeight = 20.sp
        )
        if (!connected) ActionButton(t("Verbinden", "Connect"), Modifier.fillMaxWidth(), onClick = onConnect)
        else ActionButton(t("Analyse ansehen", "See analysis"), Modifier.fillMaxWidth(), primary = true, enabled = !busy) {
            busy = true
            scope.launch {
                val url = web.open()
                note = if (url == null) failed else null
                on = web.on
                busy = false
                url?.let(onUrl)
            }
        }
        if (on || note != null) Text(
            note ?: t("Analyse ausschalten und Drafts löschen", "Turn analysis off and delete drafts"),
            color = SlesColors.TextSecondary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.fillMaxWidth().clickable(enabled = on && !busy, role = Role.Button) {
                busy = true
                scope.launch {
                    note = if (web.off()) gone else failed
                    on = web.on
                    busy = false
                }
            }.padding(vertical = 6.dp)
        )
    }
}

/** Off until the player wants it. What was shared can be deleted here, also after switching it off. */
@Composable
private fun ShareDrafts(on: Boolean, onChange: (Boolean) -> Unit) {
    val store = com.slesdrafts.slengine.engine.SlengineSessionStore
    val scope = rememberCoroutineScope()
    var count by remember { mutableStateOf(store.sharedDrafts) }
    var text by remember { mutableStateOf<String?>(null) }
    SwitchRow(
        t("Slengine verbessern", "Help improve Slengine"),
        t("Teilt deine fertigen Drafts: Map, Bans, Picks, Rang und Ergebnis. Ohne deinen Namen, deinen Tag oder Bilder.", "Shares your finished drafts: map, bans, picks, rank and result. Without your name, your tag or pictures."),
        on, onChange = onChange
    )
    if (count > 0 || text != null) {
        val done = t("Gelöscht", "Deleted")
        val failed = t("Hat nicht geklappt. Versuch es gleich nochmal.", "That did not work. Try again in a moment.")
        Text(
            text ?: t("Geteilte Drafts löschen", "Delete shared drafts"), color = SlesColors.TextSecondary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.fillMaxWidth().clickable(enabled = count > 0, role = Role.Button) {
                scope.launch { if (store.deleteSharedDrafts()) { count = 0; text = done } else text = failed }
            }.padding(bottom = 17.dp)
        )
    }
}

@Composable
private fun GroupTitle(text: String) = Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold)

@Composable
private fun HelpItem(title: String, text: String) = Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    Text(text, color = SlesColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
}

@Composable
private fun LinkRow(title: String, value: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f)) { GroupTitle(title) }
        if (value != null) Text(value, color = SlesColors.TextSecondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
        GlyphIcon(Glyph.Down, 14.dp, SlesColors.TextMuted, Modifier.rotate(-90f))
    }
}

@Composable
fun LanguageSheet(settings: SlengineSettings, onUpdate: ((SlengineSettings) -> SlengineSettings) -> Unit, onDismiss: () -> Unit) =
    Sheet(t("Sprache", "Language"), onDismiss) {
        LazyColumn(Modifier.fillMaxWidth()) {
            items(SlesLang.all) { (code, name) ->
                val on = settings.language == code
                Row(Modifier.fillMaxWidth().clickable { onUpdate { it.withLanguage(code) }; onDismiss() }.heightIn(min = 50.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), fontSize = 16.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium)
                    if (on) GlyphIcon(Glyph.Check, 18.dp)
                }
                Hairline()
            }
        }
    }
