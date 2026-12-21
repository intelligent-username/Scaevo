package com.scaevo.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF97BCFF), onPrimary = Color(0xFF092752),
    primaryContainer = Color(0xFF223D65), onPrimaryContainer = Color(0xFFDFEBFF),
    secondary = Color(0xFFBAC9E1), onSecondary = Color(0xFF14263F),
    secondaryContainer = Color(0xFF2A405F), onSecondaryContainer = Color(0xFFDDEAFF),
    background = Color(0xFF121519), onBackground = Color(0xFFF2F4F7),
    surface = Color(0xFF121519), onSurface = Color(0xFFF2F4F7),
    surfaceVariant = Color(0xFF222830), onSurfaceVariant = Color(0xFFB4BFCD),
    outline = Color(0xFF8994A4), outlineVariant = Color(0xFF343C47)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF2057AD),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE9FF),
    onPrimaryContainer = Color(0xFF123A77),
    secondary = Color(0xFF475F81),
    secondaryContainer = Color(0xFFE1EBFA), onSecondaryContainer = Color(0xFF16335B),
    onSecondary = Color.White,
    background = Color(0xFFFAFAF7), onBackground = Color(0xFF181D24),
    surface = Color(0xFFFAFAF7), onSurface = Color(0xFF181D24),
    surfaceVariant = Color(0xFFECEFF3), onSurfaceVariant = Color(0xFF515D6C),
    outline = Color(0xFF707C8D), outlineVariant = Color(0xFFD7DDE5),
    error = Color(0xFFBA1A1A),
    onError = Color.White
)

@Composable
fun AppTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
