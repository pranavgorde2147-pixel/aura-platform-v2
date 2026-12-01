package com.example.dailydairyaura.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val LightColorScheme = lightColorScheme(
    primary = MutedViolet,
    onPrimary = CleanWhite,
    primaryContainer = LightLavender,
    onPrimaryContainer = DeepCharcoal,
    secondary = SoftGreen,
    onSecondary = CleanWhite,
    background = WarmOffWhite,
    onBackground = DeepCharcoal,
    surface = CleanWhite,
    onSurface = DeepCharcoal,
    surfaceVariant = VeryLightGrey,
    onSurfaceVariant = SoftGrey,
    outline = VeryLightGrey
)

private val DarkColorScheme = darkColorScheme(
    primary = SoftLavenderAccent,
    onPrimary = DarkCharcoalBg,
    primaryContainer = DarkSurface,
    onPrimaryContainer = HighContrastOffWhite,
    secondary = SoftGreen,
    onSecondary = DarkCharcoalBg,
    background = DarkCharcoalBg,
    onBackground = HighContrastOffWhite,
    surface = DarkSurface,
    onSurface = HighContrastOffWhite,
    surfaceVariant = DarkCardBorder,
    onSurfaceVariant = MutedSecondaryText,
    outline = DarkCardBorder
)

@Composable
fun AuraTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false, // Keep warm diary palette consistent
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
