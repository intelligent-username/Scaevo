package com.scaevo.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.scaevo.data.settings.Appearance
import com.scaevo.data.settings.Palette

val LocalAppearance = staticCompositionLocalOf { Appearance() }

private data class Tokens(
    val canvas: Long, val surface: Long, val text: Long,
    val secondary: Long, val action: Long, val series: List<Long>
)

private fun tokens(palette: Palette, dark: Boolean): Tokens = when (palette) {
    Palette.Ocean -> if (dark) Tokens(0xFF0C1B25, 0xFF183441, 0xFFF4FCFF, 0xFFC4DBE0, 0xFF36EDD6, listOf(0xFF1DE8CF, 0xFF54A9FF, 0xFFFF9F91, 0xFFD995F4, 0xFFFFD25C)) else Tokens(0xFFEDF9FA, 0xFFD5EEF0, 0xFF10262E, 0xFF36555E, 0xFF00635C, listOf(0xFF00796F, 0xFF145FC1, 0xFFAF3D4F, 0xFF853BA1, 0xFF805800))
    Palette.Graphite -> if (dark) Tokens(0xFF121923, 0xFF243448, 0xFFF4F8FF, 0xFFC6D6E8, 0xFF7EC4FF, listOf(0xFFC8A0FF, 0xFF37E1B4, 0xFFFFAD77, 0xFF68BEFF, 0xFFFF91B4)) else Tokens(0xFFF0F6FF, 0xFFDCEBFA, 0xFF142338, 0xFF40566F, 0xFF1555A5, listOf(0xFF7540B7, 0xFF00775C, 0xFFA04700, 0xFF1265AE, 0xFFA42D60))
    Palette.SeaGlass -> if (dark) Tokens(0xFF0C211F, 0xFF1A3C37, 0xFFF0FFF8, 0xFFC3DFD5, 0xFF39ECC3, listOf(0xFF38E5B6, 0xFF70BFFF, 0xFFFF9A88, 0xFFCCA2FF, 0xFFFFD073)) else Tokens(0xFFEAF9F3, 0xFFD1EFE2, 0xFF102C25, 0xFF36594E, 0xFF00644E, listOf(0xFF007858, 0xFF1263AA, 0xFFAA3930, 0xFF773CA7, 0xFF805500))
    Palette.Citrus -> if (dark) Tokens(0xFF1C2011, 0xFF343D1D, 0xFFFAFFEC, 0xFFD5E3B6, 0xFFD5F450, listOf(0xFFC8EE43, 0xFF79B5FF, 0xFFFFAD65, 0xFF42DECD, 0xFFCF9DFF)) else Tokens(0xFFF6FAE8, 0xFFE4F0CE, 0xFF222A12, 0xFF4C5E35, 0xFF506500, listOf(0xFF627900, 0xFF205AA8, 0xFFA94500, 0xFF00736B, 0xFF743CAC))
    Palette.Coral -> if (dark) Tokens(0xFF291817, 0xFF472A28, 0xFFFFF4F1, 0xFFEBCAC5, 0xFFFF9F8D, listOf(0xFFFF9788, 0xFF7DBDFF, 0xFFF89BD1, 0xFF64E2C5, 0xFFFFCE69)) else Tokens(0xFFFFF2EF, 0xFFF9DDD6, 0xFF341C1B, 0xFF704C49, 0xFF9F352B, listOf(0xFFB33732, 0xFF205DB0, 0xFFA33678, 0xFF00745D, 0xFF805700))
    Palette.Iris -> if (dark) Tokens(0xFF20182E, 0xFF37294D, 0xFFFBF3FF, 0xFFDCC8EA, 0xFFD5A5FF, listOf(0xFFD49BFF, 0xFF78C7FF, 0xFFFF9AB4, 0xFF63E3C6, 0xFFFFD16A)) else Tokens(0xFFF9F1FF, 0xFFEDDEF8, 0xFF2E203C, 0xFF64516F, 0xFF71359C, listOf(0xFF8B35A6, 0xFF1263A9, 0xFFAD315E, 0xFF00735E, 0xFF805700))
}

fun seriesColors(palette: Palette, dark: Boolean): List<Color> =
    tokens(palette, dark).series.map { Color(it) }

fun oceanScheme(palette: Palette, dark: Boolean): ColorScheme {
    val t = tokens(palette, dark)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = Color(t.action), onPrimary = if (dark) Color(t.canvas) else Color.White,
        primaryContainer = Color(t.surface), onPrimaryContainer = Color(t.text),
        secondary = Color(t.action), onSecondary = if (dark) Color(t.canvas) else Color.White,
        secondaryContainer = Color(t.surface), onSecondaryContainer = Color(t.text),
        background = Color(t.canvas), onBackground = Color(t.text),
        surface = Color(t.canvas), onSurface = Color(t.text),
        surfaceVariant = Color(t.surface), onSurfaceVariant = Color(t.secondary),
        outline = Color(t.secondary), outlineVariant = Color(t.secondary).copy(alpha = .23f)
    )
}

@Composable
fun seriesColor(id: String): Color {
    val appearance = LocalAppearance.current
    val scheme = MaterialTheme.colorScheme
    if (id.isBlank() || id.equals("other", ignoreCase = true)) return scheme.onSurfaceVariant
    return remember(id, scheme, appearance.palette) {
        val dark = scheme.background == Color(tokens(appearance.palette, true).canvas)
        val colors = tokens(appearance.palette, dark).series
        val index = when (id) {
            "@autoSocial" -> 0
            "@autoProductivity", "@autoWork" -> 1
            "@autoVideo", "@autoEntertainment" -> 2
            "@autoWeb", "@autoGames" -> 3
            "@autoFinance" -> 4
            else -> (id.hashCode() and Int.MAX_VALUE) % colors.size
        }
        Color(colors[index])
    }
}

@Composable
fun AppTheme(
    darkTheme: Boolean = true,
    appearance: Appearance = Appearance(),
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalAppearance provides appearance) {
        val scheme = remember(appearance.palette, darkTheme) { oceanScheme(appearance.palette, darkTheme) }
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
