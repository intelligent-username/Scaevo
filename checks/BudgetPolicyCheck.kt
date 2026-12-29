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
    check(pending.edit(rule, "80", time + day) == pending)
    val removal = strict.edit(rule, null, time)
    check(removal.edit(rule, null, time + day) == removal)
    check(removal.edit(rule, "60", time + day) == strict)
    check(strict.edit(rule, "0", time).active[rule] == "0")
    check(strict.edit(rule, "0", time).edit(rule, "1", time).pending[rule]?.value == "1")
    check(strict.edit("delay", "1", time).pending["delay"]?.dueMs == time + 2 * day)
    check(strict.edit("delay", "3", time).delayDays == 3)
    check(strict.edit("exclude:video", "1", time).pending.isEmpty())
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
    val beforeExplanation = policy.gateRelax("video", policy.evaluate("video", now, used), false)
    val explanation = policy.explain("video", now, used, false)
    check(explanation.decision == beforeExplanation)
    check(explanation.primary?.target == "@social")
    check(explanation.secondary.any { it.target == "video" && it.state == ExplanationState.INACTIVE })
    val unavailable = policy.explain("video", now, null, false)
    check(unavailable.primary?.kind == "Usage access unavailable")
    check(unavailable.secondary.none { it.state == ExplanationState.ACTIVE })
    check(unavailable.secondary.all { it.state == ExplanationState.UNKNOWN })
    val excludedExplanation = policy.copy(excluded = setOf("video")).explain("video", now, used, false)
    check(!excludedExplanation.decision.blocked && excludedExplanation.primary == null)
    val overlapExplanation = policy.copy(
        limits = mapOf("video" to 10, "@social" to 30),
        schedules = listOf(WindowRule("video", setOf(1), 1200, 60),
            WindowRule("@social", setOf(1), 1200, 120),
            WindowRule("video", setOf(2), 1200, 1300)),
        focus = FocusSession("Study", setOf("video"), time + 1_000),
        relaxTargets = setOf("@social")
    ).explain("video", now, used, false)
    check(overlapExplanation.primary?.kind == "Scheduled block")
    check(overlapExplanation.secondary.count { it.kind == "Scheduled block" } == 2)
    check(overlapExplanation.secondary.any { it.state == ExplanationState.UPCOMING })
    check(overlapExplanation.secondary.any { it.kind == "Focus" && it.state == ExplanationState.ACTIVE })
    check(overlapExplanation.secondary.any { it.kind == "Relax required" && it.state == ExplanationState.ACTIVE })
    val tied = BudgetPolicy(limits = mapOf("video" to 1, "@social" to 1),
        categories = mapOf("video" to "@social")).explain("video", now, used, true)
    check(tied.primary?.target == "video")
    val permanent = policy.copy(limits = mapOf("video" to 0, "@social" to 1),
        focus = FocusSession("Study", setOf("video"), time + day))
    check(permanent.explain("video", now, used, false).primary?.kind == "Always blocked")
    val unknownEnds = BudgetPolicy(relaxTargets = setOf("video"))
        .explain("video", now, null, false)
    check(unknownEnds.primary?.kind == "Relax required" && unknownEnds.primary.untilMs == null)
    val late = overnightExplanation(now, used)
    check(late.primary?.untilMs == now.plusHours(6).toInstant().toEpochMilli())
    val equalWindows = BudgetPolicy(schedules = listOf(
        WindowRule("@social", setOf(1), 1100, 1260),
        WindowRule("video", setOf(1), 1150, 1260)),
        categories = mapOf("video" to "@social"))
    val first = equalWindows.explain("video", now, used, true)
    val reversed = equalWindows.copy(schedules = equalWindows.schedules.reversed())
        .explain("video", now, used, true)
    check(first.primary == reversed.primary)
    check(first.secondary.size == 1 && first.primary?.untilMs == first.secondary.single().untilMs)
    for (sample in listOf(policy, permanent, equalWindows, gatedPolicy(), BudgetPolicy())) {
        for (snapshot in listOf(null, emptyMap(), used)) {
            for (available in listOf(false, true)) {
                val decision = sample.gateRelax("video", sample.evaluate("video", now, snapshot), available)
                check(sample.explain("video", now, snapshot, available).decision == decision)
                check(sample.gateRelax("video", sample.evaluate("video", now, snapshot), available) == decision)
            }
        }
    }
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
    val expiredFocus = focus.explain("video", now.plusSeconds(1), used, true)
        .secondary.single { it.kind == "Focus" }
    check(expiredFocus.target == "@social")
    check(expiredFocus.state == ExplanationState.INACTIVE && expiredFocus.untilMs == null)
    val encodedWindow = WindowRule("@social", setOf(3, 1), 1200, 120)
    check(encodedWindow.encode() == "@social|1,3|1200|120")
    check(decodeWindow(encodedWindow.encode()) == encodedWindow)
    val overnight = excluded.copy(schedules = listOf(WindowRule("@social", setOf(1), 1200, 120)))
    check(overnight.evaluate("video", now.plusHours(5), used).blocked)
    check(!overnight.evaluate("video", now.plusHours(6), used).blocked)
    val sunday = WindowRule("video", setOf(7), 1380, 120)
    check(sunday.covers(WindowRule("video", setOf(1), 0, 120)))
    check(!sunday.covers(WindowRule("video", setOf(1), 0, 121)))
    check(!sunday.covers(sunday.copy(target = "chat")))
    val monday = now.toLocalDate().atStartOfDay(now.zone)
    val samples = listOf(
        WindowRule("video", (1..5).toSet(), 540, 1020),
        WindowRule("video", setOf(6), 1320, 420),
        sunday,
        WindowRule("video", setOf(2, 4, 7), 540, 540),
        WindowRule("video", (1..7).toSet(), 1439, 0)
    )
    // Compare every minute of a week against an independent weekly coverage mask.
    for (rule in samples) {
        val covered = BooleanArray(7 * 1440)
        val length = (rule.endMinute - rule.startMinute).let { if (it <= 0) it + 1440 else it }
        for (weekday in rule.weekdays) repeat(length) { minute ->
            covered[((weekday - 1) * 1440 + rule.startMinute + minute) % covered.size] = true
        }
        for (minute in covered.indices) {
            val instant = monday.plusMinutes(minute.toLong())
            check((rule.activeUntil(instant) != null) == covered[minute]) { "$rule at $instant" }
        }
    }
    val overlap = overnight.copy(schedules = overnight.schedules + WindowRule("video", setOf(1), 1170, 240))
    check(overlap.evaluate("video", now, used).untilMs == now.plusHours(8).toInstant().toEpochMilli())
    check(!overlap.evaluate("video", now.plusHours(8), used).blocked)
    val schedule = strict.edit("protect:focus", "1", time).edit("window:test", "old", time)
    check("window:test" in schedule.edit("window:test", null, time).pending)
    check(schedule.edit("window:test", "longer", time, true).active["window:test"] == "longer")
    val member = "category:video"
    val assigned = strict.edit(member, "@social", time)
    val window = WindowRule("@social", setOf(1), 540, 600).encode()
    val scheduled = assigned.edit("window:study", window, time)
    check(scheduled.edit(member, null, time).pending.isEmpty())
    val guardedSchedule = scheduled.edit("protect:focus", "1", time)
    check(guardedSchedule.edit(member, null, time).pending[member]?.dueMs == time + 2 * day)
    check(guardedSchedule.edit(member, "@other", time).pending[member]?.value == "@other")
    check(guardedSchedule.edit("category:other", "@social", time).pending.isEmpty())
    val movedLater = assigned.edit("protect:category", "1", time).edit(member, null, time)
    check(movedLater.pending[member]?.dueMs == time + 2 * day)
    val withProtection = movedLater.edit("protect:focus", "1", time + day)
    check(withProtection.pending == movedLater.pending)
    check(withProtection.edit("window:study", window, time + day).pending[member]?.dueMs == time + 3 * day)
    val preset = guardedSchedule.edit("preset:test", "original", time)
    check(preset.edit("preset:test", "shorter", time).pending.containsKey("preset:test"))
    check(preset.edit("preset:test", "longer", time, extendsRestriction = true).pending.isEmpty())
    val moved = policy.copy(categories = mapOf("video" to "@social"), spentFloors = mapOf("@social" to 1_200_000L))
    check(moved.evaluate("video", now, used).blocked)
    val gated = policy.copy(relaxTargets = setOf("@social", "other"), excluded = setOf("video"))
    check(gated.requiresRelax("video"))
    check(gated.requiresRelax("other"))
    check(!gated.requiresRelax("unassigned"))
    check(gated.gateRelax("video", BudgetPolicy.Decision(), false).blocked)
    val allowed = BudgetPolicy.Decision(target = "video", remainingMs = 12_000L)
    check(gated.gateRelax("video", allowed, true) == allowed)
    val blocked = BudgetPolicy.Decision(true, "Stricter rule")
    check(gated.gateRelax("video", blocked, true) == blocked)
    check(gated.gateRelax("unassigned", allowed, false) == allowed)
    val protectedRelax = RuleLedger(mapOf("delay" to "2", "protect:focus" to "1",
        "relax:@social" to "1", "category:video" to "@social"))
    check("relax:@social" in protectedRelax.edit("relax:@social", null, time).pending)
    check("category:video" in protectedRelax.edit("category:video", null, time).pending)
    check(protectedRelax.edit("relax:other", "1", time).active["relax:other"] == "1")
    val receipt = UndoReceipt(ProtectionUndo(7, "protect:focus", 30_000), null, "1", 4)
    val post = RuleLedger(mapOf("protect:focus" to "1"))
    check(receipt.permits(7, 29_999, 4, post))
    check(!receipt.permits(7, 30_000, 4, post))
    check(!receipt.permits(8, 1, 4, post))
    check(!receipt.permits(7, 1, 5, post))
    check(!receipt.permits(7, 1, 4, RuleLedger()))
    check(!receipt.permits(7, 1, 4, post.copy(pending = mapOf("protect:focus" to PendingEdit(null, time)))))
    val withDue = post.copy(pending = mapOf("limit:other" to PendingEdit("30", time)))
    check(!invalidatesUndo(withDue, withDue.effective(time - 1)))
    val settled = withDue.effective(time)
    check(invalidatesUndo(withDue, settled))
    check(settled.active["limit:other"] == "30" && settled.pending.isEmpty())
    check(!receipt.permits(7, 1, 5, settled))
    val sameKeyDue = post.copy(pending = mapOf("protect:focus" to PendingEdit("0", time)))
    val sameKeySettled = sameKeyDue.effective(time)
    check(invalidatesUndo(sameKeyDue, sameKeySettled))
    check(sameKeySettled.active["protect:focus"] == "0" && sameKeySettled.pending.isEmpty())
    check(!receipt.permits(7, 1, 5, sameKeySettled))
    val guarded = RuleLedger(protectedRelax.active - "protect:focus", mapOf(
        "category:video" to PendingEdit(null, time + day),
        "relax:@social" to PendingEdit(null, time + 3 * day),
        "limit:video" to PendingEdit("45", time + day)
    )).edit("protect:focus", "1", time)
    check(guarded.pending.getValue("category:video").dueMs == time + 2 * day)
    check(guarded.pending.getValue("relax:@social").dueMs == time + 3 * day)
    check(guarded.pending.getValue("limit:video").dueMs == time + day)
    check(!receipt.permits(7, 1, 4, withDue))
    println("PASS: strict edits, cancellation, budgets, exclusions, focus, overnight schedules and spent time")
}

private fun gatedPolicy() = BudgetPolicy(relaxTargets = setOf("video"),
    focus = FocusSession("Study", setOf("video"), 1))

private fun overnightExplanation(now: ZonedDateTime, usage: Map<String, Long>): BlockExplanation =
    BudgetPolicy(schedules = listOf(WindowRule("video", setOf(1), 1200, 120)))
        .explain("video", now, usage, false)
