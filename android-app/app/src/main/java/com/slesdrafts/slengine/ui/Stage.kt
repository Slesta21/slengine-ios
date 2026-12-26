package com.slesdrafts.slengine.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.FigureCatalog
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.model.formatPoints

/** Full-body brawler standing at the bottom centre, all in the same scale. Falls back to the portrait. */
@Composable
fun BrawlerFigure(key: String, modifier: Modifier, scale: Float, maxHeight: Dp, portrait: Dp = 64.dp) {
    val f = FigureCatalog.of(key)
    val painter = rememberAsyncImagePainter(f?.url)
    Box(modifier.semantics { contentDescription = BrawlerCatalog.displayName(key) }, contentAlignment = Alignment.BottomCenter) {
        if (f == null || painter.state is AsyncImagePainter.State.Error) BrawlerPortrait(key, size = portrait, corner = 16.dp)
        else {
            val fit = minOf(scale, maxHeight.value / f.height)
            Image(
            painter, null, contentScale = ContentScale.Fit, alignment = Alignment.BottomCenter,
            modifier = Modifier.wrapContentSize(Alignment.BottomCenter, unbounded = true).requiredSize((f.width * fit).dp, (f.height * fit).dp)
            )
        }
    }
}

/** What the big number of a team means: chance on this map, or on the whole set once the draft is done. */
class StageChance(val blue: Int?)

/**
 * The draft like on the website: both teams as figures on the map, enemy on top, own team below.
 * Slots and bans call back with (team, index, isBan); without callback the stage is a picture.
 */
@Composable
fun DraftStage(
    snap: DraftSnapshot, chance: StageChance, history: List<PickHistoryEntry>, modifier: Modifier = Modifier,
    onMap: (() -> Unit)? = null, onFirstPick: ((TeamColor) -> Unit)? = null, onSlot: ((TeamColor, Int, Boolean) -> Unit)? = null,
    badge: String? = null
) {
    val example = badge != null
    val map = MapCatalog.mapForKey(snap.mapKey)
    Box(modifier.bleed(12.dp).clipToBounds()) {
        map?.imageUrl?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize().alpha(0.26f)) }
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).then(if (onMap != null) Modifier.clickable(onClick = onMap) else Modifier),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MapThumb(map, 34.dp)
                    Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(MapCatalog.shownName(snap.mapKey, snap.mapName), fontSize = 17.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(map?.modeDisplayName ?: "", color = SlesColors.TextSecondary, fontSize = 13.sp, maxLines = 1)
                    }
                    if (onMap != null) GlyphIcon(Glyph.Down, 16.dp, SlesColors.TextSecondary)
                }
                if (badge != null) Text(
                    badge, color = SlesColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).border(1.dp, SlesColors.HairlineStrong, CircleShape).padding(horizontal = 11.dp, vertical = 6.dp)
                )
                val sides = listOf(t("First", "First"), t("Last", "Last"))
                // "Первые", "Pierwszy": too long for the narrow one, they broke in the middle of the word.
                if (onFirstPick != null) Segmented(sides, if (snap.firstPick == TeamColor.BLUE) 0 else 1, Modifier.width(if (sides.any { it.length > 5 }) 164.dp else 118.dp).background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(13.dp)), 40.dp) {
                    onFirstPick(if (it == 0) TeamColor.BLUE else TeamColor.RED)
                }
            }
            StageTeam(snap, TeamColor.RED, chance.blue?.let { 100 - it }, history, example, onSlot)
            StageTeam(snap, TeamColor.BLUE, chance.blue, history, example, onSlot)
            Spacer(Modifier.height(14.dp))
            val blue = (chance.blue ?: 50).coerceIn(1, 99)
            Row(Modifier.fillMaxWidth().height(4.dp)) {
                Box(Modifier.weight(blue.toFloat()).fillMaxHeight().background(SlesColors.Blue))
                Box(Modifier.weight(100f - blue).fillMaxHeight().background(SlesColors.Red))
            }
        }
    }
}

@Composable
private fun StageTeam(snap: DraftSnapshot, team: TeamColor, percent: Int?, history: List<PickHistoryEntry>, example: Boolean, onSlot: ((TeamColor, Int, Boolean) -> Unit)?) {
    val blue = team == TeamColor.BLUE
    val accent = if (blue) SlesColors.Blue else SlesColors.Red
    val picks = if (blue) snap.bluePicks else snap.redPicks
    val bans = (if (blue) snap.blueBans else snap.redBans).ifEmpty { if (blue) snap.bans.take(3) else snap.bans.drop(3) }
    val numbers = snap.pickOrder.indices.filter { snap.pickOrder[it] == team }
    val turn = snap.currentTurnTeam == team && snap.phase != DraftPhase.BAN
    val open = if (!turn) 0 else if (snap.isDoublePickTurn) 2 else 1
    val narrow = LocalConfiguration.current.screenWidthDp < 360
    val graded = history.isNotEmpty()
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(if (graded) 194.dp else 168.dp)) {
        Column(Modifier.width(if (example) 66.dp else if (narrow) 88.dp else 104.dp).fillMaxHeight().padding(top = 8.dp)) {
            Text(if (blue) t("Ihr", "You") else t("Gegner", "Enemy"), color = accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (!example) Text(
                buildAnnotatedString {
                    append(percent?.toString() ?: "–")
                    if (percent != null) withStyle(SpanStyle(fontSize = 20.sp, color = SlesColors.TextSecondary, letterSpacing = 0.sp)) { append("%") }
                }, fontSize = if (narrow) 38.sp else 50.sp, lineHeight = 54.sp, letterSpacing = (-2.4).sp, fontWeight = FontWeight.Bold, maxLines = 1
            )
            Spacer(Modifier.weight(1f))
            if (!example) Row(Modifier.padding(bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (i in 0..2) {
                    val b = bans.getOrNull(i)
                    val s = if (narrow) 25.dp else 30.dp
                    val tap = if (onSlot != null) Modifier.clickable { onSlot(team, i, true) } else Modifier
                    if (b != null) BrawlerPortrait(b, tap, size = s, corner = 9.dp, banned = true)
                    else Box(Modifier.size(s).clip(RoundedCornerShape(9.dp)).background(Color.Black.copy(alpha = 0.4f)).then(tap).dashedBorder(SlesColors.HairlineStrong, 9.dp), contentAlignment = Alignment.Center) {
                        GlyphIcon(Glyph.Ban, s * 0.45f, SlesColors.TextMuted)
                    }
                }
            }
        }
        for (i in 0..2) {
            val key = picks.getOrNull(i)
            val mine = blue && snap.myBlueSlot == i
            val h = key?.let { k -> history.firstOrNull { it.team == team && it.brawlerKey == BrawlerCatalog.canonicalKey(k) } }
            Column(Modifier.weight(1f).fillMaxHeight().then(if (onSlot != null) Modifier.clickable { onSlot(team, i, false) } else Modifier), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.BottomCenter) {
                    if (key != null) BrawlerFigure(key, Modifier.fillMaxSize(), if (narrow) 0.135f else 0.165f, 132.dp)
                    else {
                        val active = i - picks.size in 0 until open
                        Column(
                            Modifier.padding(horizontal = 5.dp).padding(bottom = 10.dp).fillMaxWidth().height(86.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = if (active) 0.6f else 0.35f))
                                .then(if (active) Modifier.border(2.dp, SlesColors.TextPrimary, RoundedCornerShape(14.dp)) else Modifier.dashedBorder(Color(0xFF55555A), 14.dp)),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                        ) {
                            Text("${(numbers.getOrNull(i) ?: i) + 1}", color = if (active) SlesColors.TextPrimary else SlesColors.TextMuted, fontSize = if (active) 32.sp else 22.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
                            if (active) Text(t("jetzt", "now"), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                    // A weak pick: the brawler that would have been best.
                    h?.betterKey?.let { better ->
                        val label = t("Besser: ", "Better: ") + BrawlerCatalog.displayName(better)
                        BrawlerPortrait(better, Modifier.align(Alignment.BottomEnd).padding(end = 2.dp, bottom = 2.dp).semantics { contentDescription = label }, size = 26.dp, corner = 13.dp, borderColor = SlesColors.Green, borderWidth = 1.5.dp)
                    }
                    if (mine) Text(
                        t("DU", "YOU"), color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                        modifier = Modifier.align(Alignment.TopStart).padding(start = 5.dp, top = 6.dp).clip(RoundedCornerShape(6.dp)).background(SlesColors.TextPrimary).padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.Center) {
                    if (key != null) Text(BrawlerCatalog.displayName(key), fontSize = if (narrow) 11.5.sp else 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
                Box(Modifier.fillMaxWidth().height(2.dp).background(accent.copy(alpha = if (key != null) 1f else 0.4f)))
                if (graded) Box(Modifier.fillMaxWidth().height(26.dp), contentAlignment = Alignment.BottomCenter) {
                    if (h != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        GradeIcon(h.grade, 16.dp)
                        Text(formatPoints(h.shownPoints / 100, LocalEnglish.current), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
}
