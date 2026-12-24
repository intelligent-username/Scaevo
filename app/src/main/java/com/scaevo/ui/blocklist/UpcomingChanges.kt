package com.scaevo.ui.blocklist

import com.scaevo.blocking.RuleLedger
import com.scaevo.blocking.WindowRule
import com.scaevo.blocking.decodeWindow
import java.time.ZonedDateTime

enum class UpcomingKind { PENDING, SCHEDULE }

data class UpcomingInterval(val startMs: Long, val endMs: Long, val active: Boolean)

data class UpcomingChange(
    val id: String,
    val eventMs: Long,
    val kind: UpcomingKind,
    val target: String,
    val before: String?,
    val after: String?,
    val interval: UpcomingInterval? = null,
    val pendingKey: String? = null
)

private fun window(value: String?): WindowRule? =
    value?.let { runCatching { decodeWindow(it) }.getOrNull() }

private fun interval(rule: WindowRule, now: ZonedDateTime, endMs: Long): UpcomingInterval? {
    for (offset in -1L..7L) {
        val date = now.toLocalDate().plusDays(offset)
        if (date.dayOfWeek.value !in rule.weekdays) continue
        val start = date.atTime(rule.startMinute / 60, rule.startMinute % 60).atZone(now.zone)
        val endDate = if (rule.endMinute <= rule.startMinute) date.plusDays(1) else date
        val end = endDate.atTime(rule.endMinute / 60, rule.endMinute % 60).atZone(now.zone)
        val active = !now.isBefore(start) && now.isBefore(end)
        if (active || (!start.isBefore(now) && start.toInstant().toEpochMilli() < endMs)) {
            return UpcomingInterval(start.toInstant().toEpochMilli(), end.toInstant().toEpochMilli(), active)
        }
    }
    return null
}

fun upcomingChanges(ledger: RuleLedger, now: ZonedDateTime): List<UpcomingChange> {
    val nowMs = now.toInstant().toEpochMilli()
    val endMs = now.plusDays(7).toInstant().toEpochMilli()
    val pending = ledger.pending.mapNotNull { (key, edit) ->
        if (edit.dueMs < nowMs || edit.dueMs >= endMs) return@mapNotNull null
        val before = ledger.active[key]
        val target = if (key.startsWith("window:")) {
            window(before)?.target ?: window(edit.value)?.target ?: key.substringAfter(':')
        } else key.substringAfter(':')
        UpcomingChange("pending:$key", edit.dueMs, UpcomingKind.PENDING, target, before, edit.value,
            pendingKey = key)
    }
    val scheduled = ledger.active.mapNotNull { (key, value) ->
        if (!key.startsWith("window:")) return@mapNotNull null
        val rule = window(value) ?: return@mapNotNull null
        if (rule.weekdays.size == 7) return@mapNotNull null
        val occurrence = interval(rule, now, endMs) ?: return@mapNotNull null
        val event = if (occurrence.active) occurrence.endMs else occurrence.startMs
        UpcomingChange("schedule:$key", event, UpcomingKind.SCHEDULE, rule.target, value, value, occurrence)
    }
    return (pending + scheduled).sortedWith(compareBy<UpcomingChange> { it.eventMs }.thenBy { it.id })
}

fun visibleUpcomingCount(items: List<UpcomingChange>, now: ZonedDateTime): Int {
    if (items.size <= 21) return items.size
    val lastDate = java.time.Instant.ofEpochMilli(items.first().eventMs).atZone(now.zone).toLocalDate().plusDays(2)
    return maxOf(21, items.count {
        !java.time.Instant.ofEpochMilli(it.eventMs).atZone(now.zone).toLocalDate().isAfter(lastDate)
    })
}
