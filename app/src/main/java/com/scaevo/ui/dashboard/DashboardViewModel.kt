package com.scaevo.ui.dashboard

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scaevo.data.repository.UsageDay
import com.scaevo.data.repository.UsageRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import com.scaevo.blocking.RuleStore
import com.scaevo.blocking.BudgetPolicy
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

data class DashboardState(
    val day: UsageDay? = null,
    val loading: Boolean = true,
    val policy: BudgetPolicy = BudgetPolicy(),
    val interventions: Int = 0,
    val categories: Map<String, String> = emptyMap()
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val usageRepository: UsageRepository,
    private val rules: RuleStore,
    @ApplicationContext private val context: Context
) : ViewModel() {
    private val refresh = Channel<Unit>(Channel.CONFLATED)
    private val visible = SharingStarted.WhileSubscribed(stopTimeoutMillis = 0)

    // Scaevo itself is excluded: while this screen is visible only a manual
    // refresh, a new subscription or a date change normally needs another scan.
    val state = flow {
        while (true) {
            val day = try {
                usageRepository.readDay()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("ScaevoDashboard", "Could not load today's usage", error)
                null
            }
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            if (day != null && day.date != today) continue
            val blocks = context.getSharedPreferences("interventions", Context.MODE_PRIVATE).getInt(today.toString(), 0)
            val settings = rules.state.value
            emit(DashboardState(day, false, settings.policy(), blocks, settings.names))
            val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val remaining = (midnight - System.currentTimeMillis()).coerceAtLeast(1L)
            withTimeoutOrNull(if (day == null) minOf(remaining, 60_000L) else remaining) {
                refresh.receive()
            }
        }
    }.stateIn(viewModelScope, visible, DashboardState())

    fun loadToday() {
        refresh.trySend(Unit)
    }
}
