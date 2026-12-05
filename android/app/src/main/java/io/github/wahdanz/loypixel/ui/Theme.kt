package io.github.wahdanz.loypixel.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import io.github.wahdanz.loypixel.data.Prefs

val Pink = Color(0xFFFF4F9A)
val Cyan = Color(0xFF3DD6F5)
val BrandGradient = Brush.linearGradient(listOf(Pink, Cyan))

private val Dark = darkColorScheme(
    primary = Pink, onPrimary = Color.White, secondary = Cyan, onSecondary = Color(0xFF00222B),
    background = Color(0xFF0C0E14), onBackground = Color(0xFFE6E8EF), surface = Color(0xFF12151D), onSurface = Color(0xFFE6E8EF),
    surfaceVariant = Color(0xFF1C202A), onSurfaceVariant = Color(0xFFB3B8C6), surfaceContainer = Color(0xFF161A23),
    surfaceContainerHigh = Color(0xFF1C202A), surfaceContainerHighest = Color(0xFF232836), surfaceContainerLow = Color(0xFF12151D),
    error = Color(0xFFFF6B6B),
)

private val Light = lightColorScheme(
    primary = Color(0xFFD62F7A), onPrimary = Color.White, secondary = Color(0xFF007A94), onSecondary = Color.White,
    background = Color(0xFFF7F8FB), surface = Color.White, surfaceVariant = Color(0xFFE9ECF3),
)

@Composable
fun LoyTheme(theme: Prefs.Theme, content: @Composable () -> Unit) {
    val dark = when (theme) {
        Prefs.Theme.DARK -> true
        Prefs.Theme.LIGHT -> false
        Prefs.Theme.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
