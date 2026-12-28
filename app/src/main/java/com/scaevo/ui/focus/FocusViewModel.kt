package com.scaevo.ui.focus

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scaevo.focus.BankAction
import com.scaevo.focus.BankMode
import com.scaevo.focus.BankDay
import com.scaevo.focus.BankService
import com.scaevo.focus.BankStore
import com.scaevo.focus.BankAlerts
import com.scaevo.ui.utils.requireBlockingAccess
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

enum class FocusRange(val label: String, val days: Int, val offsetDays: Int) {
    Last7("Last 7 days", 7, 0),
    PreviousWeek("Previous week", 7, 7),
    Last30("Last 30 days", 30, 0),
    PreviousMonth("Previous month", 30, 30),
    Last90("Last 90 days", 90, 0),
    ThisYear("This year", 0, 0);

    /** Inclusive date bounds for this range; never reaches past today. */
    fun bounds(today: LocalDate): Pair<LocalDate, LocalDate> {
        if (days == 0) return today.withDayOfYear(1) to today
        val through = today.minusDays(offsetDays.toLong().coerceAtLeast(0L)).coerceAtMost(today)
        return through.minusDays((days - 1).toLong().coerceAtLeast(0L)) to through
    }
}

@HiltViewModel
class FocusViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bank: BankStore
) : ViewModel() {
    val display = MutableStateFlow(bank.projected())
    val history = MutableStateFlow<Map<LocalDate, BankDay>>(emptyMap())
    val yearFocusMs = MutableStateFlow(0L)
    val range = MutableStateFlow(FocusRange.Last7)
    val error = MutableStateFlow<String?>(null)
    val storeError = bank.error

    suspend fun visible() {
        bank.state.collectLatest {
            refresh()
            while (display.value.running) {
                delay(1_000)
                display.value = bank.projected()
                if (display.value.completed) refresh()
            }
        }
    }

    private suspend fun refresh() {
        try {
            val today = LocalDate.now()
            val (from, through) = range.value.bounds(today)
            history.value = bank.history(from, through)
            yearFocusMs.value = bank.history(today.withDayOfYear(1), today).values.sumOf { it.focusMs }
            display.value = bank.dispatch(BankAction.Sync)
            BankAlerts.complete(context, bank)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            error.value = failure.message ?: "Could not load the timer."
        }
    }

    fun selectRange(value: FocusRange) {
        if (range.value == value) return
        range.value = value
        viewModelScope.launch { refresh() }
    }

    fun start() {
        if (display.value.mode == BankMode.Focus &&
            !requireBlockingAccess(context) { error.value = it }) return
        error.value = null
        try {
            BankService.start(context, bank.projected().runId)
        } catch (failure: RuntimeException) {
            error.value = failure.message ?: "Could not start the timer."
        }
    }

    fun action(action: BankAction) = viewModelScope.launch {
        val expected = display.value.runId
        try {
            error.value = null
            BankAlerts.complete(context, bank)
            display.value = bank.dispatch(action, expected)
            refresh()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            error.value = failure.message ?: "Could not update the timer."
        }
    }
}
