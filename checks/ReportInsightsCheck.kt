package com.scaevo.ui.report

import java.time.LocalDate

fun main() {
    val date = LocalDate.of(2026, 12, 23)
    fun day(d: LocalDate, first: Long, second: Long, hour: Int = 24) =
        Observation(d, mapOf("read" to first + second),
            mapOf("read" to LongArray(24).apply { this[1] = first; this[12] = second }), true, hour)
    val archived = day(date.minusYears(4), 100, 200)
    val live = day(date, 200, 1000, 12)
    val result = analyze(listOf(live), listOf(archived))
    check(result.deltas["read"] == 100L && result.hourlyDays == 0)
    check(analyze(listOf(live), listOf(archived.copy(bins = null))).comparedDays == 0)
    val history = analyze(listOf(archived, live.copy(complete = false)), listOf(archived, archived))
    check(history.comparedDays == 1 && history.peak == 12 && history.nightMs == 100L)
    check(history.weekdayMeans.values.single() == 300.0)
    println("PASS: matched hours, missing evidence, peak and night usage, old dates")
}
