package com.scaevo.data.usage

import java.time.Instant
import java.time.ZoneId

data class UsageSnapshot(
    val byPackage: Map<String, LongArray>,
    val openings: Map<String, Int>,
    val unlocks: Int,
    val hasEvents: Boolean
) {
    fun hourly(): LongArray = LongArray(24) { hour -> byPackage.values.sumOf { it[hour] } }
}

/** A single, non-overlapping foreground timeline, clipped to [start, end). */
internal class UsageTimeline(
    private val start: Long,
    private val end: Long,
    private val zone: ZoneId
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
        else if (time >= start && time < end) unlocks++
        locked = shown
        if (!shown && interactive) begin(time)
    }

    fun reboot(time: Long, startup: Boolean) {
        // Without a shutdown event there is no reliable end for the old activity.
        if (!startup) close(time)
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
                val local = Instant.ofEpochMilli(cursor).atZone(zone)
                cachedStart = cursor
                cachedHour = local.hour
                cachedEnd = local.withMinute(0).withSecond(0).withNano(0)
                    .plusHours(1).toInstant().toEpochMilli()
            }
            val until = minOf(stop, cachedEnd)
            buckets[cachedHour] += until - cursor
            cursor = until
        }
    }

    fun finish(): UsageSnapshot {
        close(end)
        return UsageSnapshot(hours, visits, unlocks, observed || hours.isNotEmpty())
    }
}
