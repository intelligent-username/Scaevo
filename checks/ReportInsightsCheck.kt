package com.scaevo.ui.report

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private fun sample(date: LocalDate, amount: Long, cutoff: Int = 24) =
    Observation(date, mapOf("read" to amount * 24), mapOf("read" to LongArray(24) { amount }), true, cutoff)

private fun checkTransition(zone: ZoneId, date: LocalDate) {
    val normal = date.minusDays(7)
    for ((current, previous) in listOf(date to normal, normal to date)) {
        val first = sample(current, 5)
        val second = sample(previous, 2)
        for ((a, b) in listOf(first.copy(cutoffHour = 12) to second, first to second.copy(cutoffHour = 12))) {
            val partial = analyze(listOf(a), listOf(b), zone)
            check(partial.comparedDays == 0 && partial.deltas.isEmpty() && partial.matchedCutoff == null)
            check(partial.before.isEmpty() && partial.after.isEmpty())
            check(partial.hourlyDays == if (a.cutoffHour == 24) 1 else 0)
        }
        val full = analyze(listOf(first), listOf(second), zone)
        check(full.comparedDays == 1 && full.deltas["read"] == 72L && full.matchedCutoff == null)
        val mixed = analyze(listOf(first.copy(cutoffHour = 12), sample(current.plusDays(1), 3)),
            listOf(second, sample(previous.plusDays(1), 2)), zone)
        check(mixed.comparedDays == 1 && mixed.deltas["read"] == 24L && mixed.matchedCutoff == null)
    }
}

private fun checkZones() {
    val newYork = ZoneId.of("America/New_York")
    val lordHowe = ZoneId.of("Australia/Lord_Howe")
    checkTransition(newYork, LocalDate.of(2026, 3, 8))
    checkTransition(newYork, LocalDate.of(2026, 11, 1))
    checkTransition(lordHowe, LocalDate.of(2026, 4, 5))
    checkTransition(lordHowe, LocalDate.of(2026, 10, 4))

    val instant = Instant.parse("2026-03-09T02:30:00Z")
    val utc = instant.atZone(ZoneId.of("UTC"))
    val local = instant.atZone(newYork)
    check(utc.toLocalDate() == LocalDate.of(2026, 3, 9) && utc.hour == 2)
    check(local.toLocalDate() == LocalDate.of(2026, 3, 8) && local.hour == 22)
    val prior = listOf(sample(LocalDate.of(2026, 3, 1), 2))
    val matched = analyze(listOf(sample(utc.toLocalDate(), 5, utc.hour)), prior, utc.zone)
    check(matched.comparedDays == 1 && matched.deltas["read"] == 6L && matched.matchedCutoff == 2)
    check(analyze(listOf(sample(local.toLocalDate(), 5, local.hour)), prior, local.zone).comparedDays == 0)
}

fun main() {
    checkZones()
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
    println("PASS: transition days, zones, matched hours, missing evidence, peak and night usage, old dates, stacked comparisons")
}
