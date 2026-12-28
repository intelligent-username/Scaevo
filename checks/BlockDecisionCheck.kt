package com.scaevo.blocking

import com.scaevo.focus.BankClock
import com.scaevo.focus.BankMode
import com.scaevo.focus.BankState
import com.scaevo.focus.project
import java.time.ZonedDateTime

private val start = ZonedDateTime.parse("2026-12-21T20:00Z")
private val epoch = start.toInstant().toEpochMilli()
private val clock = BankClock(0, epoch, 1, start.zone)
private val relax = BankState(BankMode.Relax, true, 1000, 0, clock, 1, false)
private val group = BudgetPolicy(
    categories = mapOf("video" to "@social", "chat" to "@social"),
    limits = mapOf("@social" to 2),
    spentFloors = mapOf("@social" to 30_000L)
)
private val mixed = group.copy(relaxTargets = setOf("@social"))
private val offsets = listOf(-1L, 0L, 1L)
private fun ZonedDateTime.shift(ms: Long) = plusNanos(ms * 1_000_000)

fun main() {
    checkEvidence()
    checkHardRules()
    checkExpiry()
    checkWarnings()
    checkCalendar()
    checkEdits()
}

private fun checkEvidence() {
    val paused = relax.copy(running = false)
    val spent = mapOf("chat" to 90_000L)
    check(group.needsUsage("video") && !group.needsUsage("other"))
    check(group.resolve("video", start, null, null) == BlockDecision.Checking)
    val failed = group.resolve("video", start, null, null, usageFailed = true)
    check((failed as BlockDecision.Block).explanation.primary?.kind == "Usage access unavailable")
    check(mixed.resolve("video", start, null, relax) == BlockDecision.Checking)
    check(mixed.resolve("video", start, emptyMap(), null) == BlockDecision.Checking)
    check(mixed.resolve("video", start, spent, null) is BlockDecision.Block)
    check(mixed.resolve("video", start, emptyMap(), null, bankFailed = true) is BlockDecision.Block)
    for (bank in listOf(paused, relax.copy(balanceMs = 0), relax.copy(mode = BankMode.Focus))) {
        val denial = mixed.resolve("video", start, null, bank) as BlockDecision.Block
        check(denial.explanation.primary?.kind == "Relax required")
    }
    val excluded = mixed.copy(excluded = setOf("video"))
    check(!excluded.needsUsage("video"))
    check(excluded.resolve("video", start, null, paused) is BlockDecision.Block)
    check(excluded.resolve("video", start, null, relax) is BlockDecision.Allow)
}

private fun checkHardRules() {
    val preset = FocusSession("Usage access unavailable", setOf("@social"), epoch + 1000)
    val policy = group.copy(focus = preset)
    val excluded = policy.copy(excluded = setOf("video"))
    for (rules in listOf(policy, excluded)) {
        val blocked = rules.resolve("video", start, null, null) as BlockDecision.Block
        check(blocked.explanation.primary?.detail == preset.name)
        check(blocked.explanation.secondary.none { it.state == ExplanationState.ACTIVE })
        for (target in listOf("video", "@social")) {
            val permanent = rules.copy(limits = rules.limits + (target to 0))
            val result = permanent.resolve("video", start, null, null) as BlockDecision.Block
            check(result.explanation.primary?.kind == "Always blocked")
        }
    }
    for (offset in offsets) {
        val now = start.shift(1000 + offset)
        val usage = mapOf("chat" to 90_000L + offset)
        val result = policy.resolve("video", now, usage, null) as BlockDecision.Block
        check(result.explanation.primary?.kind == if (offset < 0) "Focus" else "Daily limit reached")
        check(policy.nextWake("video", now) == if (offset < 0) 1L else 14_399_000L - offset)
        check((excluded.resolve("video", now, null, null) is BlockDecision.Allow) == (offset >= 0))
    }
}

private fun checkExpiry() {
    val app = BudgetPolicy(limits = mapOf("video" to 1))
    for (offset in offsets) {
        val now = start.shift(1000 + offset)
        val live = relax.project(clock.copy(elapsedMs = 1000 + offset))
        val usage = mapOf("video" to 60_000L + offset)
        val expected = if (offset < 0) 1L else 14_399_000L - offset
        check(mixed.nextWake("video", now, emptyMap(), live) ==
            if (offset < 0) 1L else 90_000L)
        check((mixed.resolve("video", now, emptyMap(), live) is BlockDecision.Block) == (offset >= 0))
        check(app.nextWake("video", now, usage) == expected)
        check((app.resolve("video", now, usage, null) is BlockDecision.Block) == (offset >= 0))
        check(group.nextWake("video", now, mapOf("chat" to 90_000L + offset)) == expected)
        check(group.nextWake("video", now, reconcileInMs = -offset) == expected)
    }
}

private fun checkWarnings() {
    for (offset in offsets) {
        val usage = mapOf("chat" to 30_000L + offset)
        val delay = group.nextWake("video", start.shift(offset), usage, warningMinutes = listOf(2, 1))
        check(delay == if (offset < 0) 1L else 60_000L - offset)
    }
}

private fun checkCalendar() {
    val window = WindowRule("@social", setOf(1), 1200, 120)
    val policy = group.copy(schedules = listOf(window), excluded = setOf("video"))
    for (offset in offsets) {
        val onset = start.shift(offset)
        val end = onset.plusHours(6)
        check((policy.resolve("video", onset, null, null) is BlockDecision.Block) == (offset >= 0))
        check((policy.resolve("video", end, null, null) is BlockDecision.Block) == (offset < 0))
        check(policy.nextWake("video", end) == if (offset < 0) 1L else 60_000L - offset)
        val midnight = start.plusHours(4).shift(offset)
        check(group.nextWake("video", midnight) == if (offset < 0) 1L else 86_400_000L - offset)
    }
    val spring = ZonedDateTime.parse("2026-03-08T00:00-05:00[America/New_York]")
    val fall = ZonedDateTime.parse("2026-11-01T00:00-04:00[America/New_York]")
    check(group.nextWake("video", spring) == 23 * 3_600_000L)
    check(group.nextWake("video", fall) == 25 * 3_600_000L)
}

private fun checkEdits() {
    val key = "limit:video"
    val ledger = RuleLedger(mapOf(key to "0"), mapOf(key to PendingEdit(null, epoch)))
    for (offset in offsets) {
        val now = start.shift(offset)
        val active = ledger.effective(epoch + offset).active
        val policy = BudgetPolicy(limits = active.mapKeys { "video" }.mapValues { it.value.toInt() })
        val delay = policy.nextWake("video", now, pending = ledger.pending.values)
        check(delay == if (offset < 0) 1L else 14_400_000L - offset)
        check((policy.resolve("video", now, null, null) is BlockDecision.Allow) == (offset >= 0))
    }
}
