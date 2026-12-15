package com.slesdrafts.slengine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.ConnectedAccount
import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.SlengineStyle
import kotlinx.coroutines.launch

@Composable
fun BrawlerPortrait(
    brawlerKey: String,
    sizeDp: Int = 52,
    cornerDp: Int = 12,
    borderColor: Color = SlesColors.Hairline,
    modifier: Modifier = Modifier
) {
    val url = remember(brawlerKey) { BrawlerCatalog.portraitUrl(brawlerKey) }
    val initials = remember(brawlerKey) { BrawlerCatalog.displayName(brawlerKey).take(2).uppercase() }
    Box(
        modifier = modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape(cornerDp.dp))
            .background(SlesColors.SurfaceElevated)
            .border(1.dp, borderColor, RoundedCornerShape(cornerDp.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text(initials, color = SlesColors.TextMuted, fontSize = (sizeDp * 0.3f).sp, fontWeight = FontWeight.Bold)
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = brawlerKey,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(sizeDp.dp)
            )
        }
    }
}

@Composable
fun MapPickerDialog(
    selectedMapKey: String?,
    onSelect: (DraftMapInfo) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val maps = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) MapCatalog.maps
        else MapCatalog.maps.filter {
            it.name.lowercase().contains(q) || it.modeDisplayName.lowercase().contains(q)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = SlesColors.Surface,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SlesColors.Hairline, RoundedCornerShape(18.dp))
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("Map wählen", color = SlesColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Map oder Modus suchen…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(maps, key = { it.key }) { m ->
                        val isSel = m.key == selectedMapKey
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSel) SlesColors.Blue.copy(alpha = 0.16f) else SlesColors.SurfaceElevated)
                                .clickable { onSelect(m) }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp, 42.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(Color(m.accentHex).copy(alpha = 0.25f))
                            ) {
                                m.imageUrl?.let { url ->
                                    AsyncImage(
                                        model = url,
                                        contentDescription = m.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(34.dp, 42.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(m.name, color = SlesColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text(m.modeDisplayName, color = Color(m.accentHex), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text("Schließen")
                }
            }
        }
    }
}

@Composable
fun BrawlerPickerDialog(
    title: String,
    excludedKeys: Set<String>,
    allowClear: Boolean,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val brawlers = remember(query, excludedKeys) {
        val q = query.trim().lowercase()
        BrawlerCatalog.sortedAlphabetically.filter {
            it.key !in excludedKeys && (q.isEmpty() || it.displayName.lowercase().contains(q))
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = SlesColors.Surface,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SlesColors.Hairline, RoundedCornerShape(18.dp))
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(title, color = SlesColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (allowClear) {
                        TextButton(onClick = { onSelect(null) }) {
                            Text("Leeren", color = SlesColors.Red)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Brawler suchen…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    items(brawlers, key = { it.key }) { info ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(SlesColors.SurfaceElevated)
                                .clickable { onSelect(info.key) }
                                .padding(8.dp)
                        ) {
                            BrawlerPortrait(info.key, sizeDp = 52, cornerDp = 12)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                info.displayName,
                                color = SlesColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text("Abbrechen")
                }
            }
        }
    }
}

@Composable
fun AccountConnectDialog(
    account: ConnectedAccount?,
    onConnect: suspend (String) -> Result<ConnectedAccount>,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit
) {
    var tagInput by remember { mutableStateOf(account?.tag ?: "") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = SlesColors.Surface,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SlesColors.Hairline, RoundedCornerShape(18.dp))
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Brawl Stars Account", color = SlesColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Verbinde deinen #Tag für automatische P11-Filterung, eigene Pick-Erkennung (DU) & Ranked ELO-Schätzung.",
                    color = SlesColors.TextSecondary,
                    fontSize = 12.sp
                )

                if (account != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SlesColors.SurfaceElevated)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("${account.name}  (#${account.tag})", color = SlesColors.Green, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            "Power 11: ${account.ownedP11Keys.size} · ELO: ${account.rankedElo ?: "Auto"}",
                            color = SlesColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                }

                OutlinedTextField(
                    value = tagInput,
                    onValueChange = { tagInput = it; errorMsg = null },
                    label = { Text("Spieler-Tag (z. B. #2PP8Y9QR)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (errorMsg != null) {
                    Text(errorMsg!!, color = SlesColors.Red, fontSize = 12.sp)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (account != null) {
                        OutlinedButton(onClick = { onDisconnect(); onDismiss() }, modifier = Modifier.weight(1f)) {
                            Text("Trennen", color = SlesColors.Red)
                        }
                    }
                    Button(
                        enabled = !isLoading && tagInput.trim().length >= 3,
                        onClick = {
                            scope.launch {
                                isLoading = true
                                errorMsg = null
                                val res = onConnect(tagInput)
                                isLoading = false
                                res.onSuccess { onDismiss() }
                                    .onFailure { errorMsg = it.message ?: "Verbindung fehlgeschlagen." }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = SlesColors.Green),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isLoading) "Lade…" else "Verbinden", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text("Schließen")
                }
            }
        }
    }
}

@Composable
fun SettingsDialog(
    settings: SlengineSettings,
    ownedP11Keys: Set<String>,
    onUpdate: ((SlengineSettings) -> SlengineSettings) -> Unit,
    onDismiss: () -> Unit
) {
    var showFavPicker by remember { mutableStateOf(false) }

    if (showFavPicker) {
        FavoriteBrawlersDialog(
            selectedKeys = settings.favoriteBrawlerKeys,
            ownedP11Keys = ownedP11Keys,
            onSave = { keys ->
                onUpdate { it.copy(favoriteBrawlerKeys = keys) }
                showFavPicker = false
            },
            onDismiss = { showFavPicker = false }
        )
        return
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = SlesColors.Surface,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SlesColors.Hairline, RoundedCornerShape(18.dp))
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Slengine Einstellungen", color = SlesColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)

                Text("Draft-Stil", color = SlesColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    for (st in SlengineStyle.entries) {
                        val active = settings.style == st
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) SlesColors.Blue else SlesColors.SurfaceElevated)
                                .clickable { onUpdate { it.copy(style = st) } }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                st.labelDe,
                                color = if (active) Color.Black else SlesColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                SettingSwitchRow("Nur Power 11 (Account)", settings.onlyPower11) { checked ->
                    onUpdate { it.copy(onlyPower11 = checked) }
                }
                SettingSwitchRow("Nur Favoriten (bei deinem Pick)", settings.onlyFavorites) { checked ->
                    onUpdate { it.copy(onlyFavorites = checked) }
                }
                SettingSwitchRow("Kompaktes Overlay", settings.compactOverlay) { checked ->
                    onUpdate { it.copy(compactOverlay = checked) }
                }

                OutlinedButton(
                    onClick = { showFavPicker = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("★ Favoriten-Brawler wählen (${settings.favoriteBrawlerKeys.size})", color = SlesColors.Yellow)
                }

                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text("Fertig", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(label, color = SlesColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun FavoriteBrawlersDialog(
    selectedKeys: List<String>,
    ownedP11Keys: Set<String>,
    onSave: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var current by remember { mutableStateOf(selectedKeys.map { BrawlerCatalog.canonicalKey(it) }.toSet()) }
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, current) {
        val q = query.trim().lowercase()
        BrawlerCatalog.sortedAlphabetically
            .filter { q.isEmpty() || it.displayName.lowercase().contains(q) }
            .sortedByDescending { it.key in current }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = SlesColors.Surface,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SlesColors.Hairline, RoundedCornerShape(18.dp))
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Favoriten (${current.size})", color = SlesColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (ownedP11Keys.isNotEmpty()) {
                        OutlinedButton(onClick = { current = ownedP11Keys }) {
                            Text("Alle P11 (${ownedP11Keys.size})", color = SlesColors.Green, fontSize = 11.sp)
                        }
                    }
                    if (current.isNotEmpty()) {
                        OutlinedButton(onClick = { current = emptySet() }) {
                            Text("Leeren", color = SlesColors.Red, fontSize = 11.sp)
                        }
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Brawler suchen…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.heightIn(max = 330.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.key }) { info ->
                        val isSel = info.key in current
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSel) SlesColors.Yellow.copy(alpha = 0.16f) else SlesColors.SurfaceElevated)
                                .border(1.dp, if (isSel) SlesColors.Yellow else SlesColors.Hairline, RoundedCornerShape(12.dp))
                                .clickable {
                                    current = if (isSel) current - info.key else current + info.key
                                }
                                .padding(7.dp)
                        ) {
                            Box {
                                BrawlerPortrait(info.key, sizeDp = 50, cornerDp = 11, borderColor = if (isSel) SlesColors.Yellow else SlesColors.Hairline)
                                if (isSel) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(SlesColors.Yellow),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("★", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Black)
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                info.displayName,
                                color = if (isSel) SlesColors.Yellow else SlesColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onDismiss) { Text("Abbrechen") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        onClick = { onSave(current.sorted()) },
                        colors = ButtonDefaults.buttonColors(containerColor = SlesColors.Yellow)
                    ) {
                        Text("Speichern", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
