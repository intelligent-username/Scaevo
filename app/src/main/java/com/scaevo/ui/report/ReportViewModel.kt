package com.scaevo.ui.report

import androidx.lifecycle.ViewModel
import com.scaevo.blocking.RuleStore
import com.scaevo.blocking.RuleSettings
import com.scaevo.blocking.BudgetOutcome
import com.scaevo.focus.BankDay
import com.scaevo.focus.BankStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

data class Report(
    val days: List<ReportDay>, val settings: RuleSettings,
    val insights: Insights? = null,
    val bank: Map<LocalDate, BankDay> = emptyMap(),
    val outcomes: Map<LocalDate, List<BudgetOutcome>> = emptyMap(),
    val appLabels: Map<String, String> = emptyMap()
) {
    val apps = days.flatMap { it.apps }.groupBy { it.packageName }.values.map { rows ->
        rows.last().copy(totalForegroundMs = rows.sumOf { it.totalForegroundMs },
            launchCount = rows.sumOf { it.launchCount })
    }.sortedByDescending { it.totalForegroundMs }
    val total = apps.sumOf { it.totalForegroundMs }
    val policy = settings.policy()
    val groups = if (policy.categories.isEmpty()) emptyMap() else apps.groupBy {
        policy.categories[it.packageName].orEmpty()
    }.entries.sortedByDescending { group -> group.value.sumOf { it.totalForegroundMs } }
        .associate { it.key to it.value }
    val missing = days.count { it.unlocks == null }
}

@HiltViewModel
class ReportViewModel @Inject constructor(
    private val reader: UsageRangeReader, private val rules: RuleStore, private val bank: BankStore
) : ViewModel() {
    val settings = rules.state
    suspend fun load(range: ReportRange, pkg: String?): Report = withContext(Dispatchers.IO) {
        val settings = rules.refresh()
        val today = LocalDate.now()
        val prior = range.shift(-1)
        // A slow historical read may finish in the next hour. Never extend the live sample.
        val hour = java.time.LocalTime.now().hour
        val days = reader.read(range, pkg)
        val previousDays = reader.read(prior, pkg)
        fun observe(day: ReportDay) = Observation(day.date,
            day.apps.associate { it.packageName to it.totalForegroundMs }, day.bins,
            day.unlocks != null, if (day.live) hour else 24)
        val end = minOf(today, range.end)
        val global = pkg == null && end >= range.start
        val labels = (previousDays.asSequence() + days.asSequence()).flatMap { it.apps.asSequence() }
            .associate { it.packageName to it.appLabel }
        Report(days, settings, analyze(days.map(::observe), previousDays.map(::observe)),
            if (global) bank.history(range.start, end) else emptyMap(),
            if (global) rules.budgetHistory(range.start, end) else emptyMap(), labels)
    }
}
