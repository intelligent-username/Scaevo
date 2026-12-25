package com.scaevo.focus

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class BankMode { Focus, Relax }
enum class BankAction { Start, Pause, Switch, Bank, Sync }

data class BankClock(val elapsedMs: Long, val wallMs: Long, val boot: Int?, val zone: ZoneId)
data class BankDay(val focusMs: Long, val relaxMs: Long)
data class BankState(
    val mode: BankMode, val running: Boolean, val balanceMs: Long, val sessionMs: Long,
    val anchor: BankClock, val runId: Long, val completed: Boolean
)
data class BankLedger(
    val state: BankState, val since: LocalDate, val days: Map<LocalDate, BankDay>,
    val claimedRun: Long?
)

private fun allocate(bank: BankLedger, amount: Long, now: BankClock): Map<LocalDate, BankDay> {
    if (amount == 0L) return bank.days
    val days = bank.days.toMutableMap()
    var wall = now.wallMs - amount
    var remaining = amount
    while (remaining > 0) {
        val date = Instant.ofEpochMilli(wall).atZone(now.zone).toLocalDate()
        val boundary = date.plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        val part = minOf(remaining, boundary - wall)
        check(part > 0)
        val old = days[date] ?: BankDay(0, 0)
        days[date] = if (bank.state.mode == BankMode.Focus) {
            old.copy(focusMs = Math.addExact(old.focusMs, part))
        } else old.copy(relaxMs = Math.addExact(old.relaxMs, part))
        wall += part
        remaining -= part
    }
    return days
}

/** Live ticks and access checks only need the active interval, never the day ledger. */
internal fun BankState.project(now: BankClock): BankState {
    val old = this
    val continuous = old.anchor.boot != null && old.anchor.boot == now.boot &&
        now.elapsedMs >= old.anchor.elapsedMs
    val delta = if (old.running && continuous) now.elapsedMs - old.anchor.elapsedMs else 0L
    val amount = if (old.mode == BankMode.Relax) minOf(delta, old.balanceMs) else delta
    val balance = if (old.mode == BankMode.Focus) Math.addExact(old.balanceMs, amount)
        else old.balanceMs - amount
    val completed = old.completed || (old.running && old.mode == BankMode.Relax && balance == 0L)
    return old.copy(
        running = old.running && continuous && !completed, balanceMs = balance,
        sessionMs = Math.addExact(old.sessionMs, amount), anchor = now, completed = completed
    )
}

fun reduce(bank: BankLedger, now: BankClock, action: BankAction): BankLedger {
    val old = bank.state
    val state = old.project(now)
    val amount = state.sessionMs - old.sessionMs
    val days = if (amount == 0L) bank.days else {
        val overshoot = now.elapsedMs - old.anchor.elapsedMs - amount
        allocate(bank, amount, now.copy(wallMs = now.wallMs - overshoot))
    }
    val updated = when (action) {
        BankAction.Sync -> state
        BankAction.Pause -> state.copy(running = false)
        BankAction.Bank -> if (state.mode == BankMode.Focus)
            state.copy(running = false, sessionMs = 0) else state
        BankAction.Switch -> state.copy(
            mode = if (state.mode == BankMode.Focus) BankMode.Relax else BankMode.Focus,
            running = false, sessionMs = 0, completed = false
        )
        BankAction.Start -> if (!state.running &&
            (state.mode == BankMode.Focus || state.balanceMs > 0)) {
            state.copy(running = true, runId = Math.addExact(state.runId, 1), completed = false)
        } else state
    }
    return bank.copy(state = updated, days = days)
}
