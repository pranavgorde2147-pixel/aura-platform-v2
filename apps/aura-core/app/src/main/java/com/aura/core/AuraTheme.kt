package com.aura.core

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AuraColors {
    // Pure OLED Black ChatGPT Theme
    val Bg = Color(0xFF000000)
    val Sidebar = Color(0xFF080808)
    val Surface = Color(0xFF0F0F0F)
    val SurfaceAlt = Color(0xFF161616)
    val Border = Color(0xFF262626)
    val Text = Color(0xFFFFFFFF)
    val Muted = Color(0xFF8E8E93)
    val Indigo = Color(0xFF10A37F)
    val Mint = Color(0xFF19C37D)
    val Coral = Color(0xFFEF5350)
    val Amber = Color(0xFFF59E0B)
}

private val AuraDarkScheme = darkColorScheme(
    primary = AuraColors.Indigo,
    secondary = AuraColors.Mint,
    tertiary = AuraColors.Amber,
    background = AuraColors.Bg,
    surface = AuraColors.Surface,
    surfaceVariant = AuraColors.SurfaceAlt,
    error = AuraColors.Coral,
    onPrimary = Color.White,
    onSecondary = Color(0xFF081018),
    onBackground = AuraColors.Text,
    onSurface = AuraColors.Text,
    onSurfaceVariant = AuraColors.Muted,
)

@Composable
fun AuraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AuraDarkScheme, content = content)
}
