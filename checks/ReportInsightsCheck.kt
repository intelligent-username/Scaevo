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
    check(result.before == mapOf("read" to 100L) && result.after == mapOf("read" to 200L))
    check(result.matchedCutoff == 12)
    check(analyze(listOf(live.copy(cutoffHour = 0)), listOf(archived)).comparedDays == 0)
    check(analyze(listOf(live), listOf(archived.copy(bins = emptyMap()))).comparedDays == 0)
    check(analyze(listOf(live), listOf(archived.copy(bins = null))).comparedDays == 0)
    val history = analyze(listOf(archived, live.copy(complete = false)), listOf(archived, archived))
    check(history.comparedDays == 1 && history.peak == 12 && history.nightMs == 100L)
    check(history.weekdayMeans.values.single() == 300.0)
    check(history.before == history.after && history.after.values.sum() == 300L)

    val before = (1..12).associate { "a$it" to it.toLong() }
    val after = mapOf("new" to 50L, "a1" to 12L)
    val mix = analyze(listOf(Observation(date, after, null, true)),
        listOf(Observation(date.minusDays(1), before, null, true)))
    val apps = mix.composition(emptyMap())
    check(apps.size == 11 && apps.first() == ComparisonPart("new", 0L, 50L))
    check(apps.last() == ComparisonPart("", 9L, 0L))
    check(apps.sumOf { it.before } == before.values.sum() && apps.sumOf { it.after } == after.values.sum())
    val onlyOther = listOf(ComparisonPart("", 78L, 62L))
    val configured = setOf("@work")
    check(mix.composition(mapOf("unused" to "@work"), configured) == onlyOther)
    check(mix.composition(emptyMap(), configured) == onlyOther)
    check(mix.composition(mapOf("a1" to "@removed"), configured) == onlyOther)
    val categories = mix.composition(mapOf("a1" to "@work", "new" to "@work"))
    check(categories == listOf(ComparisonPart("@work", 1L, 62L), ComparisonPart("", 77L, 0L)))
    check(categories.sumOf { it.after - it.before } == mix.deltas.values.sum())
    println("PASS: matched hours, missing evidence, peak and night usage, old dates, stacked comparisons")
}
