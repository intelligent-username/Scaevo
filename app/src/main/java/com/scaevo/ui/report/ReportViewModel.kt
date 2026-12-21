package com.scaevo.ui.report

import android.content.Context
import androidx.lifecycle.ViewModel
import com.scaevo.blocking.RuleStore
import com.scaevo.blocking.RuleSettings
import com.scaevo.data.db.entity.DailyUsageStat
import com.scaevo.data.repository.UsageRepository
import com.scaevo.data.usage.HourArchive
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

data class ReportDay(
    val date: LocalDate, val apps: List<DailyUsageStat>, val unlocks: Int?,
    val blocks: Int?, val bins: Map<String, LongArray>?, val live: Boolean
) {
    val total = apps.sumOf { it.totalForegroundMs }
}

data class Report(
    val days: List<ReportDay>, val previous: Long?, val previousDays: Long, val settings: RuleSettings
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
    private val usage: UsageRepository, private val archive: HourArchive,
    private val rules: RuleStore, @ApplicationContext private val context: Context
) : ViewModel() {
    suspend fun load(range: ReportRange, pkg: String?): Report = withContext(Dispatchers.IO) {
        val settings = rules.refresh()
        val today = LocalDate.now()
        val prior = range.shift(-1)
        val end = minOf(today, range.end)
        val first = prior.start.toEpochDay()
        val last = end.toEpochDay()
        val rows = usage.getWeeklyStatsBetween(first, last).first().groupBy { it.dateEpochDay }
        val summaries = usage.getWeeklySummariesBetween(first, last).first().associateBy { it.dateEpochDay }
        val history = context.getSharedPreferences("interventions", Context.MODE_PRIVATE)
        suspend fun day(date: LocalDate): ReportDay {
            val key = date.toEpochDay()
            val summary = summaries[key]
            val live = date == today
            val recent = summary == null && date >= today.minusDays(7) && (live || rows[key].isNullOrEmpty())
            val snapshot = if (recent) usage.readDay(date)?.takeIf { live || it.snapshot.hasEvents } else null
            val apps = (snapshot?.apps ?: rows[key].orEmpty()).filter { pkg == null || it.packageName == pkg }
            val bins = if (range.count != 1L) null else snapshot?.snapshot?.byPackage ?: archive.read(key, apps)
            val unlocks = snapshot?.snapshot?.unlocks ?: summary?.unlockCount
            val blocks = history.getInt(date.toString(), -1).takeIf { it >= 0 }
            return ReportDay(date, apps, unlocks, blocks, bins, live)
        }
        val days = (range.start.toEpochDay()..last).map { day(LocalDate.ofEpochDay(it)) }
        val previous = if (range.end < today && days.all { it.unlocks != null } &&
            (first until range.start.toEpochDay()).all { it in summaries }) {
            (first until range.start.toEpochDay()).sumOf { key ->
                rows[key].orEmpty().filter { pkg == null || it.packageName == pkg }.sumOf { it.totalForegroundMs }
            }
        } else null
        Report(days, previous, prior.count, settings)
    }
}
