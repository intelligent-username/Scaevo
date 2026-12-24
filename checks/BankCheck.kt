package com.scaevo.focus

import java.time.LocalDate
import java.time.ZoneId

private class CreditHost(var bank: BankLedger, var rulesFresh: Boolean = true) {
    var used = false
    var failSave = false
    val events = mutableListOf<String>()
    val observed = mutableListOf<BankState>()
    val observers = mutableListOf<(BankState) -> Unit>()

    fun apply(amount: Long, expected: Long): CreditMergeResult =
        commitCreditMerge(bank, amount, rulesFresh, used, expected,
            save = { if (failSave) error("disk"); events.add("save") },
            publish = {
                bank = it
                used = true
                events.add("publish")
                observed.add(it.state)
                observers.forEach { observer -> observer(it.state) }
            },
            reschedule = { events.add("schedule"); check(it == bank.state) },
            refreshWidgets = { events.add("widget") },
            onConsumerFailure = { throw it })
}

private fun creditChecks(fresh: BankLedger) {
    check(parseBackupCredit(false, null) == null)
    check(parseBackupCredit(true, 0) == 0L && parseBackupCredit(true, 42L) == 42L)
    listOf(-1, 1.0, "1", null, Long.MAX_VALUE, MAX_BACKUP_CREDIT_MS + 1).forEach {
        check(runCatching { parseBackupCredit(true, it) }.isFailure)
    }
    check(creditText(3_900_000) == "1 h 5 min")
    check(creditText(150_000) == "2 min 30 s")
    check(creditText(45_000) == "45 s" && creditText(0) == "0 s")
    val host = CreditHost(fresh)
    val seen = mutableListOf<BankState>()
    host.observers += { seen += it }
    check(freshDestination(host.rulesFresh, !bankWasUsed(host.bank, host.used)))
    check(freshDestination(true, true) && !freshDestination(false, true) && !freshDestination(true, false))
    check(estimateCreditBalance(100, 0, true) == 100L)
    check(host.apply(100, 100) is CreditMergeResult.Applied)
    check(host.events == listOf("save", "publish", "schedule", "widget"))
    check(host.used && host.observed.single() == host.bank.state && seen == listOf(host.bank.state))
    check(mergeCredit(host.bank, 50, true, host.used).state.balanceMs == 100L)
    check(requestedBackupCredit(500, false) == null && host.bank.state.balanceMs == 100L)
    val before = host.bank
    host.events.clear()
    host.failSave = true
    check(runCatching { host.apply(200, 200) }.isFailure)
    check(host.events.isEmpty() && host.bank == before)
    host.failSave = false
    val changed = host.apply(300, 200) as CreditMergeResult.Changed
    check(changed.current == before.state && changed.estimatedBalanceMs == 300L)
    check(host.events.isEmpty() && host.bank == before)
    check(host.apply(300, changed.estimatedBalanceMs) is CreditMergeResult.Applied)
    check(mergeCredit(host.bank, 300, true, host.used).state.balanceMs == 300L)
    val zero = CreditHost(fresh)
    check(zero.apply(0, 0) is CreditMergeResult.Applied)
    check(zero.used && zero.bank.state.balanceMs == 0L && !freshDestination(true, !bankWasUsed(zero.bank, zero.used)))
}

private fun stalePreviewChecks(fresh: BankLedger, clock: (Long) -> BankClock) {
    val preview = estimateCreditBalance(10_000, 0, freshDestination(true, true))
    check(preview == 10_000L)
    val started = reduce(fresh, clock(0), BankAction.Start)
    val live = reduce(started, clock(15_000), BankAction.Sync)
    check(live.state.running && live.state.balanceMs == 15_000L)
    val host = CreditHost(live, rulesFresh = true)
    val seen = mutableListOf<BankState>()
    host.observers += { seen += it }
    val changed = host.apply(10_000, preview) as CreditMergeResult.Changed
    check(changed.current.balanceMs == 15_000L && changed.estimatedBalanceMs == 15_000L)
    check(host.events.isEmpty() && seen.isEmpty())
    check(host.apply(10_000, changed.estimatedBalanceMs) is CreditMergeResult.Applied)
    check(seen == listOf(host.bank.state))
    check(host.bank.state.running && host.bank.state.runId == live.state.runId &&
        host.bank.state.mode == BankMode.Focus && host.bank.state.sessionMs == live.state.sessionMs)
    val later = live.state.anchor.copy(elapsedMs = live.state.anchor.elapsedMs + 5_000,
        wallMs = live.state.anchor.wallMs + 5_000)
    check(host.bank.state.project(later).balanceMs == 20_000L)
}

private fun runningCreditChecks(fresh: BankLedger) {
    for (mode in BankMode.entries) {
        val original = fresh.copy(state = fresh.state.copy(
            mode = mode, running = true, balanceMs = 100, sessionMs = 20, runId = 2
        ), days = mapOf(fresh.since to BankDay(10, 10)))
        val host = CreditHost(original)
        check(host.apply(200, 200) is CreditMergeResult.Applied)
        check(host.bank == original.copy(state = original.state.copy(balanceMs = 200)))
        check(host.observed.single() == host.bank.state && host.events.containsAll(listOf("schedule", "widget")))
        val later = original.state.anchor.copy(elapsedMs = original.state.anchor.elapsedMs + 50,
            wallMs = original.state.anchor.wallMs + 50)
        if (mode == BankMode.Focus) {
            check(host.bank.state.project(later).balanceMs == 250L)
        } else {
            val spent = reduce(original, later.copy(elapsedMs = later.elapsedMs + 100,
                wallMs = later.wallMs + 100), BankAction.Sync)
            check(spent.state.balanceMs == 0L && bankWasUsed(spent, false))
            val restored = mergeCredit(spent, 100, true, false)
            check(mergeCredit(restored, 100, true, true).state.balanceMs == 100L)
        }
    }
}

fun main() {
    val zone = ZoneId.of("America/New_York")
    val day = LocalDate.of(2024, 3, 9)
    val base = day.atTime(23, 55).atZone(zone).toInstant().toEpochMilli()
    fun clock(ms: Long, boot: Int? = 1, wall: Long = base + ms) =
        BankClock(ms, wall, boot, zone)
    var bank = BankLedger(BankState(BankMode.Focus, false, 0, 0, clock(0), 0, false), day, emptyMap(), null)
    fun step(ms: Long, action: BankAction) { bank = reduce(bank, clock(ms), action) }
    step(0, BankAction.Start)
    val oldDay = day.minusYears(4)
    val previous = BankDay(10_000, 8_000)
    bank = bank.copy(since = oldDay, days = mapOf(oldDay to previous))
    val preview = bank.state.project(clock(1_800_123))
    check(preview.balanceMs == 1_800_123L && bank.state.balanceMs == 0L)
    step(1_800_123, BankAction.Pause)
    check(bank.state.balanceMs == 1_800_123L)
    check(bank.days.keys.containsAll(listOf(day, day.plusDays(1))))
    step(1_900_000, BankAction.Switch)
    step(1_900_000, BankAction.Start)
    step(2_620_000, BankAction.Pause)
    step(2_620_000, BankAction.Switch)
    step(2_620_000, BankAction.Start)
    step(3_220_000, BankAction.Pause)
    check(bank.state.balanceMs == 1_680_123L)
    check(bank.days[oldDay] == previous)
    val repeated = reduce(bank, clock(3_220_000), BankAction.Sync)
    check(repeated == bank)
    bank = reduce(bank, clock(3_220_000), BankAction.Switch)
    bank = reduce(bank, clock(3_220_000), BankAction.Start)
    bank = reduce(bank, clock(9_000_000), BankAction.Sync)
    check(bank.state.balanceMs == 0L && bank.state.completed && !bank.state.running)
    check(reduce(bank, clock(9_000_000), BankAction.Sync) == bank)
    bank = reduce(bank, clock(9_000_000), BankAction.Switch)
    bank = reduce(bank, clock(9_000_000), BankAction.Start)
    val recovered = reduce(bank, clock(9_005_000), BankAction.Sync)
    check(recovered.state.balanceMs == 5_000L)
    val rebooted = reduce(recovered, clock(1_000, 2), BankAction.Sync)
    check(!rebooted.state.running && rebooted.state.balanceMs == 5_000L)
    val unknown = reduce(recovered, clock(10_000_000, null), BankAction.Sync)
    check(!unknown.state.running && unknown.state.balanceMs == 5_000L)
    val changedWall = reduce(bank, clock(9_001_000, wall = base), BankAction.Sync)
    check(changedWall.state.balanceMs == 1_000L)
    val spring = LocalDate.of(2024, 3, 10)
    val start = spring.atStartOfDay(zone).toInstant().toEpochMilli()
    val end = spring.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val origin = BankClock(0, start, 1, zone)
    val dst = BankLedger(BankState(BankMode.Focus, true, 0, 0, origin, 1, false), spring, emptyMap(), null)
    val result = reduce(dst, BankClock(end - start, end, 1, zone), BankAction.Sync)
    check(result.days.getValue(spring).focusMs == 23 * 60 * 60_000L)
    val fresh = BankLedger(BankState(BankMode.Focus, false, 0, 0, clock(0), 0, false), day, emptyMap(), null)
    creditChecks(fresh)
    runningCreditChecks(fresh)
    stalePreviewChecks(fresh, ::clock)
    check(!bankWasUsed(fresh, false))
    check(mergeCredit(fresh, 10, true, false).state.balanceMs == 10L)
    check(bankWasUsed(fresh, true))
    check(bankWasUsed(fresh.copy(state = fresh.state.copy(runId = 1)), false))
    check(bankWasUsed(fresh.copy(state = fresh.state.copy(sessionMs = 1)), false))
    check(bankWasUsed(fresh.copy(state = fresh.state.copy(completed = true)), false))
    check(bankWasUsed(fresh.copy(state = fresh.state.copy(balanceMs = 1)), false))
    check(bankWasUsed(fresh.copy(days = mapOf(day to BankDay(1, 0))), false))
    check(bankWasUsed(fresh.copy(claimedRun = 1), false))
    check(mergeCredit(fresh.copy(state = fresh.state.copy(balanceMs = 20)), 10, false, false).state.balanceMs == 20L)
    check(mergeCredit(fresh.copy(state = fresh.state.copy(balanceMs = 20)), 10, true, false).state.balanceMs == 20L)
    val running = fresh.copy(state = fresh.state.copy(mode = BankMode.Relax, running = true, balanceMs = 10, runId = 1))
    val merged = mergeCredit(running, 100, false, false)
    check(merged.state == running.state.copy(balanceMs = 100))
    check(merged.state.project(clock(20)).balanceMs == 80L)
    check(backupCredit(10) == 10L)
    check(runCatching { backupCredit(-1) }.isFailure)
    check(runCatching { backupCredit(1.5) }.isFailure)
    check(runCatching { backupCredit(Long.MAX_VALUE) }.isFailure)
    println("PASS: live projection, 30-12+10, expiry, recovery, DST, four-year carryover")
}
