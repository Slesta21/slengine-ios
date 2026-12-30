package com.slesdrafts.slengine.ui

import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.SweepGradientShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.core.LinearEasing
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
import com.slesdrafts.slengine.model.SlesLang
import com.slesdrafts.slengine.update.AppUpdate
import com.slesdrafts.slengine.update.News
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val DONE_MS = 2_600L

/**
 * Big and once per version: one button, "Later". A tap next to it does nothing. While it loads the ring of the logo closes;
 * the new version opens with the full logo and a tick. With news it waits for a tap, else it leaves by itself.
 */
@Composable
internal fun UpdateWindow(u: AppUpdate, moves: Boolean, actions: MainActions) {
    val done = u.step == AppUpdate.Step.DONE
    BackHandler { if (done) actions.onUpdateSeen() else if (!u.busy) actions.onUpdateLater() }
    val none = remember { MutableInteractionSource() }
    val come = remember { Animatable(if (moves) 0f else 1f) }
    LaunchedEffect(Unit) { come.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)) }
    val news = News.text(u.news, SlesLang.current)
    if (done && news == null) {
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
                    AppUpdate.Step.DONE -> com.slesdrafts.slengine.model.Edition.named(t("Slengine ist aktuell", "Slengine is up to date"))
                    else -> t("Neue Version da", "New version available")
                },
                fontSize = 26.sp, lineHeight = 31.sp, letterSpacing = (-0.6).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 14.dp)
            )
            Text(u.label, color = SlesColors.TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
            if (done || u.step == AppUpdate.Step.OFFER && u.problem == null) Text(
                news ?: t("Kleine Fixes", "Small fixes"),
                fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 18.dp, bottom = if (done) (if (news == null) 8.dp else 22.dp) else 0.dp)
            )
            if (!done) Text(
                if (u.step == AppUpdate.Step.LOADING) t("Wird geladen", "Downloading") else updateText(u),
                color = if (u.step == AppUpdate.Step.OFFER && u.problem == null) SlesColors.TextSecondary else SlesColors.TextPrimary,
                fontSize = 16.sp, lineHeight = 23.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = if (u.step == AppUpdate.Step.OFFER && u.problem == null) 8.dp else 18.dp, bottom = if (u.busy) 8.dp else 22.dp)
            )
            if (done && news != null) ActionButton(t("Weiter", "Continue"), Modifier.fillMaxWidth(), primary = true, height = 56.dp, onClick = actions.onUpdateSeen)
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

/**
 * The coloured ring of the logo is the progress: it closes from the top, its colours travel, and it changes between rounded
 * square and circle all the time. In the new version it settles into the logo again and a tick pops up.
 */
@Composable
private fun Ring(u: AppUpdate, part: () -> Float, moves: Boolean) {
    val done = u.step == AppUpdate.Step.DONE
    // 0 = the plain logo, 1 = the ring at work. The new version starts where the old one ended.
    val work = remember { Animatable(if (moves && done) 1f else 0f) }
    LaunchedEffect(u.busy) {
        val to = if (u.busy) 1f else 0f
        if (moves) work.animateTo(to, if (done) spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessLow) else spring(stiffness = Spring.StiffnessMediumLow)) else work.snapTo(to)
    }
    val tick = remember { Animatable(if (moves) 0f else 1f) }
    val pop = remember { Animatable(if (moves) 0f else 1f) }
    val haptic = LocalHapticFeedback.current
    if (done) LaunchedEffect(Unit) {
        if (!moves) return@LaunchedEffect
        delay(450)
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        launch { pop.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium)) }
        delay(120)
        tick.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
    }
    val run = if (moves && (u.busy || work.isRunning)) rememberInfiniteTransition(label = "ring") else null
    val circle = run?.animateFloat(0f, 1f, infiniteRepeatable(tween(900, delayMillis = 150, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "form")
    val turn = run?.animateFloat(0f, 360f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "colours")
    Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(92.dp)) {
            val on = work.value
            val form = if (done) on else (circle?.value ?: 0f) * on
            val w = (1.8f + 4.2f * on.coerceIn(0f, 1f)).dp.toPx()
            val side = size.minDimension - w
            val path = ringPath(Offset(w / 2, w / 2), side, side * (LOGO_CORNER + (0.5f - LOGO_CORNER) * form).coerceIn(0.1f, 0.5f))
            drawPath(path, Color.Black)
            // Times "on": the colours come to rest where the logo has them, without a jump.
            val colours = object : ShaderBrush() {
                override fun createShader(size: Size) = SweepGradientShader(center, LogoColors).apply {
                    setLocalMatrix(android.graphics.Matrix().apply { setRotate((turn?.value ?: 0f) * on, center.x, center.y) })
                }
            }
            val closed = if (done || !u.busy) 1f else part()
            if (closed >= 0.999f) drawPath(path, colours, style = Stroke(w))
            else {
                drawPath(path, SlesColors.HairlineStrong, style = Stroke(w))
                val m = PathMeasure().apply { setPath(path, false) }
                val now = Path().also { m.getSegment(0f, m.length * closed, it, true) }
                if (closed > 0f) drawPath(now, colours, style = Stroke(w, cap = StrokeCap.Round))
            }
        }
        if (com.slesdrafts.slengine.model.Edition.FROST) Snowflake(84.dp) else SMark(64.dp, false)
        if (done) Box(
            Modifier.align(Alignment.BottomEnd).size(32.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.clip(CircleShape).background(SlesColors.TextPrimary),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.size(17.dp)) {
                val all = Path().apply { moveTo(size.width * 0.1f, size.height * 0.54f); lineTo(size.width * 0.4f, size.height * 0.82f); lineTo(size.width * 0.92f, size.height * 0.22f) }
                val m = PathMeasure().apply { setPath(all, false) }
                val now = Path().also { m.getSegment(0f, m.length * tick.value, it, true) }
                if (tick.value > 0f) drawPath(now, Color.Black, style = Stroke(3.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

private const val LOGO_CORNER = 0.28f

/** Square with round corners that starts in the middle of its top edge and runs clockwise; with r = side / 2 it is a circle. */
private fun ringPath(at: Offset, side: Float, r: Float) = Path().apply {
    val (x, y) = at
    val d = 2 * r
    moveTo(x + side / 2, y)
    lineTo(x + side - r, y)
    arcTo(Rect(x + side - d, y, x + side, y + d), -90f, 90f, false)
    lineTo(x + side, y + side - r)
    arcTo(Rect(x + side - d, y + side - d, x + side, y + side), 0f, 90f, false)
    lineTo(x + r, y + side)
    arcTo(Rect(x, y + side - d, x + d, y + side), 90f, 90f, false)
    lineTo(x, y + r)
    arcTo(Rect(x, y, x + d, y + d), 180f, 90f, false)
    close()
}
