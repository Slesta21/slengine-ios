package com.slesdrafts.slengine.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.slesdrafts.slengine.model.L
import com.slesdrafts.slengine.model.SlesLang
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.slesdrafts.slengine.engine.SavedDraft
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.BrawlerInfo
import com.slesdrafts.slengine.model.BrawlerRole
import com.slesdrafts.slengine.model.ConnectedAccount
import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.RankedRank
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.SlengineStyle
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.model.teamAccuracy
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MapThumb(map: DraftMapInfo?, width: Dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(width * 0.2f)
    Box(modifier.size(width, width * 1.25f).clip(shape).background(SlesColors.SurfaceElevated).border(1.dp, SlesColors.Hairline, shape), contentAlignment = Alignment.Center) {
        map?.let { OfficialImage("mode-${it.modeKey}", width * 0.5f) }
        map?.imageUrl?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

@Composable
fun MapSheet(selectedKey: String?, onSelect: (DraftMapInfo) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val maps = remember(query) {
        val q = query.trim().lowercase()
        MapCatalog.maps.filter { it.name.lowercase().contains(q) || it.modeDisplayName.lowercase().contains(q) }
    }
    Sheet(t("Map wählen", "Choose map"), onDismiss) {
        SearchField(query, t("Map oder Modus suchen", "Search map or mode"), Modifier.fillMaxWidth()) { query = it }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items(maps, key = { it.key }) { m ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (m.key == selectedKey) SlesColors.SurfaceElevated else Color.Transparent)
                        .clickable { onSelect(m) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MapThumb(m, 36.dp)
                    Column(Modifier.weight(1f)) {
                        Text(m.name, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text(m.modeDisplayName, color = SlesColors.TextMuted, fontSize = 12.sp)
                    }
                    if (m.key == selectedKey) GlyphIcon(Glyph.Check, 18.dp)
                }
            }
        }
        if (maps.isEmpty()) Text(t("Keine Map gefunden.", "No map found."), color = SlesColors.TextMuted)
    }
}

fun roleAsset(r: BrawlerRole) = when (r) {
    BrawlerRole.TANK -> "rolle-tank"
    BrawlerRole.SNIPER -> "rolle-marksman"
    BrawlerRole.THROWER -> "rolle-thrower"
    BrawlerRole.SUPPORT -> "rolle-support"
    BrawlerRole.CONTROL -> "rolle-controller"
    BrawlerRole.ANTI_TANK -> "rolle-damage"
    BrawlerRole.ASSASSIN -> "rolle-assassin"
}

@Composable
fun BrawlerSheet(
    title: String, used: Set<String>, comfort: Set<String>, isMine: Boolean?, canClear: Boolean,
    onToggleMine: () -> Unit, onSelect: (String?) -> Unit, onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var role by remember { mutableStateOf<BrawlerRole?>(null) }
    val list = remember(query, role) { filterBrawlers(query, role) }
    Sheet(title, onDismiss, trailing = { if (canClear) SquareButton(Glyph.Trash, t("Leeren", "Clear"), size = 36.dp) { onSelect(null) } }) {
        if (isMine != null) ToggleRow(t("Das bin ich", "This is me"), isMine) { onToggleMine() }
        SearchField(query, t("Brawler suchen", "Search brawler"), Modifier.fillMaxWidth()) { query = it }
        RoleFilter(role) { role = it }
        LazyVerticalGrid(
            GridCells.Fixed(5), Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(list, key = { it.key }) { b -> BrawlerCell(b, b.key in used, b.key in comfort) { onSelect(b.key) } }
        }
    }
}

fun filterBrawlers(query: String, role: BrawlerRole?): List<BrawlerInfo> {
    val q = query.trim().lowercase()
    return BrawlerCatalog.sortedAlphabetically.filter { (role == null || it.role == role) && it.displayName.lowercase().contains(q) }
}

@Composable
fun RoleFilter(role: BrawlerRole?, onChange: (BrawlerRole?) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Pill(t("Alle", "All"), role == null) { onChange(null) }
        for (r in BrawlerRole.entries) {
            Pill(if (LocalEnglish.current) L(r.enName) else r.displayNameDe, role == r, icon = { OfficialImage(roleAsset(r), 18.dp) }) { onChange(if (role == r) null else r) }
        }
    }
}

private val BrawlerRole.enName: String get() = when (this) {
    BrawlerRole.ANTI_TANK -> "Anti-tank"
    BrawlerRole.ASSASSIN -> "Assassin"
    else -> rawValue
}

@Composable
fun BrawlerCell(b: BrawlerInfo, used: Boolean, comfort: Boolean, modifier: Modifier = Modifier, sub: String? = null, onClick: () -> Unit) {
    Column(modifier.clickable(enabled = !used, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box {
            BrawlerPortrait(b.key, dim = used, corner = 14.dp)
            if (comfort) GlyphIcon(Glyph.Heart, 14.dp, SlesColors.Comfort, Modifier.align(Alignment.TopEnd).padding(3.dp))
        }
        Text(b.displayName, color = if (used) SlesColors.TextMuted else SlesColors.TextPrimary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (sub != null) Text(sub, color = SlesColors.TextMuted, fontSize = 10.5.sp)
    }
}

@Composable
fun AccountSheet(account: ConnectedAccount?, onConnect: suspend (String) -> Result<ConnectedAccount>, onDisconnect: () -> Unit, onDismiss: () -> Unit) {
    var tag by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val failed = t("Verbindung fehlgeschlagen.", "Connection failed.")
    Sheet("Account", onDismiss) {
        if (account != null) {
            AccountLine(account)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("Power 11", account.ownedP11Keys.size.toString(), Modifier.weight(1f))
                Stat("Elo", account.rankedElo?.toString() ?: "–", Modifier.weight(1f))
                Stat(t("Trophäen", "Trophies"), account.trophies.toString(), Modifier.weight(1f))
            }
            ActionButton(t("Trennen", "Disconnect"), Modifier.fillMaxWidth()) { onDisconnect(); onDismiss() }
        } else {
            Text(
                t("Mit deinem Tag kennt die Slengine deine Power 11, deinen Platz im Draft und dein Elo.", "With your tag, Slengine knows your Power 11, your draft slot and your Elo."),
                color = SlesColors.TextSecondary, lineHeight = 20.sp
            )
            SearchField(tag, "#2PP8Y9QR", Modifier.fillMaxWidth(), leading = Glyph.Person) { tag = it; error = null }
            error?.let { Text(it, color = SlesColors.Red, fontSize = 13.sp) }
            ActionButton(if (loading) t("Lädt …", "Loading …") else t("Verbinden", "Connect"), Modifier.fillMaxWidth(), primary = true, enabled = !loading && tag.trim().length >= 3) {
                scope.launch {
                    loading = true
                    onConnect(tag).onSuccess { onDismiss() }.onFailure { error = it.message ?: failed }
                    loading = false
                }
            }
        }
    }
}

@Composable
fun AccountLine(account: ConnectedAccount, modifier: Modifier = Modifier) {
    val rank = RankedRank.of(account.rankedElo)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (rank != null) OfficialImage(rank.asset, 38.dp)
        Column(Modifier.weight(1f)) {
            Text(account.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(rank?.name(LocalEnglish.current) ?: "#${account.tag}", color = SlesColors.TextSecondary, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(13.dp)).background(SlesColors.SurfaceElevated).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = SlesColors.TextMuted, fontSize = 12.sp)
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
fun SettingsSheet(
    settings: SlengineSettings, account: ConnectedAccount?, comfort: Set<String>,
    onUpdate: ((SlengineSettings) -> SlengineSettings) -> Unit, onOpenFavorites: () -> Unit, onOpenComfort: () -> Unit, onDismiss: () -> Unit
) {
    val en = settings.english
    Sheet(t("Einstellungen", "Settings"), onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Group(t("Sprache", "Language")) {
                SlesLang.all.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { (code, name) -> Pill(name, settings.language == code, Modifier.weight(1f)) { onUpdate { it.withLanguage(code) } } }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Group(t("Spieldaten", "Game data")) {
                Segmented(listOf("Ranked + Pro", "Pro"), if (settings.model == "pro") 1 else 0, Modifier.fillMaxWidth()) { i -> onUpdate { it.copy(model = if (i == 1) "pro" else "kombi") } }
            }
            Group(t("Stil", "Style")) {
                SlengineStyle.entries.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { s -> Pill(if (en) L(s.labelEn) else s.labelDe, settings.style == s, Modifier.weight(1f)) { onUpdate { it.copy(style = s) } } }
                    }
                }
            }
            Group(t("Vorschläge", "Suggestions")) {
                if (account != null) ToggleRow(t("Nur Power 11", "Only Power 11"), settings.onlyPower11) { v -> onUpdate { it.copy(onlyPower11 = v) } }
                ToggleRow(t("Nur Favoriten bei meinem Pick", "Only favorites on my pick"), settings.onlyFavorites) { v -> onUpdate { it.copy(onlyFavorites = v) } }
                ActionButton(t("Favoriten", "Favorites") + " · ${settings.favoriteBrawlerKeys.size}", Modifier.fillMaxWidth(), Glyph.Check, onClick = onOpenFavorites)
                ActionButton(t("Komfort-Brawler", "Comfort brawlers") + " · ${comfort.size}", Modifier.fillMaxWidth(), Glyph.Heart, onClick = onOpenComfort)
            }
            Group(t("Team-Ränge", "Team ranks")) {
                RankRow(t("Blau", "Blue"), SlesColors.Blue, settings.rankBlue) { v -> onUpdate { it.copy(rankBlue = v) } }
                RankRow(t("Rot", "Red"), SlesColors.Red, settings.rankRed) { v -> onUpdate { it.copy(rankRed = v) } }
            }
            Group(t("Was zählt", "What counts")) {
                val names = if (en) listOf("Map strength", "Counters", "Synergies", "Pick order", "Bans", "Last-pick risk").map { L(it) }
                else listOf("Map-Stärke", "Counter", "Synergien", "Pick-Reihenfolge", "Bans", "Last-Pick-Risiko")
                names.forEachIndexed { i, n ->
                    ToggleRow(n, settings.factors[i] == '1') { v -> onUpdate { it.copy(factors = it.factors.replaceRange(i, i + 1, if (v) "1" else "0")) } }
                }
            }
            Group("Overlay") {
                ToggleRow(t("Kompaktes Overlay", "Compact overlay"), settings.compactOverlay) { v -> onUpdate { it.copy(compactOverlay = v) } }
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Caps(title)
        content()
    }
}

/** 0 = any, 1..7 = Bronze, Silver, Gold, Diamond, Mythic, Legendary, Pro (server field `ra` / `rb`). */
@Composable
private fun RankRow(label: String, color: Color, value: Int, onChange: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val assets = listOf(null, "bronze", "silver", "gold", "diamond", "mythic", "legendary", "pro")
            assets.forEachIndexed { i, a ->
                val shape = RoundedCornerShape(10.dp)
                Box(
                    Modifier.weight(1f).size(38.dp).clip(shape).background(if (i == value) Color(0xFF2A2A2A) else SlesColors.SurfaceElevated)
                        .border(1.dp, if (i == value) SlesColors.TextPrimary else SlesColors.Hairline, shape).clickable { onChange(i) },
                    contentAlignment = Alignment.Center
                ) {
                    if (a == null) t("Egal", "Any").let { any -> Text(if (any.length > 4) "–" else any, Modifier.semantics { contentDescription = any }, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, maxLines = 1) } else OfficialImage(a, 25.dp)
                }
            }
        }
    }
}

/** Multi-select used for favourites and comfort brawlers. */
@Composable
fun ChooseBrawlersSheet(title: String, selected: Set<String>, p11: Set<String>, onToggle: (String) -> Unit, onAllP11: (() -> Unit)?, onClear: (() -> Unit)?, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    Sheet("$title · ${selected.size}", onDismiss) {
        SearchField(query, t("Brawler suchen", "Search brawler"), Modifier.fillMaxWidth()) { query = it }
        if (onClear != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (p11.isNotEmpty() && onAllP11 != null) Pill(t("Alle Power 11 (${p11.size})", "All Power 11 (${p11.size})"), false, onClick = onAllP11)
            if (selected.isNotEmpty()) Pill(t("Leeren", "Clear"), false, onClick = onClear)
        }
        LazyVerticalGrid(
            GridCells.Fixed(5), Modifier.fillMaxWidth().weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(filterBrawlers(query, null), key = { it.key }) { b ->
                val on = b.key in selected
                Column(Modifier.clickable { onToggle(b.key) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BrawlerPortrait(b.key, corner = 14.dp, borderColor = if (on) SlesColors.TextPrimary else SlesColors.Hairline, borderWidth = if (on) 2.5.dp else 1.dp)
                    Text(b.displayName, color = if (on) SlesColors.TextPrimary else SlesColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun HistorySheet(drafts: List<SavedDraft>, onOpen: (SavedDraft) -> Unit, onDelete: (Long) -> Unit, onDismiss: () -> Unit) {
    val en = LocalEnglish.current
    Sheet(t("Letzte Drafts", "Recent drafts"), onDismiss) {
        if (drafts.isEmpty()) Text(t("Fertige Drafts landen hier.", "Finished drafts are saved here."), color = SlesColors.TextSecondary)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items(drafts, key = { it.timeMs }) { d ->
                Column(Modifier.fillMaxWidth().clickable { onOpen(d) }.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MapThumb(MapCatalog.mapForKey(d.mapKey), 32.dp)
                        Column(Modifier.weight(1f)) {
                            Text(d.mapName, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val acc = teamAccuracy(d.history, TeamColor.BLUE)
                            Text(
                                SimpleDateFormat(if (en) "d MMM, HH:mm" else "d. MMM, HH:mm", if (en) Locale.ENGLISH else Locale.GERMAN).format(Date(d.timeMs)) +
                                    if (acc != null) " · " + (if (en) L("accuracy") else "Genauigkeit") + " $acc %" else "",
                                color = SlesColors.TextMuted, fontSize = 12.sp
                            )
                        }
                        Text("${d.bluePercent}%", color = if (d.bluePercent >= 50) SlesColors.Blue else SlesColors.Red, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                        SquareButton(Glyph.Trash, t("Löschen", "Delete"), size = 34.dp, tint = SlesColors.TextMuted) { onDelete(d.timeMs) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        d.blue.forEach { BrawlerPortrait(it, size = 38.dp, corner = 10.dp, borderColor = SlesColors.Blue) }
                        Text("vs", color = SlesColors.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))
                        d.red.forEach { BrawlerPortrait(it, size = 38.dp, corner = 10.dp, borderColor = SlesColors.Red) }
                    }
                }
                Hairline()
            }
        }
    }
}
