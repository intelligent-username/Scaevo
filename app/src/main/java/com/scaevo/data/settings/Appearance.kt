package com.scaevo.data.settings

import java.time.DayOfWeek

enum class Palette { Ocean, Graphite, SeaGlass, Citrus, Coral, Iris }
enum class MainGraph { Bars, Ring, Ribbon }
enum class DensityMode { Spacious, Compact }

data class Appearance(
    val palette: Palette = Palette.Ocean,
    val graph: MainGraph = MainGraph.Bars,
    val density: DensityMode = DensityMode.Spacious,
    val reducedMotion: Boolean = false,
    val weeklyLaunch: Boolean = false,
    val mondayStart: Boolean = false
)

val Appearance.weekStart: DayOfWeek
    get() = if (mondayStart) DayOfWeek.MONDAY else DayOfWeek.SUNDAY

val DEFAULT_WARNINGS = listOf(60, 15, 5, 1)

fun parseWarnings(raw: String): List<Int>? {
    val tokens = raw.split(',')
    val values = tokens.map { token ->
        val trimmed = token.trim()
        if (trimmed.isEmpty() || trimmed.any { it !in '0'..'9' }) return null
        trimmed.toIntOrNull()?.takeIf { it in 1..1440 } ?: return null
    }
    return values.distinct().sortedDescending()
}
