package com.scaevo.ui.report

import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

data class Observation(
    val date: LocalDate, val usage: Map<String, Long>, val bins: Map<String, LongArray>?,
    val complete: Boolean, val cutoffHour: Int = 24
)

data class Insights(
    val comparedDays: Int, val deltas: Map<String, Long>, val hourlyDays: Int,
    val peak: Int?, val nightMs: Long, val weekdayMeans: Map<Int, Double>,
    val before: Map<String, Long>, val after: Map<String, Long>, val matchedCutoff: Int?
)

internal data class ComparisonPart(val id: String, val before: Long, val after: Long)

/** Rank once across both periods so disappearing apps and new apps keep their own band. */
internal fun Insights.composition(
    categories: Map<String, String>,
    configuredIds: Set<String> = categories.values.toSet()
): List<ComparisonPart> {
    val packages = (before.keys + after.keys).filter { (before[it] ?: 0L) + (after[it] ?: 0L) > 0 }
    // A configured category can be empty or have no usage in either period.
    val grouped = configuredIds.isNotEmpty()
    val ranked = packages.groupBy { pkg ->
        if (grouped) categories[pkg]?.takeIf { it in configuredIds }.orEmpty() else pkg
    }
        .map { (id, members) ->
            ComparisonPart(id, members.sumOf { before[it] ?: 0L }, members.sumOf { after[it] ?: 0L })
        }.sortedWith(compareBy<ComparisonPart> { it.id.isEmpty() }
            .thenByDescending { it.before + it.after }.thenBy { it.id })
    if (grouped || ranked.size <= 10) return ranked
    val others = ranked.drop(10)
    return ranked.take(10) + ComparisonPart("", others.sumOf { it.before }, others.sumOf { it.after })
}

private fun Observation.through(hour: Int): Map<String, Long>? {
    if (hour == 24) return usage
    val hourly = bins ?: return null
    return usage.mapValues { (pkg, total) ->
        val bucket = hourly[pkg] ?: return null
        if (bucket.size != 24 || bucket.sum() != total) return null
        (0 until hour).sumOf { bucket[it] }
    }
}

private fun LocalDate.normalClockDay(zone: ZoneId) =
    Duration.between(atStartOfDay(zone), plusDays(1).atStartOfDay(zone)) == Duration.ofDays(1)

private fun Observation.recordFullDay(hours: LongArray, weekdays: MutableMap<Int, MutableList<Long>>): Int {
    if (cutoffHour != 24) return 0
    weekdays.getOrPut(date.dayOfWeek.value) { mutableListOf() }.add(usage.values.sum())
    val hourly = bins ?: return 0
    hourly.values.forEach { bucket -> for (h in hours.indices) hours[h] += bucket[h] }
    return 1
}

fun analyze(days: List<Observation>, prior: List<Observation>): Insights =
    analyze(days, prior, ZoneId.systemDefault())

/** Pair by period position. A live day can only contribute completed hours on both sides. */
fun analyze(days: List<Observation>, prior: List<Observation>, zone: ZoneId): Insights {
    val before = mutableMapOf<String, Long>()
    val after = mutableMapOf<String, Long>()
    var matchedCutoff: Int? = null
    val hours = LongArray(24)
    val weekdays = mutableMapOf<Int, MutableList<Long>>()
    var compared = 0
    var hourlyDays = 0
    days.forEachIndexed { index, day ->
        if (!day.complete) return@forEachIndexed
        hourlyDays += day.recordFullDay(hours, weekdays)
        val other = prior.getOrNull(index) ?: return@forEachIndexed
        val cutoff = minOf(day.cutoffHour, other.cutoffHour)
        if (!other.complete || cutoff !in 1..24) return@forEachIndexed
        if (cutoff < 24 && (!day.date.normalClockDay(zone) || !other.date.normalClockDay(zone))) return@forEachIndexed
        val current = day.through(cutoff) ?: return@forEachIndexed
        val previous = other.through(cutoff) ?: return@forEachIndexed
        compared++
        if (cutoff < 24) matchedCutoff = cutoff
        current.forEach { (pkg, amount) -> after[pkg] = (after[pkg] ?: 0L) + amount }
        previous.forEach { (pkg, amount) -> before[pkg] = (before[pkg] ?: 0L) + amount }
    }
    val changes = (after.keys + before.keys).associateWith { (after[it] ?: 0L) - (before[it] ?: 0L) }
    return Insights(compared, changes, hourlyDays,
        hours.indices.maxByOrNull { hours[it] }?.takeIf { hours[it] > 0 },
        hours.indices.filter { it < 6 || it >= 22 }.sumOf { hours[it] },
        weekdays.mapValues { it.value.average() }, before, after, matchedCutoff)
}
