package com.scaevo.focus

internal const val MAX_BACKUP_CREDIT_MS = Long.MAX_VALUE / 4

sealed interface CreditMergeResult {
    data class Changed(val current: BankState, val estimatedBalanceMs: Long) : CreditMergeResult
    data class Applied(val state: BankState) : CreditMergeResult
}

data class BankCreditSnapshot(val state: BankState, val untouched: Boolean)

internal fun parseBackupCredit(present: Boolean, value: Any?): Long? =
    if (!present) null else backupCredit(value)

internal fun requestedBackupCredit(importedMs: Long?, importSelected: Boolean): Long? =
    importedMs?.takeIf { importSelected }

internal fun estimateCreditBalance(importedMs: Long, currentBalanceMs: Long, fresh: Boolean): Long =
    if (fresh) importedMs else maxOf(currentBalanceMs, importedMs)

internal fun freshDestination(rulesFresh: Boolean, bankUntouched: Boolean): Boolean =
    rulesFresh && bankUntouched

internal fun backupCredit(value: Any?): Long {
    require(value is Int || value is Long) { "Credit balance must be an integer in milliseconds" }
    val amount = (value as Number).toLong()
    require(amount in 0..MAX_BACKUP_CREDIT_MS) { "Credit balance is outside the supported range" }
    return amount
}

internal fun bankWasUsed(bank: BankLedger, markedUsed: Boolean): Boolean =
    markedUsed || bank.state.runId != 0L || bank.state.running || bank.state.completed ||
        bank.state.balanceMs != 0L || bank.state.sessionMs != 0L || bank.claimedRun != null ||
        bank.days.isNotEmpty()

internal fun mergeCredit(bank: BankLedger, importedMs: Long, rulesFresh: Boolean, markedUsed: Boolean): BankLedger {
    require(importedMs in 0..MAX_BACKUP_CREDIT_MS)
    val balance = if (rulesFresh && !bankWasUsed(bank, markedUsed)) importedMs
        else maxOf(bank.state.balanceMs, importedMs)
    return bank.copy(state = bank.state.copy(balanceMs = balance))
}

internal fun commitCreditMerge(
    settled: BankLedger, importedMs: Long, rulesFresh: Boolean, markedUsed: Boolean,
    expectedBalanceMs: Long, save: (BankLedger) -> Unit, publish: (BankLedger) -> Unit,
    reschedule: (BankState) -> Unit, refreshWidgets: () -> Unit, onConsumerFailure: (Exception) -> Unit
): CreditMergeResult {
    val updated = mergeCredit(settled, importedMs, rulesFresh, markedUsed)
    if (updated.state.balanceMs != expectedBalanceMs) {
        return CreditMergeResult.Changed(settled.state, updated.state.balanceMs)
    }
    save(updated)
    publish(updated)
    try { reschedule(updated.state) } catch (failure: Exception) { onConsumerFailure(failure) }
    try { refreshWidgets() } catch (failure: Exception) { onConsumerFailure(failure) }
    return CreditMergeResult.Applied(updated.state)
}

internal fun creditText(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1_000
    val hours = seconds / 3_600
    val minutes = seconds % 3_600 / 60
    val remainder = seconds % 60
    return listOfNotNull(
        hours.takeIf { it > 0 }?.let { "$it h" },
        minutes.takeIf { it > 0 }?.let { "$it min" },
        remainder.takeIf { it > 0 || hours == 0L && minutes == 0L }?.let { "$it s" }
    ).joinToString(" ")
}
