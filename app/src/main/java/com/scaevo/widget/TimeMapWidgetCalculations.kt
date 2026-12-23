package com.scaevo.widget

data class TimeMapHour(val durationMs: Long, val intensity: Float, val current: Boolean, val future: Boolean)

fun timeMapHours(packages: Collection<LongArray>, currentHour: Int): List<TimeMapHour> {
    require(currentHour in 0..23)
    val bins = LongArray(24) { hour -> packages.sumOf { it.getOrElse(hour) { 0L }.coerceAtLeast(0L) } }
    val peak = bins.maxOrNull() ?: 0L
    return bins.mapIndexed { hour, value ->
        TimeMapHour(value, if (peak == 0L) 0f else value.toFloat() / peak, hour == currentHour, hour > currentHour)
    }
}
