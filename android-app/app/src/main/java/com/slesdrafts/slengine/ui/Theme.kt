package com.slesdrafts.slengine.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object SlesColors {
    val Background = Color(0xFF0A0A0B)
    val Surface = Color(0xFF131316)
    val SurfaceElevated = Color(0xFF1B1B20)
    val Hairline = Color(0x26FFFFFF)
    val Blue = Color(0xFF5B9DFF)
    val Red = Color(0xFFFF6B81)
    val Green = Color(0xFF3ECF8E)
    val Yellow = Color(0xFFF2C94C)
    val TextPrimary = Color(0xFFFAFAFA)
    val TextSecondary = Color(0xB8FFFFFF)
    val TextMuted = Color(0x70FFFFFF)
}

private val DarkScheme = darkColorScheme(
    primary = SlesColors.Blue,
    secondary = SlesColors.Green,
    tertiary = SlesColors.Yellow,
    background = SlesColors.Background,
    surface = SlesColors.Surface,
    surfaceVariant = SlesColors.SurfaceElevated,
    onPrimary = Color.Black,
    onBackground = SlesColors.TextPrimary,
    onSurface = SlesColors.TextPrimary
)

@Composable
fun SlengineTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        content = content
    )
}
