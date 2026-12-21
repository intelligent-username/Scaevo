package com.scaevo.ui.report

import java.time.LocalDate
import java.time.DayOfWeek

fun main() {
    val date = LocalDate.parse("2024-03-03")
    val week = ReportRange.calendar(Period.Week, date)
    check(week.start == date && week.end == date.plusDays(6))
    check(week.shift(1).start == date.plusDays(7))
    val monday = ReportRange.calendar(Period.Week, date, DayOfWeek.MONDAY)
    check(monday.start == LocalDate.parse("2024-02-26") && monday.end == date)
    check(monday.shift(-1).end == monday.start.minusDays(1))
    val march = ReportRange.calendar(Period.Month, date)
    check(march.shift(-1).count == 29L)
    check(march.shift(-1).shift(1) == march)
    val custom = ReportRange(Period.Custom, date.minusDays(20), date)
    check(custom.shift(-1).end == custom.start.minusDays(1))
    check(custom.shift(1).count == 21L)
    check(ReportRange.calendar(Period.Day, date).shift(-1).start == date.minusDays(1))
    val yearWeek = ReportRange.calendar(Period.Week, LocalDate.parse("2025-01-01"))
    check(yearWeek.start == LocalDate.parse("2024-12-29"))
    check(yearWeek.end == LocalDate.parse("2025-01-04"))
    check(custom.shift(1).shift(-1) == custom)
    println("PASS: Sunday and Monday weeks, leap month, cross-year and custom shifts")
}
