package com.aura.core

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AuraColors {
    val Bg = Color(0xFF0B0F17)
    val Surface = Color(0xFF121826)
    val SurfaceAlt = Color(0xFF182032)
    val Border = Color(0xFF253047)
    val Text = Color(0xFFE8EEFC)
    val Muted = Color(0xFF93A3C3)
    val Indigo = Color(0xFF5B8CFF)
    val Mint = Color(0xFF3DD9B6)
    val Coral = Color(0xFFEF5350)
    val Amber = Color(0xFFFFB74D)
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
