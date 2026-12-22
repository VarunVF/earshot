package io.github.varunvf.player.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Coral = Color(0xFFFF6B4A)
val Lilac = Color(0xFFC9B8FF)
private val Ink = Color(0xFF1A0D09)

private val DarkColors = darkColorScheme(
    primary = Coral,
    onPrimary = Ink,
    primaryContainer = Color(0xFF5A2316),
    onPrimaryContainer = Color(0xFFFFDBD1),
    secondary = Lilac,
    onSecondary = Color(0xFF2A1F55),
    background = Color(0xFF141417),
    surface = Color(0xFF141417),
    surfaceVariant = Color(0xFF1F1F24),
    surfaceContainer = Color(0xFF1F1F24),
    onSurfaceVariant = Color(0xFFA6A4AD),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFFC4401C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBD1),
    onPrimaryContainer = Color(0xFF3B0A00),
    secondary = Color(0xFF6650C2),
)

@Composable
fun EarshotTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
