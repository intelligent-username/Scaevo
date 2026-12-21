package com.scaevo.ui.report

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

enum class Period { Day, Week, Month, Custom }

data class ReportRange(val period: Period, val start: LocalDate, val end: LocalDate) {
    val count = end.toEpochDay() - start.toEpochDay() + 1
    init { require(count > 0) }

    fun shift(direction: Long): ReportRange = when (period) {
        Period.Month -> calendar(period, start.plusMonths(direction))
        else -> copy(start = start.plusDays(direction * count), end = end.plusDays(direction * count))
    }

    companion object {
        fun calendar(period: Period, anchor: LocalDate, weekStart: DayOfWeek = DayOfWeek.SUNDAY): ReportRange {
            val start = when (period) {
                Period.Week -> anchor.with(TemporalAdjusters.previousOrSame(weekStart))
                Period.Month -> anchor.withDayOfMonth(1)
                else -> anchor
            }
            val end = when (period) {
                Period.Week -> start.plusDays(6)
                Period.Month -> start.with(TemporalAdjusters.lastDayOfMonth())
                else -> start
            }
            return ReportRange(period, start, end)
        }
    }
}
