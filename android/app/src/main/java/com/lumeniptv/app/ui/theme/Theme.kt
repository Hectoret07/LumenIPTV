package com.lumeniptv.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Exact Cinema Glass Palette matching LumenIPTV PC
object LumenColors {
    val Void = Color(0xFF06080D)
    val Rail = Color(0xFF0A0D15)
    val Drawer = Color(0xFF0D111B)
    val Surface = Color(0xFF141A28)
    val SurfaceElevated = Color(0xFF1C2436)
    val ActiveTint = Color(0xFF112A3E)

    val Accent = Color(0xFF38BDF8)
    val AccentIndigo = Color(0xFF6366F1)
    val Gold = Color(0xFFFBBF24)
    val LiveRose = Color(0xFFF43F5E)
    val Emerald = Color(0xFF10B981)

    val TextPrimary = Color(0xFFF4F7FC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextDim = Color(0xFF5E6C84)

    val Hairline = Color(0xFF1C2434)
    val HairlineStrong = Color(0xFF2C384E)
}

private val LumenDarkColorScheme = darkColorScheme(
    primary = LumenColors.Accent,
    onPrimary = LumenColors.Void,
    secondary = LumenColors.AccentIndigo,
    onSecondary = Color.White,
    background = LumenColors.Void,
    onBackground = LumenColors.TextPrimary,
    surface = LumenColors.Drawer,
    onSurface = LumenColors.TextPrimary,
    surfaceVariant = LumenColors.Surface,
    onSurfaceVariant = LumenColors.TextSecondary,
    outline = LumenColors.HairlineStrong,
    error = LumenColors.LiveRose,
    onError = Color.White
)

@Composable
fun LumenIptvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LumenDarkColorScheme,
        content = content
    )
}
