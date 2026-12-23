package com.slesdrafts.slengine.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slesdrafts.slengine.model.OverlayStyle

/** Every look of the floating window with a small sketch of where it lies on the draft. */
@Composable
fun OverlayStylePicker(selected: OverlayStyle, onSelect: (OverlayStyle) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OverlayStyle.entries.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { s ->
                    val on = s == selected
                    val shape = RoundedCornerShape(11.dp)
                    Column(
                        Modifier.weight(1f).clip(shape).background(if (on) SlesColors.TextPrimary else SlesColors.SurfaceElevated)
                            .border(1.dp, if (on) Color.Transparent else SlesColors.Hairline, shape)
                            .clickable(role = Role.RadioButton) { onSelect(s) }.padding(5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Canvas(Modifier.fillMaxWidth().aspectRatio(865f / 399f).clip(RoundedCornerShape(7.dp)).background(Color(0xFF26262B))) { sketch(s) }
                        Text(t(s.labelDe, s.labelEn), color = if (on) Color.Black else SlesColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp, bottom = 2.dp))
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Coordinates of a phone in landscape: 865 x 399. */
private fun DrawScope.sketch(s: OverlayStyle) {
    val k = size.width / 865f
    fun box(x: Int, y: Int, w: Int, h: Int, c: Color, r: Float = 14f) = drawRoundRect(c, Offset(x * k, y * k), Size(w * k, h * k), CornerRadius(r * k))
    fun slant(x: Int, y: Int, w: Int, h: Int, c: Color) = drawPath(Path().apply {
        val d = h * .21f
        moveTo((x + d) * k, y * k); lineTo((x + w + d) * k, y * k); lineTo((x + w) * k, (y + h) * k); lineTo(x * k, (y + h) * k); close()
    }, c)
    val dim = Color(0xFF3A3A41)
    val blue = Color(0xFF5B9BFF)
    val red = Color(0xFFFF6B81)
    val green = Color(0xFF3ECF8E)
    val white = Color(0xFFFAFAFA)
    val ink = Color(0xFF050506)
    for (i in 0..2) { box(30, 52 + i * 74, 250, 66, Color(0xFF2B4470)); box(60 + i * 72, 300, 60, 62, Color(0xFF70323E)) }
    for (i in 0..6) for (j in 0..3) box(350 + i * 72, 68 + j * 78, 62, 66, dim, 8f)
    when (s) {
        OverlayStyle.KLASSISCH -> { box(420, 14, 430, 236, ink, 18f); box(436, 70, 190, 78, dim); box(436, 158, 190, 78, dim); box(640, 70, 194, 100, white); box(640, 180, 194, 56, dim) }
        OverlayStyle.UEBERTRAGUNG -> { slant(300, 288, 700, 111, ink); slant(326, 254, 150, 34, white); slant(310, 296, 90, 103, blue); slant(410, 296, 120, 103, white); slant(545, 320, 110, 50, green); slant(680, 296, 300, 48, dim); slant(680, 350, 300, 48, dim) }
        OverlayStyle.KARTEN -> { box(548, 180, 305, 208, ink, 18f); box(560, 194, 105, 180, white); box(676, 220, 78, 154, blue); box(764, 280, 44, 94, dim); box(818, 180, 35, 70, white, 8f) }
        OverlayStyle.INSEL -> { box(500, 34, 354, 56, ink, 20f); box(500, 0, 126, 112, ink, 20f); box(512, 14, 100, 80, white); box(642, 48, 70, 28, green); box(730, 46, 34, 34, red, 17f); box(780, 46, 34, 34, dim) }
        OverlayStyle.SOCKEL -> { box(300, 346, 552, 50, ink, 18f); box(300, 310, 150, 86, ink, 20f); box(314, 322, 122, 62, white); box(466, 356, 84, 30, green); box(660, 354, 34, 34, red, 17f); box(720, 354, 34, 34, dim); box(780, 354, 34, 34, dim) }
        OverlayStyle.FUGE -> { box(292, 54, 52, 336, ink, 16f); box(292, 104, 190, 100, ink, 18f); box(300, 114, 36, 80, white, 9f); box(360, 130, 100, 44, green); box(302, 224, 32, 32, red, 16f); box(302, 280, 32, 32, dim, 9f); box(302, 334, 32, 32, dim, 9f) }
        OverlayStyle.SPIEL -> { box(2, 66, 28, 40, green, 8f); box(2, 140, 28, 40, white, 8f); box(118, 212, 150, 50, ink); box(124, 218, 40, 38, white, 8f); box(176, 226, 78, 22, green, 6f); box(120, 270, 44, 26, blue, 5f); box(166, 270, 36, 26, red, 5f); box(292, 340, 50, 50, ink, 25f); box(302, 350, 30, 30, white, 15f); box(760, 230, 100, 44, ink); box(760, 282, 100, 44, ink) }
    }
}

/** Size of the chosen look; a running window follows at once. */
@Composable
fun OverlaySize(style: OverlayStyle) {
    val prefs = LocalContext.current.getSharedPreferences("slengine_hud", Context.MODE_PRIVATE)
    var v by remember(style) { mutableFloatStateOf(prefs.getFloat(style.scaleKey, style.defaultScale)) }
    val label = t("Größe", "Size")
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, fontSize = 15.sp)
        Slider(
            v, { v = it }, Modifier.weight(1f).semantics { contentDescription = label },
            valueRange = OverlayStyle.MIN_SCALE..OverlayStyle.MAX_SCALE,
            onValueChangeFinished = { prefs.edit().putFloat(style.scaleKey, v).apply() },
            colors = SliderDefaults.colors(thumbColor = SlesColors.TextPrimary, activeTrackColor = SlesColors.TextPrimary, inactiveTrackColor = SlesColors.Hairline),
        )
        Text("${Math.round(v * 100)} %", color = SlesColors.TextSecondary, fontSize = 13.sp)
    }
}
