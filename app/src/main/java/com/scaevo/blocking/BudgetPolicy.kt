package com.scaevo.blocking

import java.time.ZonedDateTime

/** Targets are Android package names or category IDs prefixed with @. */
data class WindowRule(
    val target: String,
    val weekdays: Set<Int>,
    val startMinute: Int,
    val endMinute: Int
) {
    init {
        require(weekdays.isNotEmpty() && weekdays.all { it in 1..7 })
        require(startMinute in 0..1439 && endMinute in 0..1439)
    }

    fun activeUntil(now: ZonedDateTime): Long? {
        val today = now.toLocalDate()
        for (date in listOf(today.minusDays(1), today)) {
            if (date.dayOfWeek.value !in weekdays) continue
            val start = date.atTime(startMinute / 60, startMinute % 60).atZone(now.zone)
            val endDate = if (endMinute <= startMinute) date.plusDays(1) else date
            val end = endDate.atTime(endMinute / 60, endMinute % 60).atZone(now.zone)
            if (!now.isBefore(start) && now.isBefore(end)) return end.toInstant().toEpochMilli()
        }
        return null
    }

    fun covers(previous: WindowRule): Boolean {
        if (target != previous.target) return false
        fun WindowRule.duration() = (endMinute - startMinute + 1439) % 1440 + 1
        val week = 7 * 1440
        val covered = BooleanArray(week)
        for (day in weekdays) repeat(duration()) {
            covered[((day - 1) * 1440 + startMinute + it) % week] = true
        }
        return previous.weekdays.all { day ->
            (0 until previous.duration()).all {
                covered[((day - 1) * 1440 + previous.startMinute + it) % week]
            }
        }
    }
}

data class FocusSession(val name: String, val targets: Set<String>, val untilMs: Long)

data class BudgetPolicy(
    val categories: Map<String, String> = emptyMap(),
    val excluded: Set<String> = emptySet(),
    val limits: Map<String, Int> = emptyMap(),
    val schedules: List<WindowRule> = emptyList(),
    val focus: FocusSession? = null,
    val spentFloors: Map<String, Long> = emptyMap(),
    val relaxTargets: Set<String> = emptySet()
) {
    data class Decision(
        val blocked: Boolean = false,
        val reason: String = "",
        val target: String? = null,
        val untilMs: Long? = null,
        val remainingMs: Long? = null
    )

    fun requiresRelax(pkg: String): Boolean =
        pkg in relaxTargets || categories[pkg]?.let { it in relaxTargets } == true

    fun gateRelax(pkg: String, base: Decision, available: Boolean): Decision =
        if (!base.blocked && requiresRelax(pkg) && !available) {
            Decision(true, "Relax required", pkg)
        } else base

    fun consumed(target: String, usage: Map<String, Long>): Long {
        val measured = if (target.startsWith("@")) {
            usage.entries.sumOf { (pkg, time) ->
                if (categories[pkg] == target && pkg !in excluded) time else 0L
            }
        } else usage[target] ?: 0L
        return measured + (spentFloors[target] ?: 0L)
    }

    fun evaluate(pkg: String, now: ZonedDateTime, usage: Map<String, Long>?): Decision {
        val targets = setOfNotNull(pkg, categories[pkg])
        targets.firstOrNull { limits[it] == 0 }?.let {
            return Decision(true, "Always blocked", it)
        }
        focus?.let {
            if (it.untilMs > now.toInstant().toEpochMilli() && it.targets.any(targets::contains)) {
                return Decision(true, it.name, untilMs = it.untilMs)
            }
        }
        schedules.filter { it.target in targets }.mapNotNull { it.activeUntil(now) }.maxOrNull()?.let {
            return Decision(true, "Scheduled block", untilMs = it)
        }
        if (pkg in excluded) return Decision()
        val budgets = targets.filter { it in limits }
        if (budgets.isEmpty()) return Decision()
        if (usage == null) return Decision(true, "Usage access unavailable")
        val (target, remaining) = budgets.map {
            it to (limits.getValue(it) * 60_000L - consumed(it, usage))
        }.minBy { it.second }
        val reset = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        return if (remaining <= 0) Decision(true, "Daily limit reached", target, reset, 0L)
        else Decision(target = target, remainingMs = remaining)
    }
}

data class ProtectionUndo(val id: Long, val key: String, val untilElapsedMs: Long)

internal fun invalidatesUndo(before: RuleLedger, after: RuleLedger): Boolean = before != after

internal data class UndoReceipt(
    val token: ProtectionUndo,
    val before: String?,
    val after: String,
    val revision: Long,
    val pendingBefore: Map<String, PendingEdit> = emptyMap(),
    val pendingAfter: Map<String, PendingEdit> = emptyMap()
) {
    fun permits(id: Long, now: Long, revision: Long, ledger: RuleLedger): Boolean =
        token.id == id && now < token.untilElapsedMs && this.revision == revision &&
            ledger.active[token.key] == after && token.key !in ledger.pending && ledger.pending == pendingAfter
}

data class PendingEdit(val value: String?, val dueMs: Long)

/** Immutable settings ledger. A null edit removes a rule, not its usage history. */
data class RuleLedger(
    val active: Map<String, String> = emptyMap(),
    val pending: Map<String, PendingEdit> = emptyMap()
) {
    val delayDays: Int get() = active["delay"]?.toInt() ?: 0

    fun effective(now: Long): RuleLedger {
        val ready = pending.filterValues { it.dueMs <= now }
        if (ready.isEmpty()) return this
        val values = active.toMutableMap()
        ready.forEach { (key, edit) ->
            if (edit.value == null) values.remove(key) else values[key] = edit.value
        }
        return RuleLedger(values, pending - ready.keys)
    }

    fun cancel(key: String) = copy(pending = pending - key)

    fun edit(key: String, value: String?, now: Long, extendsRestriction: Boolean = false): RuleLedger {
        val current = effective(now)
        val old = current.active[key]
        if (key == "delay") require(value == null || value.toInt() in 0..7)
        if (key.startsWith("limit:")) require(value == null || value.toInt() in 0..1440)
        if (value == old) return current.cancel(key)
        val protected = when (key.substringBefore(':')) {
            "delay" -> (value?.toInt() ?: 0) < current.delayDays
            "protect" -> old == "1" && value != "1"
            "limit" -> old != null && (value == null || value.toInt() > old.toInt())
            "category" -> old != null && (current.active["protect:category"] == "1" ||
                current.active["protect:focus"] == "1" && current.active["relax:$old"] == "1")
            "exclude" -> value == "1" && current.active["protect:exclude"] == "1"
            "window", "preset" -> old != null && !extendsRestriction && current.active["protect:focus"] == "1"
            "relax" -> old == "1" && value != "1" && current.active["protect:focus"] == "1"
            else -> false
        }
        if (protected && current.delayDays > 0) {
            val edit = PendingEdit(value, now + current.delayDays * 86_400_000L)
            return current.copy(pending = current.pending + (key to edit))
        }
        val values = if (value == null) current.active - key else current.active + (key to value)
        val updated = RuleLedger(values, current.pending - key)
        return updated.extendNewRelaxProtection(current, key, value, now)
    }

    private fun extendNewRelaxProtection(before: RuleLedger, key: String, value: String?, now: Long): RuleLedger {
        if (value != "1" || before.active[key] == "1" || delayDays == 0) return this
        if (key != "protect:focus" && (!key.startsWith("relax:") || active["protect:focus"] != "1")) return this
        val deadline = now + delayDays * 86_400_000L
        val revised = pending.mapValues { (pendingKey, edit) ->
            val target = pendingKey.substringAfter(':')
            val guarded = when {
                pendingKey.startsWith("relax:") -> key == "protect:focus" && active[pendingKey] == "1"
                pendingKey.startsWith("category:") -> {
                    val group = active["category:$target"]
                    group != null && active["relax:$group"] == "1" &&
                        (key == "protect:focus" || key == "relax:$group")
                }
                else -> false
            }
            if (guarded) edit.copy(dueMs = maxOf(edit.dueMs, deadline)) else edit
        }
        return copy(pending = revised)
    }
}
