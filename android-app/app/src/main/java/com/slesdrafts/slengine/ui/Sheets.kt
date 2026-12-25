package com.slesdrafts.slengine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.BrawlerInfo
import com.slesdrafts.slengine.model.BrawlerRole
import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.L
import com.slesdrafts.slengine.model.MapCatalog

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

/** Multi-select used for favourites and comfort brawlers. */
@Composable
fun ChooseBrawlersSheet(
    title: String, selected: Set<String>, p11: Set<String>, onToggle: (String) -> Unit, onAllP11: (() -> Unit)?, onClear: (() -> Unit)?, onDismiss: () -> Unit,
    /** The brawlers with the most trophies on the account, empty without one. */
    mostPlayed: Set<String> = emptySet(), onMostPlayed: () -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    Sheet("$title · ${selected.size}", onDismiss) {
        SearchField(query, t("Brawler suchen", "Search brawler"), Modifier.fillMaxWidth()) { query = it }
        if (onClear != null) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (mostPlayed.isNotEmpty()) Pill(t("Meine Top ${mostPlayed.size} nach Trophäen", "My top ${mostPlayed.size} by trophies"), selected == mostPlayed, onClick = onMostPlayed)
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
                    Box {
                        BrawlerPortrait(b.key, corner = 14.dp, borderColor = if (on) SlesColors.TextPrimary else SlesColors.Hairline, borderWidth = if (on) 2.5.dp else 1.dp)
                        if (b.key in p11) Text(
                            "P11", fontSize = 9.5.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.BottomStart).padding(5.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xE6000000)).padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                    Text(b.displayName, color = if (on) SlesColors.TextPrimary else SlesColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
