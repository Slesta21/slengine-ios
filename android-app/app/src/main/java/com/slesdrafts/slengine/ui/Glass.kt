package com.slesdrafts.slengine.ui

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/*
 * Liquid Glass, ported from Songlass (Commander Chara) without its libraries.
 * Android 13+: blur, lens and light. Android 12: blur. Older, or drawn without the GPU: a solid bar.
 */

/** The page behind the glass, recorded while it draws. */
@Stable
class GlassSource(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberGlassSource(): GlassSource {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassSource(layer) }
}

fun Modifier.glassSource(source: GlassSource): Modifier = onGloballyPositioned { source.origin = it.positionInRoot() }.drawWithContent {
    if (!canBlur()) { drawContent(); return@drawWithContent }
    source.layer.record {
        drawRect(SlesColors.Background)
        this@drawWithContent.drawContent()
    }
    drawLayer(source.layer)
}

internal fun DrawScope.canBlur() = Build.VERSION.SDK_INT >= 31 && drawContext.canvas.nativeCanvas.isHardwareAccelerated

/** Room around the capsule for blur, lens and shadow. */
private val Pad = 28.dp

/** Paints the glass vessel and the lens over the selected tab. One per bar. */
@Stable
internal class GlassPainter(private val vessel: GraphicsLayer, private val lens: GraphicsLayer) {
    private val vesselShader = if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(VESSEL) }.getOrNull() else null
    private val lensShader = if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(LENS) }.getOrNull() else null
    private var vesselSize = Size.Unspecified

    private fun DrawScope.padded() = (Pad.toPx() * 2).let { IntSize((size.width + it).roundToInt(), (size.height + it).roundToInt()) }

    fun DrawScope.drawVessel(source: GlassSource, at: Offset) {
        if (!canBlur()) return drawSolid()
        val pad = Pad.toPx()
        vessel.record(size = padded()) { page(source, at, pad) }
        if (vesselSize != size) {
            vesselSize = size
            if (Build.VERSION.SDK_INT >= 31) vessel.renderEffect = vesselEffect(pad).asComposeRenderEffect()
        }
        if (vesselShader != null) translate(-pad, -pad) { drawLayer(vessel) }
        else {
            val shape = capsule(Rect(Offset.Zero, size))
            clipPath(shape) {
                translate(-pad, -pad) { drawLayer(vessel) }
                drawRect(TINT)
            }
            drawPath(shape, RIM, style = Stroke(0.8.dp.toPx()))
        }
    }

    private fun DrawScope.page(source: GlassSource, at: Offset, pad: Float) {
        val from = source.origin - at
        translate(from.x + pad, from.y + pad) { drawLayer(source.layer) }
    }

    private fun DrawScope.drawSolid() {
        val shape = capsule(Rect(Offset.Zero, size))
        drawPath(shape, SlesColors.SurfaceElevated)
        drawPath(shape, SlesColors.HairlineStrong, style = Stroke(1.dp.toPx()))
    }

    @RequiresApi(31)
    private fun DrawScope.vesselEffect(pad: Float): RenderEffect {
        val radius = 9.dp.toPx()
        val blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
        val soft = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.28f) }), blur)
        if (Build.VERSION.SDK_INT < 33 || vesselShader == null) return soft
        vesselShader.setFloatUniform("origin", pad, pad)
        vesselShader.setFloatUniform("size", size.width, size.height)
        vesselShader.setFloatUniform("px", density)
        return RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(vesselShader, "content"), soft)
    }

    /** [ink] draws the icons in their selected colour; only the part under [pill] shows. */
    fun DrawScope.drawPill(source: GlassSource, at: Offset, pill: Rect, lift: Float, ink: DrawScope.() -> Unit) {
        val fill = Color.White.copy(alpha = 0.13f)
        if (Build.VERSION.SDK_INT < 33 || lensShader == null || !canBlur()) {
            val shape = capsule(pill)
            clipPath(shape) {
                drawVessel(source, at)
                drawRect(fill)
                ink()
            }
            return
        }
        val pad = Pad.toPx()
        lens.record(size = padded()) {
            page(source, at, pad)
            drawLayer(vessel)
            translate(pad, pad) { ink() }
        }
        lensShader.setFloatUniform("lens", pill.center.x + pad, pill.center.y + pad, pill.width / 2f, pill.height / 2f)
        lensShader.setFloatUniform("lift", lift)
        lensShader.setFloatUniform("px", density)
        lens.renderEffect = RenderEffect.createRuntimeShaderEffect(lensShader, "content").asComposeRenderEffect()
        translate(-pad, -pad) { drawLayer(lens) }
    }

    private fun capsule(r: Rect) = Path().apply { addRoundRect(RoundRect(r, CornerRadius(r.height / 2f))) }

    private companion object {
        val TINT = Color(0x99222225)
        val RIM = Brush.verticalGradient(0f to Color(0x75FFFFFF), 0.3f to Color(0x12FFFFFF), 0.7f to Color(0x12FFFFFF), 1f to Color(0x3DFFFFFF))

        /** Distance and outward direction of a capsule, and the light on its rim: bright from the top left, a weaker bounce opposite. */
        const val SHAPE = """
            float3 capsule(float2 p, float2 h) {
                float r = min(h.x, h.y);
                float2 q = p - clamp(p, -(h - r), h - r);
                float l = length(q);
                return float3(l - r, q / max(l, 0.001));
            }
            float bend(float depth, float height) {
                float t = clamp(1.0 - depth / max(height, 0.001), 0.0, 1.0);
                return 1.0 - sqrt(max(1.0 - t * t, 0.0));
            }
            float rim(float depth, float2 n, float2 p, float2 h, float px) {
                float toward = dot(n, float2(-0.4103647, -0.9119215));
                float along = p.x / max(h.x, 1.0);
                float lit = pow(max(toward, 0.0), 1.6) * mix(1.0, 0.45, smoothstep(-0.7, 0.9, along));
                float bounce = pow(max(-toward, 0.0), 2.2) * mix(0.2, 0.55, smoothstep(-0.9, 0.7, along));
                float line = smoothstep(0.0, 0.5 * px, depth) * (1.0 - smoothstep(0.7 * px, 1.5 * px, depth));
                float glow = 1.0 - smoothstep(0.0, 7.0 * px, depth);
                return (0.07 + 0.62 * (lit + bounce)) * line + 0.07 * (lit + bounce) * glow * glow;
            }
        """

        const val VESSEL = """
            uniform shader content;
            uniform float2 origin;
            uniform float2 size;
            uniform float px;
            $SHAPE
            half4 main(float2 at) {
                float2 h = size * 0.5;
                float2 p = at - origin - h;
                float3 c = capsule(p, h);
                float depth = -c.x;
                float cover = clamp(depth + 0.5, 0.0, 1.0);
                float3 under = capsule(p - float2(0.0, 4.0 * px), h);
                float fall = 1.0 - smoothstep(-6.0 * px, 18.0 * px, under.x);
                float shadow = 0.38 * fall * fall * (1.0 - cover);
                if (cover <= 0.0) return half4(0.0, 0.0, 0.0, half(shadow));
                float2 from = at - c.yz * bend(max(depth, 0.0), 16.0 * px) * 15.0 * px;
                float3 rgb = mix(content.eval(from).rgb, float3(0.133, 0.133, 0.145), 0.52);
                rgb += 0.035 * (1.0 - smoothstep(-h.y, 0.0, p.y));
                rgb += rim(max(depth, 0.0), c.yz, p, h, px);
                return half4(half3(clamp(rgb, 0.0, 1.0) * cover), half(cover + shadow));
            }
        """

        const val LENS = """
            uniform shader content;
            uniform float4 lens;
            uniform float lift;
            uniform float px;
            $SHAPE
            half4 main(float2 at) {
                float2 h = lens.zw;
                float2 p = at - lens.xy;
                float3 c = capsule(p, h);
                float depth = -c.x;
                float cover = clamp(depth + 0.5, 0.0, 1.0);
                if (cover <= 0.0) return half4(0.0);
                float b = bend(max(depth, 0.0), 14.0 * px) * lift;
                float2 from = lens.xy + p / (1.0 + 0.08 * lift) - c.yz * b * 18.0 * px;
                float2 split = c.yz * b * 1.4 * px;
                float3 rgb = float3(content.eval(from + split).r, content.eval(from).g, content.eval(from - split).b);
                rgb = mix(rgb, float3(1.0), mix(0.13, 0.05, lift));
                rgb += rim(max(depth, 0.0), c.yz, p, h, px) * mix(0.35, 1.15, lift);
                return half4(half3(clamp(rgb, 0.0, 1.0) * cover), half(cover));
            }
        """
    }
}

@Composable
internal fun rememberGlassPainter(): GlassPainter {
    val a = rememberGraphicsLayer()
    val b = rememberGraphicsLayer()
    return remember(a, b) { GlassPainter(a, b) }
}
