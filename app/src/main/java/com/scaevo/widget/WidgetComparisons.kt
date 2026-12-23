package com.scaevo.widget

import java.time.LocalDate
import java.time.ZoneId

data class WidgetHistoryDay(
    val date: LocalDate,
    val totalMs: Long?,
    val packageTotals: Map<String, Long> = emptyMap(),
    val bins: Map<String, LongArray>? = null
)

data class WidgetWeek(val days: List<WidgetHistoryDay>, val totalMs: Long?, val partial: Boolean)

fun widgetWeek(today: LocalDate, days: List<WidgetHistoryDay>): WidgetWeek {
    val byDate = days.associateBy { it.date }
    val ordered = (6 downTo 0).map { offset ->
        val date = today.minusDays(offset.toLong())
        byDate[date] ?: WidgetHistoryDay(date, null)
    }
    val known = ordered.mapNotNull { it.totalMs }
    return WidgetWeek(ordered, known.takeIf { it.isNotEmpty() }?.sum(), known.size != 7)
}

sealed class WidgetComparison {
    object Waiting : WidgetComparison()
    object Unavailable : WidgetComparison()
    object Insufficient : WidgetComparison()
    data class Ready(val todayMs: Long, val averageMs: Long, val cutoff: Int, val samples: Int) : WidgetComparison()
}

private fun WidgetHistoryDay.matchedHours(cutoff: Int): Long? {
    if (totalMs == null || bins == null || bins.keys != packageTotals.keys ||
        packageTotals.values.any { it < 0 } || packageTotals.values.sum() != totalMs) return null
    var result = 0L
    for ((pkg, total) in packageTotals) {
        val hours = bins[pkg] ?: return null
        if (hours.size != 24 || hours.any { it < 0 } || hours.sum() != total) return null
        result += hours.take(cutoff).sum()
    }
    return result
}

/** Compare completed local hours only on dates without clock transitions. */
fun widgetComparison(
    today: LocalDate, cutoff: Int, days: List<WidgetHistoryDay>, zone: ZoneId
): WidgetComparison {
    if (cutoff == 0) return WidgetComparison.Waiting
    if (cutoff !in 1..23 || !normalClockDay(today, zone)) return WidgetComparison.Unavailable
    val byDate = days.associateBy { it.date }
    val current = byDate[today]?.matchedHours(cutoff) ?: return WidgetComparison.Unavailable
    val prior = (1..7).mapNotNull { offset ->
        val date = today.minusDays(offset.toLong())
        if (normalClockDay(date, zone)) byDate[date]?.matchedHours(cutoff) else null
    }
    if (prior.isEmpty()) return WidgetComparison.Insufficient
    return WidgetComparison.Ready(current, prior.sum() / prior.size, cutoff, prior.size)
}

private fun normalClockDay(date: LocalDate, zone: ZoneId): Boolean =
    date.plusDays(1).atStartOfDay(zone).toEpochSecond() -
        date.atStartOfDay(zone).toEpochSecond() == 24 * 60 * 60L
