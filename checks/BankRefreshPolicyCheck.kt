package com.scaevo.focus

import java.util.concurrent.CancellationException
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

private fun runImmediate(block: suspend () -> Unit) {
    var outcome: Result<Unit>? = null
    block.startCoroutine(object : Continuation<Unit> {
        override val context = EmptyCoroutineContext
        override fun resumeWith(result: Result<Unit>) { outcome = result }
    })
    checkNotNull(outcome).getOrThrow()
}

private fun checkAlarm(settlementError: Exception?, refreshError: Exception?) {
    val events = mutableListOf<String>()
    runImmediate {
        settleBankAlarm(
            settle = {
                events += "settle"
                settlementError?.let { throw it }
                events += "complete"
            },
            onSettlementFailure = { check(it === settlementError); events += "settlement failure" },
            refresh = { events += "refresh"; refreshError?.let { throw it } },
            onRefreshFailure = { check(it === refreshError); events += "refresh failure" },
            finish = { events += "finish" }
        )
    }
    val expected = mutableListOf("settle")
    expected += if (settlementError == null) "complete" else "settlement failure"
    expected += "refresh"
    if (refreshError != null) expected += "refresh failure"
    expected += "finish"
    check(events == expected)
}

private fun checkCommit(stateChanged: Boolean, refreshFails: Boolean) {
    val events = mutableListOf<String>()
    val failure = IllegalStateException("enqueue")
    commitBankUpdate(
        stateChanged,
        save = { events += "save" },
        publish = { events += "publish" },
        refresh = { events += "refresh"; if (refreshFails) throw failure },
        onFailure = { check(it === failure); events += "refresh failure" }
    )
    val expected = mutableListOf("save", "publish")
    if (stateChanged) expected += "refresh"
    if (stateChanged && refreshFails) expected += "refresh failure"
    check(events == expected)
}

private fun checkCancellation() {
    val events = mutableListOf<String>()
    val cancel = CancellationException("cancelled")
    val outcome = runCatching {
        runImmediate {
            settleBankAlarm(
                settle = { events += "settle"; throw cancel },
                onSettlementFailure = { events += "settlement failure" },
                refresh = { events += "refresh"; throw IllegalStateException("enqueue") },
                onRefreshFailure = { events += "refresh failure" },
                finish = { events += "finish" }
            )
        }
    }
    check(outcome.exceptionOrNull() === cancel)
    check(events == listOf("settle", "refresh", "refresh failure", "finish"))
}

private fun checkFailureCallbackThrows() {
    val events = mutableListOf<String>()
    val failure = IllegalStateException("failure callback")
    val outcome = runCatching {
        runImmediate {
            settleBankAlarm(
                settle = { throw IllegalStateException("settlement") },
                onSettlementFailure = { events += "settlement failure"; throw failure },
                refresh = { events += "refresh" },
                onRefreshFailure = { events += "refresh failure" },
                finish = { events += "finish" }
            )
        }
    }
    check(outcome.exceptionOrNull() === failure)
    check(events == listOf("settlement failure", "refresh", "finish"))
}

private fun checkCancellationCleanupFailures(fromFailureCallback: Boolean) {
    val events = mutableListOf<String>()
    val cancel = CancellationException("cancelled")
    val refreshFailure = IllegalStateException("refresh callback")
    val finishFailure = IllegalStateException("finish")
    val outcome = runCatching {
        runImmediate {
            settleBankAlarm(
                settle = {
                    if (fromFailureCallback) throw IllegalStateException("settlement")
                    throw cancel
                },
                onSettlementFailure = {
                    events += "settlement failure"
                    throw cancel
                },
                refresh = { events += "refresh"; throw IllegalStateException("enqueue") },
                onRefreshFailure = { events += "refresh failure"; throw refreshFailure },
                finish = { events += "finish"; throw finishFailure }
            )
        }
    }
    check(outcome.exceptionOrNull() === cancel)
    check(cancel.suppressed.toList() == listOf(refreshFailure, finishFailure))
    val expected = mutableListOf<String>()
    if (fromFailureCallback) expected += "settlement failure"
    expected += listOf("refresh", "refresh failure", "finish")
    check(events == expected)
}

fun main() {
    checkAlarm(null, null)
    checkAlarm(IllegalStateException("settlement"), null)
    checkAlarm(IllegalStateException("settlement"), IllegalStateException("enqueue"))
    checkCancellation()
    checkFailureCallbackThrows()
    checkCancellationCleanupFailures(false)
    checkCancellationCleanupFailures(true)
    checkCommit(true, true)
    checkCommit(false, true)
}
