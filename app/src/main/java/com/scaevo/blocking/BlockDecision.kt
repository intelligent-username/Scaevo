package com.scaevo.blocking

import com.scaevo.focus.BankMode
import com.scaevo.focus.BankState
import java.time.ZonedDateTime

sealed interface BlockDecision {
    data class Allow(val decision: BudgetPolicy.Decision) : BlockDecision
    object Checking : BlockDecision
    data class Block(val explanation: BlockExplanation) : BlockDecision
}

private fun BudgetPolicy.targetsFor(pkg: String) = setOfNotNull(pkg, categories[pkg])

fun BudgetPolicy.needsUsage(pkg: String): Boolean =
    pkg !in excluded && targetsFor(pkg).any { (limits[it] ?: 0) > 0 }

private fun BankState?.hasRelax() =
    this != null && mode == BankMode.Relax && running && balanceMs > 0

/** Pass current projections. Null evidence is pending unless its load failed. */
fun BudgetPolicy.resolve(
    pkg: String,
    now: ZonedDateTime,
    usage: Map<String, Long>?,
    bank: BankState?,
    usageFailed: Boolean = false,
    bankFailed: Boolean = false
): BlockDecision {
    val pendingUsage = needsUsage(pkg) && usage == null && !usageFailed
    val policy = if (pendingUsage) copy(limits = limits.filterValues { it == 0 }) else this
    val base = policy.evaluate(pkg, now, usage)
    val pendingBank = bank == null && !bankFailed
    val available = pendingBank || (!bankFailed && bank.hasRelax())
    val decision = policy.gateRelax(pkg, base, available)
    if (decision.blocked) {
        val explanation = policy.describeBlock(pkg, now, usage, available, decision)
        return BlockDecision.Block(explanation)
    }
    if (pendingUsage || (requiresRelax(pkg) && pendingBank)) return BlockDecision.Checking
    return BlockDecision.Allow(decision)
}

/** Keep user-defined preset names out of explain's legacy reason comparisons. */
private fun BudgetPolicy.describeBlock(
    pkg: String,
    now: ZonedDateTime,
    usage: Map<String, Long>?,
    available: Boolean,
    decision: BudgetPolicy.Decision
): BlockExplanation {
    val preset = focus ?: return explain(pkg, now, usage, available)
    val marker = "\u0000${preset.name}"
    val result = copy(focus = preset.copy(name = marker)).explain(pkg, now, usage, available)
    fun restore(reason: BlockReason) =
        if (reason.detail == marker) reason.copy(detail = preset.name) else reason
    return BlockExplanation(decision, result.primary?.let(::restore), result.secondary.map(::restore))
}

private const val MINUTE_MS = 60_000L

/** Return a positive delay after processing due inputs. Reconciliation includes any retry backoff. */
fun BudgetPolicy.nextWake(
    pkg: String, now: ZonedDateTime,
    usage: Map<String, Long>? = null, bank: BankState? = null,
    pending: Collection<PendingEdit> = emptyList(),
    warningMinutes: Collection<Int> = emptyList(),
    reconcileInMs: Long? = null
): Long {
    val wall = now.toInstant().toEpochMilli()
    val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
    var delay = midnight.toInstant().toEpochMilli() - wall
    fun consider(ms: Long) {
        if (ms > 0 && ms < delay) delay = ms
    }
    pending.forEach { consider(it.dueMs - wall) }
    focus?.let { consider(it.untilMs - wall) }
    reconcileInMs?.let(::consider)
    val targets = targetsFor(pkg)
    if (schedules.any { it.target in targets }) {
        consider(MINUTE_MS - now.second * 1000L - now.nano / 1_000_000L)
    }
    if (requiresRelax(pkg) && bank.hasRelax()) bank?.let { consider(it.balanceMs) }
    if (usage != null && pkg !in excluded) {
        targets.forEach { considerBudget(it, usage, warningMinutes, ::consider) }
    }
    return delay
}

private fun BudgetPolicy.considerBudget(
    target: String,
    usage: Map<String, Long>,
    warningMinutes: Collection<Int>,
    consider: (Long) -> Unit
) {
    val cap = limits[target]?.takeIf { it > 0 } ?: return
    val remaining = cap * MINUTE_MS - consumed(target, usage)
    consider(remaining)
    warningMinutes.forEach { if (it in 1 until cap) consider(remaining - it * MINUTE_MS) }
}
