package com.slesdrafts.slengine.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slesdrafts.slengine.update.AppUpdate
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val DONE_MS = 2_600L

/**
 * Big and once per version: one button, "Later". A tap next to it does nothing. While it loads a ring closes around the logo;
 * the new version opens with the closed ring and a tick, and the window leaves by itself.
 */
@Composable
internal fun UpdateWindow(u: AppUpdate, moves: Boolean, actions: MainActions) {
    val done = u.step == AppUpdate.Step.DONE
    BackHandler { if (done) actions.onUpdateSeen() else if (!u.busy) actions.onUpdateLater() }
    val none = remember { MutableInteractionSource() }
    val come = remember { Animatable(if (moves) 0f else 1f) }
    LaunchedEffect(Unit) { come.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)) }
    if (done) {
        val seen by rememberUpdatedState(actions.onUpdateSeen)
        LaunchedEffect(Unit) { delay(DONE_MS); seen() }
    }
    // The steps of the download come in jumps, the ring runs smoothly between them.
    val part by animateFloatAsState(
        when (u.step) { AppUpdate.Step.LOADING -> u.percent / 100f; AppUpdate.Step.INSTALLING, AppUpdate.Step.DONE -> 1f; else -> 0f },
        if (moves) tween(450, easing = FastOutSlowInEasing) else snap(), label = "ring"
    )
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = come.value.coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = 0.8f)).clickable(none, null) {}
            .safeDrawingPadding().padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        val shape = RoundedCornerShape(28.dp)
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().graphicsLayer { val s = 0.9f + 0.1f * come.value; scaleX = s; scaleY = s }
                .clip(shape).background(SlesColors.Surface).border(1.dp, SlesColors.HairlineStrong, shape)
                .then(if (moves) Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)) else Modifier)
                .verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Ring(u, { part }, moves)
            Text(
                when (u.step) {
                    AppUpdate.Step.LOADING -> "${(part * 100).roundToInt()} %"
                    AppUpdate.Step.INSTALLING -> t("Fast fertig", "Almost done")
                    AppUpdate.Step.DONE -> t("Slengine ist aktuell", "Slengine is up to date")
                    else -> t("Neue Version da", "New version available")
                },
                fontSize = 26.sp, lineHeight = 31.sp, letterSpacing = (-0.6).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 14.dp)
            )
            Text(u.label, color = SlesColors.TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
            Text(
                if (u.step == AppUpdate.Step.LOADING) t("Wird geladen", "Downloading") else updateText(u),
                fontSize = 16.sp, lineHeight = 23.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 18.dp, bottom = if (u.busy || done) 8.dp else 22.dp)
            )
            if (!u.busy && !done) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ActionButton(
                    if (u.step == AppUpdate.Step.RIGHT) t("Weiter", "Continue") else if (u.problem != null) t("Nochmal", "Try again") else t("Jetzt aktualisieren", "Update now"),
                    Modifier.fillMaxWidth(), primary = true, height = 56.dp, onClick = actions.onUpdate
                )
                UpdateByHand(u, actions)
                Text(
                    t("Später", "Later"), color = SlesColors.TextSecondary, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().clickable(onClick = actions.onUpdateLater).padding(vertical = 13.dp)
                )
            }
        }
    }
}

/** The logo; a white ring closes around it, at the end the logo makes room for a tick. */
@Composable
private fun Ring(u: AppUpdate, part: () -> Float, moves: Boolean) {
    val done = u.step == AppUpdate.Step.DONE
    val ring = u.busy || done
    val shown by animateFloatAsState(if (ring) 1f else 0f, if (moves) spring(stiffness = Spring.StiffnessMediumLow) else snap(), label = "track")
    val tick = remember { Animatable(if (moves) 0f else 1f) }
    val pop = remember { Animatable(1f) }
    val haptic = LocalHapticFeedback.current
    if (done) LaunchedEffect(Unit) {
        if (!moves) return@LaunchedEffect
        delay(200)
        tick.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        pop.animateTo(1.1f, tween(110))
        pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium))
    }
    // Nobody knows how long Android takes: the logo breathes, so it is clear that something happens.
    val breath = if (moves && u.step == AppUpdate.Step.INSTALLING) {
        rememberInfiniteTransition(label = "breath").animateFloat(1f, 0.86f, infiniteRepeatable(tween(650, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breath")
    } else null
    Box(Modifier.size(104.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            if (shown <= 0f) return@Canvas
            val w = 5.dp.toPx()
            val box = Size(size.width - w, size.height - w)
            val at = Offset(w / 2, w / 2)
            drawArc(SlesColors.HairlineStrong, 0f, 360f, false, at, box, shown.coerceIn(0f, 1f), Stroke(w))
            val p = part()
            if (p > 0f) drawArc(SlesColors.TextPrimary, -90f, 360f * p, false, at, box, shown.coerceIn(0f, 1f), Stroke(w, cap = StrokeCap.Round))
        }
        if (!done) Box(Modifier.graphicsLayer { val s = (1f - 0.3f * shown) * (breath?.value ?: 1f); scaleX = s; scaleY = s }) { Logo(76.dp) }
        else Canvas(Modifier.size(46.dp)) {
            val all = Path().apply { moveTo(size.width * 0.1f, size.height * 0.54f); lineTo(size.width * 0.4f, size.height * 0.82f); lineTo(size.width * 0.92f, size.height * 0.22f) }
            val m = PathMeasure().apply { setPath(all, false) }
            val now = Path().also { m.getSegment(0f, m.length * tick.value, it, true) }
            if (tick.value > 0f) drawPath(now, SlesColors.TextPrimary, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
