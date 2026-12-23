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

private fun rgbToHsl(color: Color): Triple<Float, Float, Float> {
    val r = color.red
    val g = color.green
    val b = color.blue
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val l = (max + min) / 2f
    if (delta < 1e-4f) return Triple(0f, 0f, l.coerceIn(0f, 1f))
    val s = delta / (1f - kotlin.math.abs(2f * l - 1f)).coerceAtLeast(1e-4f)
    val raw = when (max) {
        r -> ((g - b) / delta) % 6f
        g -> (b - r) / delta + 2f
        else -> (r - g) / delta + 4f
    } * 60f
    val h = (raw + 360f) % 360f
    return Triple(h.coerceIn(0f, 360f), s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}

private fun colorHue(color: Color): Float = rgbToHsl(color).first

private fun boostForChart(color: Color, dark: Boolean): Color {
    val (hue, saturation, lightness) = rgbToHsl(color)
    return if (dark) {
        Color.hsl(hue, maxOf(saturation, 0.80f), lightness.coerceIn(0.56f, 0.72f))
    } else {
        val targetLightness = if (hue in 40f..165f) lightness.coerceIn(0.32f, 0.39f)
        else lightness.coerceIn(0.40f, 0.47f)
        Color.hsl(hue, maxOf(saturation, 0.78f), targetLightness)
    }
}

private fun circularHueDistance(a: Float, b: Float): Float {
    val diff = kotlin.math.abs(a - b) % 360f
    return minOf(diff, 360f - diff)
}

private fun nextDistinctHue(used: List<Float>): Float {
    var bestHue = 0f
    var bestScore = -1f
    for (step in 0 until 72) {
        val candidate = step * 5f
        val score = used.minOfOrNull { circularHueDistance(candidate, it) } ?: 360f
        if (score > bestScore) {
            bestScore = score
            bestHue = candidate
        }
    }
    return bestHue
}

private fun extraSeriesColor(hue: Float, dark: Boolean): Color {
    val (saturation, lightness) = when {
        dark && hue in 205f..290f -> 0.86f to 0.70f
        dark && hue in 45f..150f -> 0.86f to 0.62f
        dark -> 0.86f to 0.65f
        hue in 40f..70f -> 0.88f to 0.39f
        hue in 71f..165f -> 0.80f to 0.35f
        else -> 0.82f to 0.44f
    }
    return Color.hsl(hue, saturation, lightness)
}

private fun extendedSeriesColors(palette: Palette, dark: Boolean, count: Int = 12): List<Color> {
    val base = tokens(palette, dark).series.map { boostForChart(Color(it), dark) }
    if (count <= base.size) return base
    val result = base.toMutableList()
    val usedHues = base.map(::colorHue).toMutableList()
    while (result.size < count) {
        val hue = nextDistinctHue(usedHues)
        usedHues += hue
        result += extraSeriesColor(hue, dark)
    }
    return result
}

private fun starterColorIndex(id: String): Int? = when (id) {
    "@autoSocial" -> 0
    "@autoProductivity", "@autoWork" -> 1
    "@autoVideo", "@autoEntertainment" -> 2
    "@autoWeb", "@autoGames" -> 3
    "@autoFinance" -> 4
    "@autoMusic", "@autoAudio" -> 5
    "@autoReading", "@autoNews" -> 6
    "@autoPhotos" -> 7
    "@autoTravel", "@autoMaps" -> 8
    "@autoHealth" -> 9
    "@autoShopping" -> 10
    "@autoLearning", "@autoTools" -> 11
    else -> null
}

fun assignSeriesColors(ids: List<String>, palette: Palette, dark: Boolean): Map<String, Color> {
    val base = tokens(palette, dark).series.map { boostForChart(Color(it), dark) }
    val result = LinkedHashMap<String, Color>(ids.size)
    val claimedBase = BooleanArray(base.size)
    val usedHues = base.map(::colorHue).toMutableList()
    val uniqueIds = ids.distinct()
    for (id in uniqueIds) {
        val slot = starterColorIndex(id) ?: continue
        if (slot in base.indices && !claimedBase[slot]) {
            claimedBase[slot] = true
            result[id] = base[slot]
        }
    }
    val remaining = uniqueIds.filter { it !in result }.sortedBy { id ->
        if (id.isBlank() || id.equals("other", ignoreCase = true)) 1 else 0
    }
    for (id in remaining) {
        val freeSlot = claimedBase.indexOfFirst { !it }
        if (freeSlot >= 0) {
            claimedBase[freeSlot] = true
            result[id] = base[freeSlot]
        } else {
            val hue = nextDistinctHue(usedHues)
            usedHues += hue
            result[id] = extraSeriesColor(hue, dark)
        }
    }
    return result
}

@Composable
fun rememberChartColors(ids: List<String>): Map<String, Color> {
    val appearance = LocalAppearance.current
    val scheme = MaterialTheme.colorScheme
    return remember(ids, scheme.background, appearance.palette) {
        val dark = scheme.background == Color(tokens(appearance.palette, true).canvas)
        assignSeriesColors(ids, appearance.palette, dark)
    }
}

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
    return remember(id, scheme.background, appearance.palette) {
        val dark = scheme.background == Color(tokens(appearance.palette, true).canvas)
        val colors = extendedSeriesColors(appearance.palette, dark, 12)
        val index = if (id.isBlank() || id.equals("other", ignoreCase = true)) 5
        else starterColorIndex(id) ?: (5 + (id.hashCode() and Int.MAX_VALUE) % (colors.size - 5))
        colors[index]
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
