package com.slesdrafts.slengine.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt

/** Place and lift of the selection. It chases [target] on every frame, so a finger can move it freely (from Songlass). */
@Stable
private class PillMotion(private val scope: CoroutineScope, start: Int, private val still: Boolean) {
    var place by mutableFloatStateOf(start.toFloat())
        private set
    var speed by mutableFloatStateOf(0f)
        private set
    var target by mutableFloatStateOf(start.toFloat())
        private set
    private val lifted = Animatable(0f, 0.001f)
    private var job: Job? = null
    val lift get() = lifted.value

    fun moveTo(slot: Float) {
        target = slot
        if (still) place = slot
    }

    fun press() {
        if (still) return
        job?.cancel()
        job = scope.launch { lifted.animateTo(1f, spring(0.8f, 700f)) }
    }

    /** Comes down again once it has arrived. */
    fun release() {
        if (still) return
        job?.cancel()
        job = scope.launch {
            snapshotFlow { abs(place - target) }.first { it < 0.06f }
            lifted.animateTo(0f, spring(0.82f, 320f))
        }
    }

    suspend fun run() {
        if (still) return
        while (true) {
            snapshotFlow { target }.first { it != place }
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                var left = ((now - last) / 1e9f).coerceIn(0f, 0.05f)
                last = now
                var x = place
                var v = speed
                while (left > 0f) {
                    val h = minOf(left, 0.002f)
                    v += (-STIFF * (x - target) - DAMP * v) * h
                    x += v * h
                    left -= h
                }
                val done = abs(x - target) < 0.001f && abs(v) < 0.01f
                place = if (done) target else x
                speed = if (done) 0f else v
                if (done) break
            }
        }
    }

    private companion object {
        const val STIFF = 620f
        val DAMP = 2f * 0.86f * sqrt(STIFF)
    }
}

/** Floats above the page. The selection is a lens: tap a tab or drag it there. */
@Composable
internal fun BottomBar(tab: Tab, page: GlassSource, still: Boolean, modifier: Modifier, onSelect: (Tab) -> Unit) {
    val tabs = remember { Tab.entries.filter { it.inBar } }
    val current = tabs.indexOf(when (tab) { Tab.Me -> Tab.Settings; Tab.Draft -> Tab.History; else -> tab })
    val now by rememberUpdatedState(current)
    val select by rememberUpdatedState(onSelect)
    val scope = rememberCoroutineScope()
    val motion = remember(still) { PillMotion(scope, current, still) }
    val glass = rememberGlassPainter()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var at by remember { mutableStateOf(Offset.Zero) }
    var finger by remember { mutableStateOf(false) }

    LaunchedEffect(motion) { motion.run() }
    LaunchedEffect(current) {
        if (!finger && motion.target != current.toFloat()) { motion.press(); motion.moveTo(current.toFloat()); motion.release() }
    }

    Box(modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) {
        Box(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().height(barHeight()).onGloballyPositioned { at = it.positionInRoot() }
                .pointerInput(motion, rtl) {
                    awaitEachGesture {
                        val inset = INSET.toPx()
                        val slot = (size.width - inset * 2) / tabs.size
                        fun place(x: Float) = (((if (rtl) size.width - x else x) - inset) / slot - 0.5f).coerceIn(0f, tabs.lastIndex.toFloat())
                        val down = awaitFirstDown()
                        down.consume()
                        finger = true
                        motion.press()
                        motion.moveTo(Math.round(place(down.position.x)).toFloat())
                        var x = down.position.x
                        var dragged = false
                        var up = false
                        try {
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                x = c.position.x
                                if (!c.pressed) { up = !c.isConsumed; c.consume(); break }
                                if (abs(x - down.position.x) > viewConfiguration.touchSlop) dragged = true
                                if (dragged) { c.consume(); motion.moveTo(place(x)) }
                            }
                        } finally {
                            finger = false
                            val i = if (up) Math.round(place(x)) else now
                            motion.moveTo(i.toFloat())
                            motion.release()
                            if (up) select(tabs[i])
                        }
                    }
                }
        ) {
            Row(Modifier.fillMaxSize().drawBehind { with(glass) { drawVessel(page, at) } }.padding(INSET).selectableGroup()) {
                tabs.forEachIndexed { i, x ->
                    TabSlot(
                        x, SlesColors.TextPrimary.copy(alpha = 0.72f), FontWeight.Medium,
                        Modifier.weight(1f).semantics(mergeDescendants = true) {
                            selected = i == current
                            role = Role.Tab
                            onClick { onSelect(x); true }
                        }.onKeyEvent {
                            val hit = it.key == Key.Enter || it.key == Key.NumPadEnter || it.key == Key.DirectionCenter || it.key == Key.Spacebar
                            if (hit && it.type == KeyEventType.KeyUp) onSelect(x)
                            hit
                        }.focusable()
                    )
                }
            }
            Row(
                Modifier.fillMaxSize().clearAndSetSemantics {}.drawWithContent {
                    val inset = INSET.toPx()
                    val slot = (size.width - inset * 2) / tabs.size
                    val centre = (inset + (motion.place + 0.5f) * slot).let { if (rtl) size.width - it else it }
                    val stretch = (abs(motion.speed) * 0.016f).coerceAtMost(0.18f)
                    val pill = Size(slot * (1f + 0.1f * motion.lift) / (1f - stretch), (size.height - inset * 2) * (1f + 0.2f * motion.lift) * (1f - stretch * 0.6f))
                    with(glass) {
                        drawPill(page, at, Rect(Offset(centre - pill.width / 2, (size.height - pill.height) / 2), pill), motion.lift) { this@drawWithContent.drawContent() }
                    }
                }.padding(INSET)
            ) { for (x in tabs) TabSlot(x, SlesColors.TextPrimary, FontWeight.Bold, Modifier.weight(1f)) }
        }
    }
}

private val INSET = 4.dp

@Composable
internal fun barHeight() = with(LocalDensity.current) { maxOf(62.dp, 41.dp + 14.sp.toDp()) }

@Composable
private fun TabSlot(tab: Tab, color: Color, weight: FontWeight, modifier: Modifier) {
    val narrow = LocalConfiguration.current.screenWidthDp < 360
    val compact = LocalDensity.current.fontScale > 1.2f
    val (icon, label) = when (tab) {
        Tab.Live -> Glyph.Scan to t("Live", "Live")
        Tab.Draft -> Glyph.Swords to t("Draften", "Draft")
        Tab.Overlay -> Glyph.Layers to t("Overlay", "Overlay")
        Tab.History -> Glyph.History to if (compact) t("Zuletzt", "Recent") else t("Verlauf", "History")
        Tab.Me -> Glyph.Person to t("Ich", "Me")
        Tab.Settings -> Glyph.Sliders to if (compact) t("Optionen", "Options") else t("Einstellungen", "Settings")
    }
    Column(modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        GlyphIcon(icon, 21.dp, color)
        Text(label, color = color, fontSize = if (narrow) 10.sp else 11.sp, lineHeight = 14.sp, letterSpacing = if (narrow) (-0.3).sp else 0.sp,
            fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
