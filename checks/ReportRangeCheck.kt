package com.scaevo.ui.report

import java.time.LocalDate

fun main() {
    val date = LocalDate.parse("2024-03-03")
    val week = ReportRange.calendar(Period.Week, date)
    check(week.start == LocalDate.parse("2024-02-26") && week.end == date)
    check(week.shift(1).start == date.plusDays(1))
    val march = ReportRange.calendar(Period.Month, date)
    check(march.shift(-1).count == 29L)
    check(march.shift(-1).shift(1) == march)
    val custom = ReportRange(Period.Custom, date.minusDays(20), date)
    check(custom.shift(-1).end == custom.start.minusDays(1))
    check(custom.shift(1).count == 21L)
    check(ReportRange.calendar(Period.Day, date).shift(-1).start == date.minusDays(1))
    println("PASS: Monday weeks, leap month, custom periods and day navigation")
}
