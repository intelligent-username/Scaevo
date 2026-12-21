package com.scaevo.ui.report

import java.time.LocalDate

data class Observation(
    val date: LocalDate, val usage: Map<String, Long>, val bins: Map<String, LongArray>?,
    val complete: Boolean, val cutoffHour: Int = 24
)

data class Insights(
    val comparedDays: Int, val deltas: Map<String, Long>, val hourlyDays: Int,
    val peak: Int?, val nightMs: Long, val weekdayMeans: Map<Int, Double>
)

/** Pair by period position. A live day can only contribute completed hours on both sides. */
fun analyze(days: List<Observation>, prior: List<Observation>): Insights {
    val changes = mutableMapOf<String, Long>()
    val hours = LongArray(24)
    val weekdays = mutableMapOf<Int, MutableList<Long>>()
    var compared = 0
    var hourlyDays = 0
    days.forEachIndexed { index, day ->
        if (!day.complete) return@forEachIndexed
        if (day.cutoffHour == 24) {
            weekdays.getOrPut(day.date.dayOfWeek.value) { mutableListOf() }.add(day.usage.values.sum())
            day.bins?.let { bins ->
                hourlyDays++
                bins.values.forEach { bucket -> for (h in hours.indices) hours[h] += bucket[h] }
            }
        }
        val other = prior.getOrNull(index) ?: return@forEachIndexed
        if (!other.complete || day.cutoffHour == 0) return@forEachIndexed
        if (day.cutoffHour < 24 && (day.bins == null || other.bins == null)) return@forEachIndexed
        compared++
        fun accumulate(record: Observation, sign: Int) {
            for ((pkg, duration) in record.usage) {
                val amount = if (day.cutoffHour == 24) duration else {
                    val bins = record.bins!!.getValue(pkg)
                    (0 until day.cutoffHour).sumOf { bins[it] }
                }
                changes[pkg] = (changes[pkg] ?: 0L) + sign * amount
            }
        }
        accumulate(day, 1)
        accumulate(other, -1)
    }
    return Insights(compared, changes, hourlyDays,
        hours.indices.maxByOrNull { hours[it] }?.takeIf { hours[it] > 0 },
        hours.indices.filter { it < 6 || it >= 22 }.sumOf { hours[it] },
        weekdays.mapValues { it.value.average() })
}
