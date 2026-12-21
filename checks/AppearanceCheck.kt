package com.scaevo.data.settings

import java.time.DayOfWeek

fun main() {
    val defaults = Appearance()
    check(defaults == Appearance(Palette.Ocean, MainGraph.Bars, DensityMode.Spacious, false, false, false))
    check(defaults.weekStart == DayOfWeek.SUNDAY)
    check(defaults.mode == AppearanceMode.System && defaults.showAppNames)
    check(appearanceMode(null, null) == AppearanceMode.System)
    check(appearanceMode(null, false) == AppearanceMode.Light)
    check(appearanceMode(null, true) == AppearanceMode.Dark)
    check(appearanceMode("System", true) == AppearanceMode.System)
    check(AppearanceMode.System.isDark(true) && !AppearanceMode.System.isDark(false))
    check(AppearanceMode.Dark.isDark(false) && !AppearanceMode.Light.isDark(true))
    check(defaults.copy(mondayStart = true).weekStart == DayOfWeek.MONDAY)
    check(DEFAULT_WARNINGS == listOf(60, 15, 5, 1))
    check(parseWarnings(" 5, 60, 5, 1, 1440 ") == listOf(1440, 60, 5, 1))
    listOf("", "1,", ",1", "1,,5", "0", "1441", "-1", "+1", "1.0", "999999999999").forEach {
        check(parseWarnings(it) == null)
    }
}
