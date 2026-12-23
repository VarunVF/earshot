package io.github.varunvf.player.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.varunvf.player.R

val Coral = Color(0xFFFF6B4A)
val Lilac = Color(0xFFC9B8FF)
private val Ink = Color(0xFF1A0D09)

/** Coral marks what's on or playing. Lilac marks what the user added, such as notes and loops. */
private val DarkColors = darkColorScheme(
    primary = Coral,
    onPrimary = Ink,
    primaryContainer = Color(0xFF4A2017),
    onPrimaryContainer = Color(0xFFFFDBD1),
    secondary = Lilac,
    onSecondary = Color(0xFF2A1F55),
    secondaryContainer = Color(0xFF2B2738),
    onSecondaryContainer = Color(0xFFF4F2F0),
    tertiary = Lilac,
    onTertiary = Color(0xFF2A1F55),
    background = Color(0xFF141417),
    onBackground = Color(0xFFF4F2F0),
    surface = Color(0xFF141417),
    onSurface = Color(0xFFF4F2F0),
    surfaceVariant = Color(0xFF33333A),
    onSurfaceVariant = Color(0xFF9F9DA7),
    surfaceTint = Color(0xFF141417),
    surfaceContainerLowest = Color(0xFF0E0E10),
    surfaceContainerLow = Color(0xFF19191D),
    surfaceContainer = Color(0xFF1F1F24),
    surfaceContainerHigh = Color(0xFF25252B),
    surfaceContainerHighest = Color(0xFF33333A),
    outline = Color(0xFF5A5A64),
    outlineVariant = Color(0xFF2A2A30),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFFC4401C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBD1),
    onPrimaryContainer = Color(0xFF3B0A00),
    secondary = Color(0xFF6650C2),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFECE6FF),
    onSecondaryContainer = Color(0xFF16161A),
    tertiary = Color(0xFF6650C2),
    onTertiary = Color.White,
    background = Color(0xFFFFFBF9),
    onBackground = Color(0xFF16161A),
    surface = Color(0xFFFFFBF9),
    onSurface = Color(0xFF16161A),
    surfaceVariant = Color(0xFFE6DFDB),
    onSurfaceVariant = Color(0xFF5D5D66),
    surfaceTint = Color(0xFFFFFBF9),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFBF4F1),
    surfaceContainer = Color(0xFFF6EDE9),
    surfaceContainerHigh = Color(0xFFF1E7E2),
    surfaceContainerHighest = Color(0xFFE6DFDB),
    outline = Color(0xFF8A827E),
    outlineVariant = Color(0xFFEAE2DE),
)

private val Sora = FontFamily(Font(R.font.sora_bold, FontWeight.Bold))
private val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
)

/** Sora for headings and song titles, Inter for everything else. */
private val EarshotType = Typography().run {
    fun TextStyle.sora() =
        copy(fontFamily = Sora, fontWeight = FontWeight.Bold, letterSpacing = (-0.01).em)
    fun TextStyle.inter(weight: FontWeight = FontWeight.Normal) =
        copy(fontFamily = Inter, fontWeight = weight, letterSpacing = 0.sp)
    copy(
        displayLarge = displayLarge.sora(),
        displayMedium = displayMedium.sora(),
        displaySmall = displaySmall.sora(),
        headlineLarge = headlineLarge.sora(),
        headlineMedium = headlineMedium.sora(),
        headlineSmall = headlineSmall.sora().copy(fontSize = 22.sp, lineHeight = 30.sp),
        titleLarge = titleLarge.sora().copy(fontSize = 20.sp),
        titleMedium = titleMedium.inter(FontWeight.SemiBold),
        titleSmall = titleSmall.inter(FontWeight.SemiBold),
        bodyLarge = bodyLarge.inter(),
        bodyMedium = bodyMedium.inter(),
        bodySmall = bodySmall.inter(),
        labelLarge = labelLarge.inter(FontWeight.SemiBold),
        labelMedium = labelMedium.inter(FontWeight.Medium),
        labelSmall = labelSmall.inter(FontWeight.Medium),
    )
}

/** @param wallpaperColours follow the phone's wallpaper instead, on Android 12 and newer. */
@Composable
fun EarshotTheme(wallpaperColours: Boolean = false, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colours = when {
        wallpaperColours && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        dark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colours, typography = EarshotType, content = content)
}
