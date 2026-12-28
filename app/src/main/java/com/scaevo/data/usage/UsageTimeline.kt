package com.scaevo.data.usage

import java.time.Instant
import java.time.ZoneId

/** Half-open wall-clock intervals, aligned with Android's usage event timestamps. */
internal data class CoveredTime(val pkg: String, val start: Long, val end: Long) {
    fun encode() = "$start:$end:$pkg"

    companion object {
        fun decode(value: String): CoveredTime? {
            val parts = value.split(':', limit = 3)
            if (parts.size != 3 || parts[2].isBlank()) return null
            val start = parts[0].toLongOrNull() ?: return null
            val end = parts[1].toLongOrNull() ?: return null
            return if (end > start) CoveredTime(parts[2], start, end) else null
        }
    }
}

/** Intersect only the covered package's actual foreground time, never another app's. */
internal class Coverage private constructor(
    private val byPackage: Map<String, List<CoveredTime>>,
    private val active: CoveredTime?
) {
    constructor(intervals: List<CoveredTime>) : this(
        intervals.groupBy { it.pkg }.mapValues { merge(it.value) }, null
    )

    fun during(cover: CoveredTime) = Coverage(byPackage, cover)

    fun finish(now: Long): Coverage {
        val cover = active ?: return this
        if (now <= cover.start) return Coverage(byPackage, null)
        val completed = cover.copy(end = now)
        val spans = byPackage[cover.pkg].orEmpty()
        val updated = if (spans.isEmpty() || spans.last().end < cover.start) spans + completed
            else merge(spans + completed)
        return Coverage(byPackage + (cover.pkg to updated), null)
    }

    fun since(cutoff: Long): Coverage = Coverage(
        byPackage.mapValues { (_, spans) -> spans.dropWhile { it.end <= cutoff } }
            .filterValues { it.isNotEmpty() }, active
    )

    fun records(): Set<String> = buildSet {
        byPackage.values.forEach { spans -> spans.forEach { add(it.encode()) } }
    }

    fun overlap(pkg: String, start: Long, end: Long): Long {
        if (end <= start) return 0L
        val stop = if (active?.pkg == pkg) active.start.coerceIn(start, end) else end
        var total = end - stop
        if (stop == start) return total
        val spans = byPackage[pkg] ?: return total
        val position = spans.binarySearchBy(start) { it.end }
        val first = if (position < 0) -position - 1 else position + 1
        for (index in first until spans.size) {
            val span = spans[index]
            if (span.start >= stop) break
            total += minOf(stop, span.end) - maxOf(start, span.start)
        }
        return total
    }

    companion object {
        private fun merge(spans: List<CoveredTime>): List<CoveredTime> {
            val merged = mutableListOf<CoveredTime>()
            for (span in spans.sortedBy { it.start }) {
                val previous = merged.lastOrNull()
                if (previous == null || previous.end < span.start) merged.add(span)
                else if (span.end > previous.end) merged[merged.lastIndex] = previous.copy(end = span.end)
            }
            return merged
        }
    }
}

data class UsageSnapshot(
    val byPackage: Map<String, LongArray>,
    val openings: Map<String, Int>,
    val unlocks: Int,
    val hasEvents: Boolean
)

/** A single, non-overlapping foreground timeline, clipped to [start, end). */
internal class UsageTimeline(
    private val start: Long,
    private val end: Long,
    private val zone: ZoneId,
    private val coverage: Coverage = Coverage(emptyList())
) {
    private val hours = mutableMapOf<String, LongArray>()
    private val visits = mutableMapOf<String, Int>()
    private var active: String? = null
    private var activity: String? = null
    private var since: Long? = null
    private var lastVisit: String? = null
    private var pausedAt = start
    private var interactive = true
    private var locked = false
    private var unlocks = 0
    private var observed = false
    private var cachedStart = Long.MAX_VALUE
    private var cachedEnd = Long.MIN_VALUE
    private var cachedHour = 0

    fun observe(time: Long) {
        if (time >= start && time < end) observed = true
    }

    fun resume(time: Long, pkg: String?, name: String?) {
        if (pkg != active) close(time)
        active = pkg
        activity = name
        if (pkg == null) lastVisit = null
        else if (interactive && !locked) begin(time)
    }

    fun pause(time: Long, pkg: String?, name: String?) {
        if (pkg != active || (name != null && activity != null && name != activity)) return
        close(time)
        active = null
        activity = null
        pausedAt = time
    }

    fun screen(time: Long, on: Boolean) {
        if (interactive == on) return
        if (!on) interrupt(time)
        interactive = on
        if (on && !locked) begin(time)
    }

    fun keyguard(time: Long, shown: Boolean) {
        if (shown) interrupt(time)
        else if (locked && time >= start && time < end) unlocks++
        locked = shown
        if (!shown && interactive) begin(time)
    }

    fun reboot(time: Long, startup: Boolean) {
        // Without a shutdown event there is no reliable end for the old activity.
        if (!startup) close(time)
        since = null
        active = null
        activity = null
        lastVisit = null
        interactive = startup
        locked = true
    }

    private fun interrupt(time: Long) {
        close(time)
        active = null
        activity = null
        lastVisit = null
    }

    private fun begin(time: Long) {
        val pkg = active ?: return
        if (lastVisit == pkg && since != null) return
        // An internal navigation often pauses one activity before resuming another.
        if (time >= start && time < end && (lastVisit != pkg || time - pausedAt > 1_000L)) {
            visits[pkg] = (visits[pkg] ?: 0) + 1
        }
        lastVisit = pkg
        since = maxOf(time, start)
    }

    private fun close(time: Long) {
        var cursor = since ?: return
        since = null
        val pkg = active ?: return
        val stop = minOf(time, end)
        if (cursor >= stop) return
        val buckets = hours.getOrPut(pkg) { LongArray(24) }
        while (cursor < stop) {
            // Frequent app switches usually fall in the same local hour.
            if (cursor < cachedStart || cursor >= cachedEnd) {
                val instant = Instant.ofEpochMilli(cursor)
                val local = instant.atZone(zone)
                cachedStart = cursor
                cachedHour = local.hour
                // Rounding a repeated local hour can jump backwards on 30-minute DST changes.
                val hourEnd = cursor + 3_600_000L - local.toLocalTime().toNanoOfDay() / 1_000_000L % 3_600_000L
                cachedEnd = minOf(hourEnd, zone.rules.nextTransition(instant)?.instant?.toEpochMilli() ?: Long.MAX_VALUE)
            }
            val until = minOf(stop, cachedEnd)
            buckets[cachedHour] += until - cursor - coverage.overlap(pkg, cursor, until)
            cursor = until
        }
    }

    fun finish(): UsageSnapshot {
        close(end)
        return UsageSnapshot(hours, visits, unlocks, observed || hours.isNotEmpty())
    }
}
