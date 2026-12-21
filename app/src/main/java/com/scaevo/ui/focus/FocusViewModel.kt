package com.scaevo.ui.focus

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scaevo.focus.BankAction
import com.scaevo.focus.BankDay
import com.scaevo.focus.BankService
import com.scaevo.focus.BankStore
import com.scaevo.focus.BankAlerts
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@HiltViewModel
class FocusViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bank: BankStore
) : ViewModel() {
    val display = MutableStateFlow(bank.projected())
    val history = MutableStateFlow<Map<LocalDate, BankDay>>(emptyMap())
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
            history.value = bank.history(today.minusDays(6), today)
            display.value = bank.dispatch(BankAction.Sync)
            BankAlerts.complete(context, bank)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            error.value = failure.message ?: "Could not load the timer."
        }
    }

    fun start() {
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
