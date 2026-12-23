package com.scaevo.widget

import java.time.LocalDate
import java.time.ZoneId

fun main() {
    val date = LocalDate.of(2026, 12, 23)
    val zone = ZoneId.of("UTC")
    fun day(at: LocalDate, value: Long) = WidgetHistoryDay(
        at, value, mapOf("app" to value),
        mapOf("app" to LongArray(24).apply { this[0] = value })
    )
    val today = day(date, 120_000)
    val previous = (1..7).map { day(date.minusDays(it.toLong()), 60_000) }
    val ready = widgetComparison(date, 1, previous + today, zone) as WidgetComparison.Ready
    check(ready.todayMs == 120_000L && ready.averageMs == 60_000L && ready.samples == 7)
    check((widgetComparison(date, 1, listOf(previous.first(), today), zone) as WidgetComparison.Ready).samples == 1)
    check(widgetComparison(date, 0, previous + today, zone) == WidgetComparison.Waiting)
    check(widgetComparison(date, 1, listOf(today), zone) == WidgetComparison.Insufficient)
    check(widgetComparison(date, 1, previous, zone) == WidgetComparison.Unavailable)
    check(widgetComparison(date.plusDays(1), 1, previous + today, zone) == WidgetComparison.Unavailable)
    val zero = day(date.minusDays(1), 0)
    check((widgetComparison(date, 1, listOf(today, zero), zone) as WidgetComparison.Ready).averageMs == 0L)
    val invalid = previous.first().copy(bins = emptyMap())
    check(widgetComparison(date, 1, listOf(today, invalid), zone) == WidgetComparison.Insufficient)
    val week = widgetWeek(date, listOf(today, zero))
    check(week.days.size == 7 && week.partial && week.totalMs == 120_000L)
    check(week.days[5].totalMs == 0L && week.days.first().totalMs == null)
    check(widgetWeek(date, emptyList()).totalMs == null)
    val dst = LocalDate.of(2026, 3, 8)
    check(widgetComparison(dst, 3, listOf(day(dst, 0)), ZoneId.of("America/New_York")) ==
        WidgetComparison.Unavailable)
}
