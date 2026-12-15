package com.slesdrafts.slengine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.slesdrafts.slengine.engine.SlengineSessionStore
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.SlengineEvaluation
import com.slesdrafts.slengine.model.TeamColor
import java.util.Locale

private sealed class PickerTarget {
    data class PickSlot(val team: TeamColor, val index: Int) : PickerTarget()
    data class BanSlot(val index: Int) : PickerTarget()
}

@Composable
fun MainScreen(
    hasOverlayPermission: Boolean,
    screenshotFeedback: String?,
    onRequestOverlayPermission: () -> Unit,
    onStartLiveOverlay: () -> Unit,
    onStopLiveOverlay: () -> Unit,
    onPickScreenshot: () -> Unit
) {
    val state by SlengineSessionStore.state.collectAsState()
    var showMapPicker by remember { mutableStateOf(false) }
    var showAccountSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var pickerTarget by remember { mutableStateOf<PickerTarget?>(null) }

    val snap = state.snapshot
    val eval = state.evaluation

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SlesColors.Background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1) Top Brand + Map Selector + Account & Settings buttons
        HeaderRow(
            state = state,
            onOpenMaps = { showMapPicker = true },
            onOpenAccount = { showAccountSheet = true },
            onOpenSettings = { showSettingsSheet = true }
        )

        // 2) Live-Overlay & Screenshot Control Card
        LiveControlCard(
            state = state,
            hasOverlayPermission = hasOverlayPermission,
            screenshotFeedback = screenshotFeedback,
            onRequestOverlayPermission = onRequestOverlayPermission,
            onStartLive = onStartLiveOverlay,
            onStopLive = onStopLiveOverlay,
            onPickScreenshot = onPickScreenshot,
            onResetDraft = { SlengineSessionStore.resetDraft() }
        )

        // 2b) PC Wi-Fi mirror (IP stays masked, like iOS)
        RelayCard()

        // 3) Win Chance Bar (Blue % vs Red %)
        if (eval != null) {
            WinChanceCard(eval = eval, state = state)
        }

        // 4) Slesdrafts Draft Board (Blue Row + Red Row + Bans + Chess Grades + DU)
        if (snap != null) {
            DraftBoardCard(
                snapshot = snap,
                history = state.pickHistory,
                onTapPickSlot = { team, idx -> pickerTarget = PickerTarget.PickSlot(team, idx) },
                onTapBanSlot = { idx -> pickerTarget = PickerTarget.BanSlot(idx) },
                onToggleFirstPick = { SlengineSessionStore.toggleFirstPick() },
                onToggleMySlot = { slot -> SlengineSessionStore.toggleManualMyBlueSlot(slot) }
            )
        }

        // 5) Hero Recommendation (with Duo Picks!) + Alternatives + Bo3 ELO Card
        if (eval != null && snap != null) {
            RecommendationPanel(
                snapshot = snap,
                eval = eval,
                state = state,
                onApplyPick = { key, partner ->
                    applyRecommendedPick(snap, key, partner)
                }
            )
        }

        Spacer(Modifier.height(20.dp))
    }

    if (showMapPicker) {
        MapPickerDialog(
            selectedMapKey = snap?.mapKey,
            onSelect = { m ->
                SlengineSessionStore.selectMap(m)
                showMapPicker = false
            },
            onDismiss = { showMapPicker = false }
        )
    }

    if (showAccountSheet) {
        AccountConnectDialog(
            account = state.account,
            onConnect = { tag -> SlengineSessionStore.connectAccount(tag) },
            onDisconnect = { SlengineSessionStore.disconnectAccount() },
            onDismiss = { showAccountSheet = false }
        )
    }

    if (showSettingsSheet) {
        SettingsDialog(
            settings = state.settings,
            ownedP11Keys = state.account?.ownedP11Keys ?: emptySet(),
            onUpdate = { SlengineSessionStore.updateSettings(it) },
            onDismiss = { showSettingsSheet = false }
        )
    }

    pickerTarget?.let { target ->
        if (snap != null) {
            val used = (snap.bluePicks + snap.redPicks + snap.bans).map { BrawlerCatalog.canonicalKey(it) }.toSet()
            val title = when (target) {
                is PickerTarget.PickSlot -> "${if (target.team == TeamColor.BLUE) "Blau" else "Rot"} Pick #${target.index + 1}"
                is PickerTarget.BanSlot -> "Ban #${target.index + 1}"
            }
            BrawlerPickerDialog(
                title = title,
                excludedKeys = used,
                allowClear = true,
                onSelect = { chosen ->
                    applyManualSlotChange(snap, target, chosen)
                    pickerTarget = null
                },
                onDismiss = { pickerTarget = null }
            )
        }
    }
}

private fun applyRecommendedPick(snap: DraftSnapshot, key: String, partnerKey: String?) {
    val team = snap.currentTurnTeam ?: return
    val newBlue = snap.bluePicks.toMutableList()
    val newRed = snap.redPicks.toMutableList()
    if (team == TeamColor.BLUE) {
        if (newBlue.size < 3) newBlue.add(key)
        if (partnerKey != null && newBlue.size < 3) newBlue.add(partnerKey)
    } else {
        if (newRed.size < 3) newRed.add(key)
        if (partnerKey != null && newRed.size < 3) newRed.add(partnerKey)
    }
    val nextPhase = if (newBlue.size + newRed.size >= 6) DraftPhase.FINISHED else DraftPhase.PICK
    SlengineSessionStore.applyManualDraft(snap.copy(bluePicks = newBlue, redPicks = newRed, phase = nextPhase))
}

private fun applyManualSlotChange(snap: DraftSnapshot, target: PickerTarget, chosen: String?) {
    when (target) {
        is PickerTarget.PickSlot -> {
            val list = (if (target.team == TeamColor.BLUE) snap.bluePicks else snap.redPicks).toMutableList()
            if (chosen == null) {
                if (target.index < list.size) list.removeAt(target.index)
            } else {
                if (target.index < list.size) list[target.index] = chosen else list.add(chosen)
            }
            val nextBlue = if (target.team == TeamColor.BLUE) list else snap.bluePicks
            val nextRed = if (target.team == TeamColor.RED) list else snap.redPicks
            val phase = if (nextBlue.size + nextRed.size >= 6) DraftPhase.FINISHED else DraftPhase.PICK
            SlengineSessionStore.applyManualDraft(snap.copy(bluePicks = nextBlue, redPicks = nextRed, phase = phase))
        }
        is PickerTarget.BanSlot -> {
            val bans = snap.bans.toMutableList()
            if (chosen == null) {
                if (target.index < bans.size) bans.removeAt(target.index)
            } else {
                if (target.index < bans.size) bans[target.index] = chosen else bans.add(chosen)
            }
            SlengineSessionStore.applyManualDraft(
                snap.copy(bans = bans, blueBans = bans.take(3), redBans = bans.drop(3).take(3))
            )
        }
    }
}

@Composable
private fun HeaderRow(
    state: OverlayHudState,
    onOpenMaps: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val snap = state.snapshot
    val mapInfo = snap?.let { MapCatalog.mapForKey(it.mapKey) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(SlesColors.Surface)
                .border(1.dp, SlesColors.Hairline, RoundedCornerShape(14.dp))
                .clickable { onOpenMaps() }
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp, 38.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color(mapInfo?.accentHex ?: 0xFF5B9DFF).copy(alpha = 0.25f))
            ) {
                mapInfo?.imageUrl?.let { url ->
                    AsyncImage(
                        model = url,
                        contentDescription = mapInfo.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(30.dp, 38.dp)
                    )
                }
            }
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    snap?.mapName ?: "Map wählen",
                    color = SlesColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    mapInfo?.modeDisplayName ?: "Slengine Live",
                    color = Color(mapInfo?.accentHex ?: 0xFF5B9DFF),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text("▾", color = SlesColors.TextMuted, fontSize = 15.sp)
        }

        // Account Button
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(if (state.account != null) SlesColors.Green.copy(alpha = 0.16f) else SlesColors.Surface)
                .border(1.dp, if (state.account != null) SlesColors.Green else SlesColors.Hairline, RoundedCornerShape(12.dp))
                .clickable { onOpenAccount() }
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            Text(
                if (state.account != null) "✓ ${state.account.name.take(7)}" else "# Tag",
                color = if (state.account != null) SlesColors.Green else SlesColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Settings Button
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(SlesColors.Surface)
                .border(1.dp, SlesColors.Hairline, RoundedCornerShape(12.dp))
                .clickable { onOpenSettings() }
                .padding(horizontal = 11.dp, vertical = 10.dp)
        ) {
            Text("⚙", color = SlesColors.TextPrimary, fontSize = 15.sp)
        }
    }
}

@Composable
private fun LiveControlCard(
    state: OverlayHudState,
    hasOverlayPermission: Boolean,
    screenshotFeedback: String?,
    onRequestOverlayPermission: () -> Unit,
    onStartLive: () -> Unit,
    onStopLive: () -> Unit,
    onPickScreenshot: () -> Unit,
    onResetDraft: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SlesColors.Surface)
            .border(1.dp, if (state.isLiveActive) SlesColors.Green.copy(alpha = 0.6f) else SlesColors.Hairline, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(if (state.isLiveActive) SlesColors.Green else SlesColors.TextMuted)
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (state.isLiveActive) "LIVE-OVERLAY AKTIV" else "SLENGINE ANDROID OVERLAY",
                    color = if (state.isLiveActive) SlesColors.Green else SlesColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black
                )
                Text(state.statusText, color = SlesColors.TextSecondary, fontSize = 12.sp)
                state.evaluationError?.let { Text(it, color = SlesColors.Red, fontSize = 11.sp) }
            }
            Text(
                "Reset",
                color = SlesColors.TextMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(SlesColors.SurfaceElevated)
                    .clickable { onResetDraft() }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }

        if (!hasOverlayPermission) {
            Button(
                onClick = onRequestOverlayPermission,
                colors = ButtonDefaults.buttonColors(containerColor = SlesColors.Yellow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("1. Overlay-Erlaubnis aktivieren („Über Apps einblenden“)", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            if (state.isLiveActive) {
                Button(
                    onClick = onStopLive,
                    colors = ButtonDefaults.buttonColors(containerColor = SlesColors.Red),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Live-Overlay stoppen", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onStartLive,
                    colors = ButtonDefaults.buttonColors(containerColor = SlesColors.Green),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Live-Overlay starten", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }

            OutlinedButton(onClick = onPickScreenshot) {
                Text("Screenshot", color = SlesColors.TextPrimary, fontWeight = FontWeight.SemiBold)
            }
        }

        if (!screenshotFeedback.isNullOrEmpty()) {
            Text(screenshotFeedback, color = SlesColors.Blue, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        }
        if (state.diagnosticText.isNotEmpty()) {
            Text(state.diagnosticText, color = SlesColors.TextMuted, fontSize = 10.5.sp)
        }
    }
}

@Composable
private fun WinChanceCard(eval: SlengineEvaluation, state: OverlayHudState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SlesColors.Surface)
            .border(1.dp, SlesColors.Hairline, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
            Text("${eval.bluePercent}%", color = SlesColors.Blue, fontSize = 26.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("SET CHANCE", color = SlesColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text("Bo3 ${eval.bo3BlueSetPercent}%", color = SlesColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.weight(1f))
            Text("${eval.redPercent}%", color = SlesColors.Red, fontSize = 26.sp, fontWeight = FontWeight.Black)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(eval.bluePercent.coerceIn(5, 95).toFloat())
                    .height(8.dp)
                    .background(SlesColors.Blue)
            )
            Box(
                modifier = Modifier
                    .weight(eval.redPercent.coerceIn(5, 95).toFloat())
                    .height(8.dp)
                    .background(SlesColors.Red)
            )
        }

        // Bo3 ELO Stakes Strip (exact 2:0 / 2:1 / 1:2 / 0:2)
        val elo = state.eloEstimate
        if (elo != null) {
            val probs = eval.bo3Probs
            val labels = listOf("2:0", "2:1", "1:2", "0:2")
            val expected = elo.expectedElo(eval.blueWinChance)
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(SlesColors.SurfaceElevated)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                for (i in 0..3) {
                    val stake = elo.stakes.getOrNull(i) ?: 0
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${probs[i]}%", color = SlesColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text(labels[i], color = SlesColors.TextMuted, fontSize = 10.sp)
                        Text(
                            if (stake >= 0) "+$stake" else "$stake",
                            color = if (stake >= 0) SlesColors.Green else SlesColors.Red,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.Center) {
                    Text("Exp. ELO", color = SlesColors.TextMuted, fontSize = 10.sp)
                    Text(
                        if (expected >= 0) "+$expected" else "$expected",
                        color = if (expected >= 0) SlesColors.Green else SlesColors.Red,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }
        }
    }
}

@Composable
private fun DraftBoardCard(
    snapshot: DraftSnapshot,
    history: List<PickHistoryEntry>,
    onTapPickSlot: (TeamColor, Int) -> Unit,
    onTapBanSlot: (Int) -> Unit,
    onToggleFirstPick: () -> Unit,
    onToggleMySlot: (Int) -> Unit
) {
    val historyByKey = remember(history) { history.associateBy { BrawlerCatalog.canonicalKey(it.brawlerKey) } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SlesColors.Surface)
            .border(1.dp, SlesColors.Hairline, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TeamPickRow(
            label = "BLAU",
            accent = SlesColors.Blue,
            isFirstPick = snapshot.firstPick == TeamColor.BLUE,
            isActiveTurn = snapshot.currentTurnTeam == TeamColor.BLUE,
            picks = snapshot.bluePicks,
            bans = snapshot.blueBans,
            mySlotIdx = snapshot.myBlueSlot,
            historyByKey = historyByKey,
            onToggleFP = onToggleFirstPick,
            onTapSlot = { idx -> onTapPickSlot(TeamColor.BLUE, idx) },
            onTapBan = { idx -> onTapBanSlot(idx) },
            onToggleMySlot = onToggleMySlot
        )

        TeamPickRow(
            label = "ROT",
            accent = SlesColors.Red,
            isFirstPick = snapshot.firstPick == TeamColor.RED,
            isActiveTurn = snapshot.currentTurnTeam == TeamColor.RED,
            picks = snapshot.redPicks,
            bans = snapshot.redBans,
            mySlotIdx = null,
            historyByKey = historyByKey,
            onToggleFP = onToggleFirstPick,
            onTapSlot = { idx -> onTapPickSlot(TeamColor.RED, idx) },
            onTapBan = { idx -> onTapBanSlot(idx + 3) },
            onToggleMySlot = null
        )
    }
}

@Composable
private fun TeamPickRow(
    label: String,
    accent: Color,
    isFirstPick: Boolean,
    isActiveTurn: Boolean,
    picks: List<String>,
    bans: List<String>,
    mySlotIdx: Int?,
    historyByKey: Map<String, PickHistoryEntry>,
    onToggleFP: () -> Unit,
    onTapSlot: (Int) -> Unit,
    onTapBan: (Int) -> Unit,
    onToggleMySlot: ((Int) -> Unit)?
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isActiveTurn) accent.copy(alpha = 0.08f) else SlesColors.SurfaceElevated)
            .border(1.dp, if (isActiveTurn) accent.copy(alpha = 0.55f) else SlesColors.Hairline, RoundedCornerShape(12.dp))
            .padding(8.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(34.dp)
                .clickable { onToggleFP() }
        ) {
            Text(label, color = accent, fontSize = 9.5.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isFirstPick) Color.White else SlesColors.Background)
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    if (isFirstPick) "FP" else "LP",
                    color = if (isFirstPick) Color.Black else SlesColors.TextMuted,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black
                )
            }
        }

        // 3 Pick Portraits
        for (i in 0 until 3) {
            val key = picks.getOrNull(i)
            val isMy = mySlotIdx == i
            val entry = key?.let { historyByKey[BrawlerCatalog.canonicalKey(it)] }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clickable { onTapSlot(i) }
            ) {
                Box(contentAlignment = Alignment.BottomCenter) {
                    if (key != null) {
                        BrawlerPortrait(
                            brawlerKey = key,
                            sizeDp = 64,
                            cornerDp = 14,
                            borderColor = if (isMy) SlesColors.Green else accent.copy(alpha = 0.45f)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(SlesColors.Background)
                                .border(1.dp, if (isMy) SlesColors.Green else SlesColors.Hairline, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("+", color = SlesColors.TextMuted, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (isMy) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(3.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(SlesColors.Green)
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text("DU", color = Color.Black, fontSize = 8.sp, fontWeight = FontWeight.Black)
                        }
                    }

                    if (entry != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xE60B0B0D))
                                .border(1.dp, Color(entry.grade.colorHex), RoundedCornerShape(8.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(
                                "${entry.grade.symbol} ${String.format(Locale.US, "%+.1f", entry.deltaPoints)}",
                                color = Color(entry.grade.colorHex),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        key?.let { BrawlerCatalog.displayName(it) } ?: "Pick ${i + 1}",
                        color = if (isMy) SlesColors.Green else SlesColors.TextSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (onToggleMySlot != null) {
                        Text(
                            if (isMy) "●" else "○",
                            color = if (isMy) SlesColors.Green else SlesColors.TextMuted,
                            fontSize = 10.sp,
                            modifier = Modifier.clickable { onToggleMySlot(i) }
                        )
                    }
                }
            }
        }

        // 3 Mini Bans
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 0 until 3) {
                val bKey = bans.getOrNull(i)
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(SlesColors.Background)
                        .border(1.dp, SlesColors.Red.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        .clickable { onTapBan(i) },
                    contentAlignment = Alignment.Center
                ) {
                    if (bKey != null) {
                        BrawlerPortrait(bKey, sizeDp = 24, cornerDp = 6, borderColor = SlesColors.Red)
                    } else {
                        Text("⊘", color = SlesColors.Red.copy(alpha = 0.45f), fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun RecommendationPanel(
    snapshot: DraftSnapshot,
    eval: SlengineEvaluation,
    state: OverlayHudState,
    onApplyPick: (String, String?) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SlesColors.Surface)
            .border(1.dp, SlesColors.Hairline, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Filter chips (P11 + ★FAV)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            val isRed = eval.activeTeam == TeamColor.RED
            Text(
                when {
                    snapshot.phase == DraftPhase.FINISHED -> "DRAFT ANALYSE FERTIG"
                    isRed -> "GEGNER AM ZUG · BESTE ANTWORT"
                    snapshot.isDoublePickTurn -> "DOPPEL-PICK EMPFEHLUNG"
                    else -> "SLENGINE #1 EMPFEHLUNG"
                },
                color = if (isRed) SlesColors.Red else SlesColors.Green,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.weight(1f)
            )

            if (state.account?.ownedP11Keys?.isNotEmpty() == true) {
                FilterChipPill(
                    label = if (state.settings.onlyPower11) "✓ P11" else "P11",
                    active = state.settings.onlyPower11,
                    activeColor = SlesColors.Green
                ) {
                    SlengineSessionStore.updateSettings { it.copy(onlyPower11 = !it.onlyPower11) }
                }
                Spacer(Modifier.width(6.dp))
            }
            if (state.settings.favoriteBrawlerKeys.isNotEmpty()) {
                FilterChipPill(
                    label = if (state.settings.onlyFavorites) "★ FAV" else "☆ FAV",
                    active = state.settings.onlyFavorites,
                    activeColor = SlesColors.Yellow
                ) {
                    SlengineSessionStore.updateSettings { it.copy(onlyFavorites = !it.onlyFavorites) }
                }
            }
        }

        val hero = eval.picks.firstOrNull()
        if (hero != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SlesColors.SurfaceElevated)
                    .clickable { onApplyPick(hero.key, hero.partnerKey) }
                    .padding(12.dp)
            ) {
                BrawlerPortrait(hero.key, sizeDp = 60, cornerDp = 14, borderColor = SlesColors.Green)
                if (hero.partnerKey != null) {
                    Spacer(Modifier.width(6.dp))
                    BrawlerPortrait(hero.partnerKey, sizeDp = 60, cornerDp = 14, borderColor = SlesColors.Blue)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        if (hero.partnerName != null) "${hero.displayName} + ${hero.partnerName}" else hero.displayName,
                        color = SlesColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Black
                    )
                    if (hero.reasons.isNotEmpty()) {
                        Text(hero.reasons.joinToString(" · "), color = SlesColors.TextSecondary, fontSize = 11.5.sp, maxLines = 2)
                    }
                    if (eval.p11LostWinPoints != null && eval.p11SkippedBestName != null) {
                        Text(
                            String.format(Locale.US, "-%.1fP vs. %s", eval.p11LostWinPoints, eval.p11SkippedBestName),
                            color = SlesColors.Yellow,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Text("${hero.winPercent}%", color = SlesColors.Green, fontSize = 20.sp, fontWeight = FontWeight.Black)
            }

            // Alternatives #2..#6
            for ((idx, alt) in eval.picks.drop(1).take(5).withIndex()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(SlesColors.SurfaceElevated.copy(alpha = 0.65f))
                        .clickable { onApplyPick(alt.key, alt.partnerKey) }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text("#${idx + 2}", color = SlesColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(24.dp))
                    BrawlerPortrait(alt.key, sizeDp = 36, cornerDp = 9)
                    if (alt.partnerKey != null) {
                        Spacer(Modifier.width(4.dp))
                        BrawlerPortrait(alt.partnerKey, sizeDp = 36, cornerDp = 9)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (alt.partnerName != null) "${alt.displayName} + ${alt.partnerName}" else alt.displayName,
                            color = SlesColors.TextPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        alt.reasons.firstOrNull()?.let { r ->
                            Text(r, color = SlesColors.TextMuted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text("${alt.winPercent}%", color = SlesColors.TextSecondary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else if (eval.bans.isNotEmpty()) {
            for (ban in eval.bans.take(4)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(SlesColors.SurfaceElevated)
                        .padding(10.dp)
                ) {
                    BrawlerPortrait(ban.key, sizeDp = 38, cornerDp = 9, borderColor = SlesColors.Red)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ban.displayName, color = SlesColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(ban.reason, color = SlesColors.TextSecondary, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterChipPill(label: String, active: Boolean, activeColor: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) activeColor else SlesColors.SurfaceElevated)
            .border(1.dp, if (active) Color.Transparent else SlesColors.Hairline, RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            label,
            color = if (active) Color.Black else SlesColors.TextSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Black
        )
    }
}
