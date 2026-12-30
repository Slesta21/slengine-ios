package com.slesdrafts.slengine.ui

import com.slesdrafts.slengine.model.Edition
import com.slesdrafts.slengine.model.L
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import android.content.Context
import android.os.Build
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.slesdrafts.slengine.R

/** "Klar" colours, identical to the website and iOS `SlesdraftsTheme`. Colour is for data only. Slengine Frost: navy and ice, chosen by Articuno227. */
object SlesColors {
    val Background = Color(if (Edition.FROST) 0xFF07111D else 0xFF000000)
    val Surface = Color(if (Edition.FROST) 0xFF0E1C2A else 0xFF0C0C0C)
    val SurfaceElevated = Color(if (Edition.FROST) 0xFF162838 else 0xFF161616)
    val Hairline = Color(if (Edition.FROST) 0x26A6D5E8 else 0x1AFFFFFF)
    val HairlineStrong = Color(if (Edition.FROST) 0x48A6D5E8 else 0x2EFFFFFF)
    val Blue = Color(0xFF5B9DFF)
    val Red = Color(0xFFFF6B81)
    val Green = Color(0xFF3ECF8E)
    val Yellow = Color(0xFFFFC94D)
    val Comfort = Color(0xFFF9A8D4)
    val TextPrimary = Color(if (Edition.FROST) 0xFFF0F8FC else 0xFFFAFAFA)
    val TextSecondary = Color(if (Edition.FROST) 0xFFAAC1D0 else 0xFFA1A1AA)
    val TextMuted = Color(if (Edition.FROST) 0xFF859BAB else 0xFF71717A)
}

val Inter = FontFamily(
    Font(R.font.inter_500, FontWeight.Medium),
    Font(R.font.inter_700, FontWeight.Bold),
    Font(R.font.inter_800, FontWeight.ExtraBold)
)

private val DarkScheme = darkColorScheme(
    primary = if (Edition.FROST) Color(0xFF81E5F7) else SlesColors.TextPrimary,
    secondary = SlesColors.TextSecondary,
    background = SlesColors.Background,
    surface = SlesColors.Surface,
    surfaceVariant = SlesColors.SurfaceElevated,
    onPrimary = Color.Black,
    onBackground = SlesColors.TextPrimary,
    onSurface = SlesColors.TextPrimary
)

/** Wallpaper accent affects the Compose app chrome only: game/grade colours and native HUD stay fixed. */
internal data class FrostAppearance(
    val supported: Boolean = false, val wallpaperAccent: Boolean = false,
    val onWallpaperAccent: (Boolean) -> Unit = {}
)

internal val LocalFrostAppearance = staticCompositionLocalOf { FrostAppearance() }

private const val FROST_APPEARANCE_PREFS = "frost_appearance"
private const val WALLPAPER_ACCENT = "wallpaper_accent"

internal fun supportsWallpaperAccent(allowed: Boolean, sdk: Int) = allowed && sdk >= Build.VERSION_CODES.S

/** WCAG contrast guard for an accent used as both text and a filled action background. */
internal fun accentContrast(a: Color, b: Color): Float {
    val first = a.luminance()
    val second = b.luminance()
    return (maxOf(first, second) + .05f) / (minOf(first, second) + .05f)
}

internal fun frostScheme(wallpaperAccent: Color?): ColorScheme {
    val candidate = wallpaperAccent ?: return DarkScheme
    if (candidate == Color.Unspecified || candidate.alpha != 1f) return DarkScheme
    val surfaces = listOf(SlesColors.Background, SlesColors.Surface, SlesColors.SurfaceElevated)
    if (surfaces.any { accentContrast(candidate, it) < 4.5f }) return DarkScheme
    val ink = if (accentContrast(candidate, Color.Black) >= accentContrast(candidate, Color.White)) Color.Black else Color.White
    return if (accentContrast(candidate, ink) < 4.5f) DarkScheme
    else DarkScheme.copy(primary = candidate, onPrimary = ink)
}

private val Base = TextStyle(
    fontFamily = Inter,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    letterSpacing = 0.sp,
    fontFeatureSettings = "tnum",
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)

val LocalEnglish = staticCompositionLocalOf { false }

/** Changing it rebuilds every text on the screen. */
val LocalLang = staticCompositionLocalOf { "de" }

/** German / English text. */
@Composable
fun t(de: String, en: String): String { LocalLang.current; return if (LocalEnglish.current) L(en) else de }

@Composable
fun SlengineTheme(
    english: Boolean = false, lang: String = if (english) "en" else "de",
    allowWallpaperAccent: Boolean = false, content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val supported = supportsWallpaperAccent(allowWallpaperAccent, Build.VERSION.SDK_INT)
    val prefs = remember(context, supported) {
        if (supported) context.getSharedPreferences(FROST_APPEARANCE_PREFS, Context.MODE_PRIVATE) else null
    }
    var wallpaper by remember(prefs) { mutableStateOf(prefs?.getBoolean(WALLPAPER_ACCENT, Edition.FROST) ?: false) }
    // Recomputed only for a configuration/palette preference change, never for draft frames.
    val scheme = remember(context, config, supported, wallpaper) {
        val accent = if (supported && wallpaper && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            runCatching { dynamicDarkColorScheme(context).primary }.getOrNull() else null
        frostScheme(accent)
    }
    val appearance = remember(supported, wallpaper, prefs) {
        FrostAppearance(supported, wallpaper) { selected ->
            if (supported && selected != wallpaper) {
                wallpaper = selected
                prefs?.edit()?.putBoolean(WALLPAPER_ACCENT, selected)?.apply()
            }
        }
    }
    CompositionLocalProvider(
        LocalEnglish provides english, LocalLang provides lang, LocalContentColor provides SlesColors.TextPrimary,
        LocalLayoutDirection provides if (lang == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr,
        LocalFrostAppearance provides appearance
    ) {
        MaterialTheme(colorScheme = scheme, typography = Typography(bodyLarge = Base, bodyMedium = Base, labelLarge = Base), content = content)
    }
}

/** On the Arabic pages (right to left) "+2.1" would turn into "2.1+": the invisible marks keep the sign in front. */
internal fun signFirst(number: String) = if (com.slesdrafts.slengine.model.SlesLang.current == "ar") "\u200E$number\u200E" else number

internal fun shownPoints(value: Double, english: Boolean) = signFirst(com.slesdrafts.slengine.model.formatPoints(value, english))
