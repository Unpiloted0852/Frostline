package dev.frostline.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The red the corrections are drawn in on the chart, so the list matches the page. */
val CorrectionRed = Color(0xFFD60D0D)

private val Light = lightColorScheme(
    primary = Color(0xFF1B5E8C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E6F7),
    onPrimaryContainer = Color(0xFF0A2E4A),
    secondary = Color(0xFF4E6577),
    secondaryContainer = Color(0xFFDCE8F2),
    onSecondaryContainer = Color(0xFF0D2233),
    tertiary = Color(0xFFB3261E),
    background = Color(0xFFF6FAFE),
    surface = Color(0xFFF6FAFE),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFEFF5FB),
    surfaceContainer = Color(0xFFE8F0F8),
    surfaceContainerHigh = Color(0xFFE1EAF3),
    surfaceContainerHighest = Color(0xFFDAE4EE),
    outlineVariant = Color(0xFFC3CFDA),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF9CCBF2),
    onPrimary = Color(0xFF00324F),
    primaryContainer = Color(0xFF14486E),
    onPrimaryContainer = Color(0xFFD3E6F7),
    secondary = Color(0xFFB5C9DA),
    secondaryContainer = Color(0xFF2F4557),
    onSecondaryContainer = Color(0xFFDCE8F2),
    tertiary = Color(0xFFFFB4AB),
    background = Color(0xFF0E1621),
    surface = Color(0xFF0E1621),
    surfaceContainerLowest = Color(0xFF09111A),
    surfaceContainerLow = Color(0xFF141E2A),
    surfaceContainer = Color(0xFF18232F),
    surfaceContainerHigh = Color(0xFF212D3A),
    surfaceContainerHighest = Color(0xFF2B3845),
)

@Composable
fun FrostlineTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
