package com.scaevo.ui.report

import android.content.Context
import com.scaevo.blocking.RuleStore
import com.scaevo.data.db.entity.DailyUsageStat
import com.scaevo.data.repository.UsageRepository
import com.scaevo.data.usage.HourArchive
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject
import kotlin.coroutines.coroutineContext

data class ReportDay(
    val date: LocalDate,
    val apps: List<DailyUsageStat>,
    val unlocks: Int?,
    val blocks: Int?,
    val bins: Map<String, LongArray>?,
    val live: Boolean
) {
    val total = apps.sumOf { it.totalForegroundMs }
}

class UsageRangeReader @Inject constructor(
    private val usage: UsageRepository,
    private val archive: HourArchive,
    private val rules: RuleStore,
    @ApplicationContext private val context: Context
) {
    suspend fun read(range: ReportRange, pkg: String? = null): List<ReportDay> =
        read(range, pkg, LocalDate.now())

    suspend fun read(range: ReportRange, pkg: String?, today: LocalDate): List<ReportDay> =
        withContext(Dispatchers.IO) {
            val end = minOf(range.end, today)
            if (end < range.start) return@withContext emptyList()
            val startKey = range.start.toEpochDay()
            val endKey = end.toEpochDay()
            val excluded = rules.refresh().policy().excluded
            val archivedThrough = minOf(endKey, today.toEpochDay() - 1)
            val rows = if (archivedThrough < startKey) emptyMap() else
                usage.getWeeklyStatsBetween(startKey, archivedThrough).first().groupBy { it.dateEpochDay }
            val summaries = if (archivedThrough < startKey) emptyMap() else
                usage.getWeeklySummariesBetween(startKey, archivedThrough).first().associateBy { it.dateEpochDay }
            val history = context.getSharedPreferences("interventions", Context.MODE_PRIVATE)
            (startKey..endKey).map { key ->
                coroutineContext.ensureActive()
                val date = LocalDate.ofEpochDay(key)
                val summary = summaries[key]
                val live = date == today
                val recent = live || (summary == null && date >= today.minusDays(7) && rows[key].isNullOrEmpty())
                val snapshot = if (recent) usage.readDay(date)?.takeIf { it.snapshot.hasEvents } else null
                val apps = (snapshot?.apps ?: rows[key].orEmpty()).filter {
                    it.packageName !in excluded && (pkg == null || it.packageName == pkg)
                }
                val bins = snapshot?.snapshot?.byPackage?.filterKeys { key ->
                    key !in excluded && (pkg == null || key == pkg)
                } ?: if (live || summary == null) null else archive.read(key, apps)
                ReportDay(date, apps, snapshot?.snapshot?.unlocks ?: summary?.unlockCount,
                    history.getInt(date.toString(), -1).takeIf { it >= 0 }, bins, live)
            }
        }
}
