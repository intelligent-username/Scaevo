package com.scaevo.ui.dashboard

import androidx.lifecycle.ViewModel
import com.scaevo.blocking.RuleStore
import com.scaevo.ui.report.Report
import com.scaevo.ui.report.ReportRange
import com.scaevo.ui.report.UsageRangeReader
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val reader: UsageRangeReader, rules: RuleStore
) : ViewModel() {
    val settings = rules.state

    suspend fun load(range: ReportRange): Report = withContext(Dispatchers.IO) {
        Report(reader.read(range), settings.value)
    }
}
