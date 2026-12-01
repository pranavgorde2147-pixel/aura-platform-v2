package com.example.auracoreapp.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = EmeraldGreen,
    onPrimary = TextPrimary,
    primaryContainer = ChatGptAiBubble,
    onPrimaryContainer = TextPrimary,
    secondary = SoftViolet,
    onSecondary = TextPrimary,
    background = ChatGptBackground,
    onBackground = TextPrimary,
    surface = ChatGptSurface,
    onSurface = TextPrimary,
    surfaceVariant = ChatGptUserBubble,
    onSurfaceVariant = TextSecondary,
    outline = ChatGptBorder
)

@Composable
fun AuraTheme(
    content: @Composable () -> Unit
) {
    val colorScheme = DarkColorScheme
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = ChatGptBackground.toArgb()
            window.navigationBarColor = ChatGptBackground.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = Shapes,
        content = content
    )
}
