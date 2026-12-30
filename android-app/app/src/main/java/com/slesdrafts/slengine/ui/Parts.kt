package com.slesdrafts.slengine.ui

import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import coil.compose.AsyncImage
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.PickGrade

/** Own icons as SVG paths on a 24x24 grid (no emoji, no symbol characters). */
enum class Glyph(val d: String, val filled: Boolean = false) {
    Camera("M4 8.5A2 2 0 0 1 6 6.5H8L9.5 4.5H14.5L16 6.5H18A2 2 0 0 1 20 8.5V17A2 2 0 0 1 18 19H6A2 2 0 0 1 4 17ZM12 9.4A3.1 3.1 0 1 0 12 15.6A3.1 3.1 0 1 0 12 9.4Z"),
    Play("M8 5.5L18 12L8 18.5Z", true),
    Reload("M19 12A7 7 0 1 1 16.6 6.7M17 3.6V7.2H13.4"),
    Undo("M8.5 5L4.5 9L8.5 13M4.5 9H14A5 5 0 0 1 14 19H9"),
    History("M12 7.5V12L15 14M4.5 12A7.5 7.5 0 1 0 7 6.4M4.5 4.5V8H8"),
    Person("M12 4.5A3.7 3.7 0 1 0 12 11.9A3.7 3.7 0 1 0 12 4.5ZM5 20C5.4 16.6 8.2 14.8 12 14.8C15.8 14.8 18.6 16.6 19 20"),
    Sliders("M4 8H12M18 8H20M4 16H6M12 16H20M15 5.7A2.3 2.3 0 1 0 15 10.3A2.3 2.3 0 1 0 15 5.7ZM9 13.7A2.3 2.3 0 1 0 9 18.3A2.3 2.3 0 1 0 9 13.7Z"),
    Hand("M8 13V6.5A1.4 1.4 0 0 1 10.8 6.5V11M10.8 11V5A1.4 1.4 0 0 1 13.6 5V11M13.6 11V6.5A1.4 1.4 0 0 1 16.4 6.5V12M16.4 12V9.5A1.3 1.3 0 0 1 19 9.5V14.5C19 18 16.6 20.5 13 20.5C10 20.5 8.6 19 7.3 17L4.8 13.2C4 11.9 5.8 10.8 6.8 12L8 13.4"),
    Search("M10.8 4.5A6.3 6.3 0 1 0 10.8 17.1A6.3 6.3 0 1 0 10.8 4.5ZM15.4 15.4L20 20"),
    Layers("M12 4L20.5 8.5L12 13L3.5 8.5ZM4 12.5L12 16.8L20 12.5M4 16.3L12 20.6L20 16.3"),
    Down("M6 9.5L12 15.5L18 9.5"),
    Close("M6 6L18 18M18 6L6 18"),
    Share("M12 15V4M8 7.5L12 3.8L16 7.5M5 13V18A2 2 0 0 0 7 20H17A2 2 0 0 0 19 18V13"),
    Crown("M4 8L8 11.5L12 5.5L16 11.5L20 8L18.3 18H5.7Z", true),
    Warn("M12 4.5L21 19.5H3Z", true),
    Heart("M12 19.5C6.5 15.8 4 13.2 4 9.8C4 6 8.6 4.2 12 7.5C15.4 4.2 20 6 20 9.8C20 13.2 17.5 15.8 12 19.5Z", true),
    HeartLine("M12 19.5C6.5 15.8 4 13.2 4 9.8C4 6 8.6 4.2 12 7.5C15.4 4.2 20 6 20 9.8C20 13.2 17.5 15.8 12 19.5Z"),
    Check("M5 12.5L10 17.5L19 7"),
    Trash("M5 7H19M9.5 7V4.5H14.5V7M7 7L7.8 19.5H16.2L17 7"),
    Swords("M9.2 14.8L20 4H16.6L7 13.6M14.8 14.8L4 4H7.4L17 13.6M5 12.6L11.4 19M7.2 16.8L4 20M19 12.6L12.6 19M16.8 16.8L20 20"),
    Monitor("M5 5H19A1.5 1.5 0 0 1 20.5 6.5V14.5A1.5 1.5 0 0 1 19 16H5A1.5 1.5 0 0 1 3.5 14.5V6.5A1.5 1.5 0 0 1 5 5ZM9 20H15M12 16V20"),
    Eye("M2.5 12C5 7.5 8.3 5.5 12 5.5C15.7 5.5 19 7.5 21.5 12C19 16.5 15.7 18.5 12 18.5C8.3 18.5 5 16.5 2.5 12ZM12 9.2A2.8 2.8 0 1 0 12 14.8A2.8 2.8 0 1 0 12 9.2Z"),
    EyeOff("M2.5 12C5 7.5 8.3 5.5 12 5.5C15.7 5.5 19 7.5 21.5 12C19 16.5 15.7 18.5 12 18.5C8.3 18.5 5 16.5 2.5 12ZM5 19L19 5"),
    Plus("M12 5V19M5 12H19"),
    Minus("M5 12H19"),
    Swap("M4 8.5H18M14.5 5L18 8.5L14.5 12M20 15.5H6M9.5 12L6 15.5L9.5 19"),
    Lock("M6.5 11H17.5V20H6.5ZM8.5 11V8A3.5 3.5 0 0 1 15.5 8V11"),
    Scan("M4 9V6A2 2 0 0 1 6 4H9M15 4H18A2 2 0 0 1 20 6V9M20 15V18A2 2 0 0 1 18 20H15M9 20H6A2 2 0 0 1 4 18V15M8 12H16"),
    Next("M4 12H19M13 6L19 12L13 18"),
    Grow("M14 4H20V10M20 4L13.5 10.5M10 20H4V14M4 20L10.5 13.5"),
    Shrink("M20 10H14V4M14 10L20.5 3.5M4 14H10V20M10 14L3.5 20.5"),
    Star("M12 3.8L14.5 9L20.2 9.8L16.1 13.8L17.1 19.5L12 16.8L6.9 19.5L7.9 13.8L3.8 9.8L9.5 9Z"),
    Download("M12 4V15M8 11.5L12 15.2L16 11.5M5 19.5H19"),
    Link("M9.5 14.5L14.5 9.5M11 7L13 5A4 4 0 0 1 19 11L17 13M13 17L11 19A4 4 0 0 1 5 13L7 11"),
    Globe("M12 4A8 8 0 1 0 12 20A8 8 0 1 0 12 4ZM4 12H20M12 4C8.6 8.4 8.6 15.6 12 20M12 4C15.4 8.4 15.4 15.6 12 20"),
    Help("M12 4A8 8 0 1 0 12 20A8 8 0 1 0 12 4ZM9.6 9.8A2.4 2.4 0 1 1 13.2 11.9C12.3 12.4 12 12.8 12 13.6M12 16.4V16.5"),
    Bell("M6 16.5V11A6 6 0 0 1 18 11V16.5L19.5 18.5H4.5ZM10 21H14M12 3V5"),
    Ban("M12 4.5A7.5 7.5 0 1 0 12 19.5A7.5 7.5 0 1 0 12 4.5ZM6.8 6.8L17.2 17.2")
}

@Composable
fun GlyphIcon(g: Glyph, size: Dp = 20.dp, tint: Color = SlesColors.TextPrimary, modifier: Modifier = Modifier) {
    val path = remember(g) { PathParser().parsePathString(g.d).toPath() }
    val mirror = g == Glyph.Next && LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier.size(size).then(if (mirror) Modifier.scale(-1f, 1f) else Modifier)) {
        scale(this.size.width / 24f, Offset.Zero) {
            if (g.filled) drawPath(path, tint)
            else drawPath(path, tint, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Grade icon in a small square, the solid colour only for the best grades (website `NOTE_P`). */
@Composable
fun GradeIcon(grade: PickGrade, size: Dp = 18.dp) {
    val path = remember(grade) { PathParser().parsePathString(grade.icon).toPath() }
    val c = Color(grade.colorHex)
    val solid = grade == PickGrade.BRILL || grade == PickGrade.BEST
    Canvas(Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(if (solid) c else c.copy(alpha = 0.18f))) {
        val ink = if (solid) Color.Black else c
        scale(this.size.width / 12f, Offset.Zero) {
            scale(0.78f, Offset(6f, 6f)) {
                if (grade.stroked) drawPath(path, ink, style = Stroke(2f, cap = StrokeCap.Round)) else drawPath(path, ink)
            }
        }
    }
}

@Composable
fun BrawlerPortrait(
    brawlerKey: String,
    modifier: Modifier = Modifier,
    size: Dp? = null,
    corner: Dp = 12.dp,
    borderColor: Color = SlesColors.Hairline,
    borderWidth: Dp = 1.dp,
    banned: Boolean = false,
    dim: Boolean = false
) {
    val url = remember(brawlerKey) { BrawlerCatalog.portraitUrl(brawlerKey) }
    val initials = remember(brawlerKey) { BrawlerCatalog.displayName(brawlerKey).take(2).uppercase() }
    val shape = RoundedCornerShape(corner)
    BoxWithConstraints(
        modifier = modifier
            .then(if (size != null) Modifier.size(size) else Modifier.fillMaxWidth().aspectRatio(1f))
            .alpha(if (dim) 0.3f else 1f)
            .clip(shape)
            .background(SlesColors.SurfaceElevated)
            .semantics { contentDescription = BrawlerCatalog.displayName(brawlerKey) },
        contentAlignment = Alignment.Center
    ) {
        Text(initials, color = SlesColors.TextMuted, fontSize = (maxWidth.value * 0.3f).sp, fontWeight = FontWeight.Bold)
        if (url != null) AsyncImage(url, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (banned) Canvas(Modifier.fillMaxSize()) {
            drawRect(Color.Black.copy(alpha = 0.35f))
            val w = this.size.width
            drawLine(SlesColors.Red, Offset(w * 0.12f, w * 0.88f), Offset(w * 0.88f, w * 0.12f), (w * 0.06f).coerceAtLeast(2.dp.toPx()), StrokeCap.Round)
        }
        Box(Modifier.fillMaxSize().border(borderWidth, borderColor, shape))
    }
}

private const val S_PATH = "M16.8 6.6H9.6A2.9 2.9 0 0 0 9.6 12.4H14.4A2.9 2.9 0 0 1 14.4 18.2H7.2"
private const val S_SHORT = "M11.9 6.6H9.6A2.9 2.9 0 0 0 9.6 12.4H14.4A2.9 2.9 0 0 1 14.4 18.2H7.2"

@Composable
internal fun SMark(size: Dp, slengine: Boolean) {
    val path = remember(slengine) { PathParser().parsePathString(if (slengine) S_SHORT else S_PATH).toPath() }
    Canvas(Modifier.size(size)) {
        scale(this.size.width / 24f, Offset.Zero) {
            drawPath(path, SlesColors.TextPrimary, style = Stroke(2.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (slengine) drawCircle(SlesColors.Green, 2.15f, Offset(17f, 6.6f))
        }
    }
}

internal val LogoColors = listOf(Color(0xFF3ECF8E), Color(0xFF5B9DFF), Color(0xFFA78BFA), Color(0xFFFB923C), Color(0xFFFF6B81), Color(0xFF3ECF8E))

/** The snowflake of Slengine Frost, by Articuno227; the same as its icon. */
private const val FROST_PATH = "M54 27V81 M30.6 40.5L77.4 67.5 M30.6 67.5L77.4 40.5 M47 34L54 41L61 34 M47 74L54 67L61 74 M33 49L42 48L38 39 M70 69L66 60L75 59 M33 59L42 60L38 69 M70 39L66 48L75 49"

@Composable
internal fun Snowflake(size: Dp) {
    val flake = remember { PathParser().parsePathString(FROST_PATH).toPath() }
    val accent = androidx.compose.material3.MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(size)) {
        scale(this.size.width / 108f, Offset.Zero) { drawPath(flake, accent, style = Stroke(4.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    }
}

/** Website logo: white S on black with the coloured ring. */
@Composable
fun Logo(size: Dp) {
    if (com.slesdrafts.slengine.model.Edition.FROST) {
        val edge = RoundedCornerShape(size * 0.28f)
        Box(Modifier.size(size).clip(edge).background(Color(0xFF143147)).border(1.dp, androidx.compose.material3.MaterialTheme.colorScheme.primary, edge), contentAlignment = Alignment.Center) { Snowflake(size * 0.85f) }
        return
    }
    val shape = RoundedCornerShape(size * 0.28f)
    val ring = Brush.sweepGradient(LogoColors)
    Box(Modifier.size(size).clip(shape).background(Color.Black).border(1.6.dp, ring, shape), contentAlignment = Alignment.Center) { SMark(size * 0.72f, false) }
}

/** Slengine mark (website Build 895): the S that ends in the next pick. */
@Composable
fun SlengineMark(size: Dp) {
    val shape = RoundedCornerShape(size * 0.26f)
    Box(Modifier.size(size).clip(shape).background(Color(0xFF141414)).border(1.dp, Color(0xFF3A3A3C), shape), contentAlignment = Alignment.Center) { SMark(size * 0.84f, true) }
}

/** Bundled PNG from `assets/official` (ranks, modes, roles, logo). */
@Composable
fun OfficialImage(name: String, size: Dp, modifier: Modifier = Modifier) {
    AsyncImage("file:///android_asset/official/$name.png", null, contentScale = ContentScale.Fit, modifier = modifier.size(size))
}

fun Modifier.dashedBorder(color: Color, corner: Dp): Modifier = drawBehind {
    drawRoundRect(
        color, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
        cornerRadius = CornerRadius(corner.toPx())
    )
}

@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 16.dp, gap: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(SlesColors.Surface)
            .border(1.dp, SlesColors.Hairline, RoundedCornerShape(22.dp)).padding(padding),
        verticalArrangement = Arrangement.spacedBy(gap), content = content
    )
}

/** Open group on the page: no box, only its content and the space around it. */
@Composable
fun Section(modifier: Modifier = Modifier, gap: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(gap), content = content)

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, fontSize = 22.sp, lineHeight = 26.sp, letterSpacing = (-0.7).sp, fontWeight = FontWeight.Bold, modifier = modifier)

/** Lets a picture reach both edges of the page although the page has a side margin. */
fun Modifier.bleed(margin: Dp): Modifier = layout { m, c ->
    val extra = (margin * 2).roundToPx()
    val p = m.measure(c.copy(minWidth = c.maxWidth + extra, maxWidth = c.maxWidth + extra))
    layout(c.maxWidth, p.height) { p.place(-extra / 2, 0) }
}

/** Room the floating bar takes at the end of a page. */
@Composable
fun isWide() = LocalConfiguration.current.screenWidthDp >= 900

@Composable
fun barSpace(): Dp = barHeight() + 34.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

@Composable
fun Hairline(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(SlesColors.Hairline))

/** Small spaced caps label. */
@Composable
fun Caps(text: String, color: Color = SlesColors.TextMuted, modifier: Modifier = Modifier) =
    Text(text, color = color, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)

@Composable
fun ActionButton(
    text: String, modifier: Modifier = Modifier, icon: Glyph? = null, primary: Boolean = false,
    enabled: Boolean = true, height: Dp = 48.dp, onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val ink = if (primary) MaterialTheme.colorScheme.onPrimary else SlesColors.TextPrimary
    Row(
        modifier.alpha(if (enabled) 1f else 0.45f).heightIn(min = height).clip(shape)
            .background(if (primary) MaterialTheme.colorScheme.primary else SlesColors.SurfaceElevated)
            .then(if (primary) Modifier else Modifier.border(BorderStroke(1.dp, SlesColors.HairlineStrong), shape))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally)
    ) {
        if (icon != null) GlyphIcon(icon, 18.dp, ink)
        Text(text, color = ink, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
fun SquareButton(icon: Glyph, label: String, white: Boolean = false, tint: Color? = null, size: Dp = 40.dp, round: Boolean = false, onClick: () -> Unit) {
    val shape = if (round) CircleShape else RoundedCornerShape(12.dp)
    Box(
        Modifier.size(size).clip(shape).background(if (white) SlesColors.TextPrimary else SlesColors.SurfaceElevated)
            .border(1.dp, if (white) Color.Transparent else SlesColors.Hairline, shape)
            .clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) { GlyphIcon(icon, size * 0.46f, tint ?: if (white) Color.Black else SlesColors.TextPrimary) }
}

/** Segmented control: the chosen part is lighter, never coloured. */
@Composable
fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, height: Dp = 48.dp, onSelect: (Int) -> Unit) {
    Row(
        modifier.selectableGroup().height(IntrinsicSize.Min).clip(RoundedCornerShape(13.dp)).border(1.dp, SlesColors.HairlineStrong, RoundedCornerShape(13.dp)),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEachIndexed { i, o ->
            Box(
                Modifier.weight(1f).fillMaxHeight().heightIn(min = height)
                    .selectable(i == selected, role = Role.RadioButton) { onSelect(i) }
                    .padding(4.dp).clip(RoundedCornerShape(9.dp))
                    .background(if (i == selected) Color(0xFF2A2A2A) else Color.Transparent),
                contentAlignment = Alignment.Center
            ) {
                Text(o, Modifier.padding(4.dp), color = if (i == selected) SlesColors.TextPrimary else SlesColors.TextSecondary,
                    fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
fun Pill(text: String, selected: Boolean, modifier: Modifier = Modifier, icon: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(11.dp)
    Row(
        modifier.heightIn(min = 38.dp).clip(shape).background(if (selected) SlesColors.TextPrimary else SlesColors.SurfaceElevated)
            .border(1.dp, if (selected) Color.Transparent else SlesColors.Hairline, shape)
            .clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
    ) {
        icon?.invoke()
        Text(text, color = if (selected) Color.Black else SlesColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
fun SearchField(
    value: String, hint: String, modifier: Modifier = Modifier, leading: Glyph? = Glyph.Search,
    /** Capitals, no autocorrection: for a player tag. */
    code: Boolean = false, onDone: (() -> Unit)? = null, onChange: (String) -> Unit
) {
    val shape = RoundedCornerShape(13.dp)
    BasicTextField(
        value, onChange, singleLine = true,
        keyboardOptions = if (code) KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Go) else KeyboardOptions.Default,
        keyboardActions = KeyboardActions(onGo = { onDone?.invoke() }), cursorBrush = SolidColor(SlesColors.TextPrimary),
        textStyle = LocalTextStyle.current.copy(color = SlesColors.TextPrimary, fontSize = 15.sp),
        modifier = modifier.height(46.dp).clip(shape).background(SlesColors.SurfaceElevated).border(1.dp, SlesColors.Hairline, shape),
        decorationBox = { inner ->
            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (leading != null) GlyphIcon(leading, 18.dp, SlesColors.TextMuted)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(hint, color = SlesColors.TextMuted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            }
        }
    )
}

@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Toggle(checked)
    }
}

@Composable
fun Toggle(checked: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier.size(44.dp, 26.dp).clip(CircleShape).background(if (checked) SlesColors.TextPrimary else Color(0xFF2A2A2A)).padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) { Box(Modifier.size(20.dp).clip(CircleShape).background(if (checked) Color.Black else SlesColors.TextSecondary)) }
}

/** Bottom sheet inside the same window. [scrolls] = the content scrolls on its own. */
@Composable
fun Sheet(title: String, onDismiss: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onDismiss)
    val none = remember { MutableInteractionSource() }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)).clickable(none, null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        Column(
            Modifier.fillMaxWidth().heightIn(max = maxHeight * 0.9f).clip(shape).background(SlesColors.Surface)
                .border(1.dp, SlesColors.HairlineStrong, shape).clickable(none, null) {}
                .navigationBarsPadding().imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp, modifier = Modifier.weight(1f))
                trailing()
                SquareButton(Glyph.Close, t("Schließen", "Close"), size = 36.dp, onClick = onDismiss)
            }
            content()
        }
    }
}
