package com.scaevo.blocking

import java.time.ZonedDateTime

fun main() {
    val now = ZonedDateTime.parse("2026-12-21T20:00Z")
    val time = now.toInstant().toEpochMilli()
    val day = 86_400_000L
    val rule = "limit:video"
    val base = RuleLedger().edit(rule, "60", time)
    check(base.delayDays == 0)
    val strict = base.edit("delay", "2", time)
    val pending = strict.edit(rule, "80", time)
    check(pending.effective(time + 2 * day - 1).active[rule] == "60")
    check(pending.effective(time + 2 * day).active[rule] == "80")
    check(pending.edit(rule, "90", time + day).pending.getValue(rule).dueMs == time + 3 * day)
    check(pending.cancel(rule) == strict)
    check(pending.edit(rule, "30", time).active[rule] == "30")
    check(strict.edit("delay", "0", time).delayDays == 2)
    check(strict.edit(rule, null, time).effective(time + 2 * day).active[rule] == null)
    val protected = strict.edit("protect:exclude", "1", time)
    check("exclude:video" in protected.edit("exclude:video", "1", time).pending)
    check("protect:exclude" in protected.edit("protect:exclude", "0", time).pending)

    val policy = BudgetPolicy(
        categories = mapOf("video" to "@social", "chat" to "@social"),
        limits = mapOf("video" to 20, "@social" to 30)
    )
    val used = mapOf("video" to 600_000L, "chat" to 1_200_000L)
    check(policy.evaluate("video", now, used).blocked)
    check(policy.evaluate("video", now, null).blocked)
    check(policy.evaluate("other", now, null).blocked.not())
    check(policy.evaluate("video", now, emptyMap()).remainingMs == 1_200_000L)
    val excluded = policy.copy(excluded = setOf("video"))
    check(!excluded.evaluate("video", now, null).blocked)
    check(excluded.copy(limits = mapOf("video" to 0)).evaluate("video", now, used).blocked)
    val focus = excluded.copy(focus = FocusSession("Study", setOf("@social"), time + 1_000))
    check(focus.evaluate("video", now, used).blocked)
    check(!focus.evaluate("video", now.plusSeconds(1), used).blocked)
    val overnight = excluded.copy(schedules = listOf(WindowRule("@social", setOf(1), 1200, 120)))
    check(overnight.evaluate("video", now.plusHours(5), used).blocked)
    check(!overnight.evaluate("video", now.plusHours(6), used).blocked)
    val sunday = WindowRule("video", setOf(7), 1380, 120)
    check(sunday.covers(WindowRule("video", setOf(1), 0, 120)))
    check(!sunday.covers(WindowRule("video", setOf(1), 0, 121)))
    check(!sunday.covers(sunday.copy(target = "chat")))
    val schedule = strict.edit("protect:focus", "1", time).edit("window:test", "old", time)
    check("window:test" in schedule.edit("window:test", null, time).pending)
    check(schedule.edit("window:test", "longer", time, true).active["window:test"] == "longer")
    val moved = policy.copy(categories = mapOf("video" to "@social"), spentFloors = mapOf("@social" to 1_200_000L))
    check(moved.evaluate("video", now, used).blocked)
    println("PASS: strict edits, cancellation, budgets, exclusions, focus, overnight schedules and spent time")
}
