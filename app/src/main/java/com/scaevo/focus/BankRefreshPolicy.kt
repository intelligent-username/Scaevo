package com.scaevo.focus

import java.util.concurrent.CancellationException

internal fun refreshBankWidgets(
    needed: Boolean,
    refresh: () -> Unit,
    onFailure: (Exception) -> Unit
) {
    if (!needed) return
    try {
        refresh()
    } catch (failure: Exception) {
        onFailure(failure)
    }
}

internal fun commitBankUpdate(
    stateChanged: Boolean,
    save: () -> Unit,
    publish: () -> Unit,
    refresh: () -> Unit,
    onFailure: (Exception) -> Unit
) {
    save()
    publish()
    refreshBankWidgets(stateChanged, refresh, onFailure)
}

private fun alarmCleanupStep(cancel: CancellationException?, step: () -> Unit) {
    try {
        step()
    } catch (failure: Throwable) {
        if (cancel == null) throw failure
        if (failure !== cancel) cancel.addSuppressed(failure)
    }
}

internal suspend fun settleBankAlarm(
    settle: suspend () -> Unit,
    onSettlementFailure: (Exception) -> Unit,
    refresh: () -> Unit,
    onRefreshFailure: (Exception) -> Unit,
    finish: () -> Unit
) {
    var cancellation: CancellationException? = null
    try {
        settle()
    } catch (cancel: CancellationException) {
        cancellation = cancel
        throw cancel
    } catch (failure: Exception) {
        try {
            onSettlementFailure(failure)
        } catch (cancel: CancellationException) {
            cancellation = cancel
            throw cancel
        }
    } finally {
        try {
            alarmCleanupStep(cancellation) {
                refreshBankWidgets(true, refresh, onRefreshFailure)
            }
        } finally {
            alarmCleanupStep(cancellation, finish)
        }
    }
}
