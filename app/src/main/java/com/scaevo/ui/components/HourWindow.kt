package com.scaevo.ui.components

/** Return inclusive display bounds without changing the underlying hourly values. */
fun hourWindow(hours: LongArray, availableLast: Int, fullDay: Boolean = false): IntRange {
    if (hours.isEmpty() || availableLast < 0) return IntRange.EMPTY
    val last = availableLast.coerceAtMost(hours.lastIndex)
    if (fullDay) return 0..last
    val active = (0..last).filter { hours[it] > 0L }
    if (active.isEmpty()) return 0..last
    val later = active.filter { it >= 2 }
    val nightLast = active.filter { it <= 1 }.lastOrNull()
    val separateNight = nightLast != null && nightLast + 2 <= last &&
        hours[nightLast + 1] == 0L && hours[nightLast + 2] == 0L &&
        later.any { it > nightLast + 2 && hours[it] >= 60_000L }
    val candidates = if (separateNight) later else active
    val peak = candidates.maxOf { hours[it] }
    val threshold = maxOf(60_000L, peak / 10)
    val meaningful = candidates.filter { hours[it] >= threshold }
    val bounds = meaningful.ifEmpty { candidates }
    return bounds.first()..bounds.last()
}
