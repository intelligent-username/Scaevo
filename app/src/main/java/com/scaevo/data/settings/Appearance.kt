package com.scaevo.data.settings

import java.time.DayOfWeek

enum class Palette { Ocean, Graphite, SeaGlass, Citrus, Coral, Iris }
enum class MainGraph { Bars, Ring, Ribbon }
enum class DensityMode { Spacious, Compact }
enum class AppearanceMode { System, Light, Dark }

fun appearanceMode(raw: String?, legacyDark: Boolean?): AppearanceMode =
    AppearanceMode.entries.firstOrNull { it.name == raw }
        ?: legacyDark?.let { if (it) AppearanceMode.Dark else AppearanceMode.Light }
        ?: AppearanceMode.System

fun AppearanceMode.isDark(systemDark: Boolean): Boolean = when (this) {
    AppearanceMode.System -> systemDark
    AppearanceMode.Light -> false
    AppearanceMode.Dark -> true
}

data class Appearance(
    val palette: Palette = Palette.Ocean,
    val graph: MainGraph = MainGraph.Bars,
    val density: DensityMode = DensityMode.Spacious,
    val reducedMotion: Boolean = false,
    val weeklyLaunch: Boolean = false,
    val mondayStart: Boolean = false,
    val mode: AppearanceMode = AppearanceMode.System,
    val showAppNames: Boolean = true,
    val listCategories: Boolean = true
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
