package com.aura.core

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AuraColors {
    // Exact ChatGPT Dark Mode Palette
    val Bg = Color(0xFF212121)
    val Sidebar = Color(0xFF171717)
    val Surface = Color(0xFF2A2A2A)
    val SurfaceAlt = Color(0xFF2F2F2F)
    val Border = Color(0xFF3A3A3A)
    val Text = Color(0xFFECECEC)
    val Muted = Color(0xFF9B9B9B)
    val Indigo = Color(0xFF10A37F) // ChatGPT Emerald Accent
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
