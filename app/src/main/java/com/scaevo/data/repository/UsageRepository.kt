package com.scaevo.data.repository

import com.scaevo.blocking.RuleStore
import com.scaevo.data.db.dao.DailyUsageStatDao
import com.scaevo.data.db.dao.DailyDeviceSummaryDao
import com.scaevo.data.db.entity.DailyUsageStat
import com.scaevo.data.db.entity.DailyDeviceSummary
import com.scaevo.data.settings.UserSettingsRepository
import com.scaevo.data.usage.UsageSnapshot
import com.scaevo.data.usage.UsageStatsHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

data class UsageDay(
    val date: LocalDate,
    val apps: List<DailyUsageStat>,
    val snapshot: UsageSnapshot,
    val asOfMs: Long
)

class UsageRepository @Inject constructor(
    private val dao: DailyUsageStatDao,
    private val dailyDeviceSummaryDao: DailyDeviceSummaryDao,
    private val usageStatsHelper: UsageStatsHelper,
    private val userSettingsRepository: UserSettingsRepository,
    private val rules: RuleStore
) {
    /**
     * Returns a Flow of the last [days] days of aggregated usage from Room.
     * Never queries UsageStatsManager — data must be pre-loaded by DailyAggregationWorker.
     */
    fun getWeeklyStats(days: Int = 7): Flow<List<DailyUsageStat>> {
        val startDay = LocalDate.now().minusDays(days.toLong()).toEpochDay()
        return visible(dao.getStatsSince(startDay))
    }

    suspend fun readDay(
        date: LocalDate? = null,
        zone: ZoneId = ZoneId.systemDefault(),
        now: Instant = Instant.now()
    ): UsageDay? = withContext(Dispatchers.IO) {
        val day = date ?: now.atZone(zone).toLocalDate()
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = minOf(now, day.plusDays(1).atStartOfDay(zone).toInstant()).toEpochMilli()
        val snapshot = usageStatsHelper.snapshot(
            start, end, userSettingsRepository.readIncludeHomeScreen(),
            excluded = rules.refresh().policy().excluded, zone = zone
        ) ?: return@withContext null
        val rows = snapshot.byPackage.map { (pkg, hours) ->
            DailyUsageStat(
                packageName = pkg,
                appLabel = usageStatsHelper.getAppLabel(pkg),
                dateEpochDay = day.toEpochDay(),
                totalForegroundMs = hours.sum(),
                launchCount = snapshot.openings[pkg] ?: 0
            )
        }.sortedByDescending { it.totalForegroundMs }
        UsageDay(day, rows, snapshot, end)
    }

    fun getWeeklySummaries(days: Int = 7): Flow<List<DailyDeviceSummary>> {
        val startDay = LocalDate.now().minusDays(days.toLong()).toEpochDay()
        return dailyDeviceSummaryDao.getSummariesSince(startDay)
    }

    fun getWeeklyStatsBetween(startEpochDay: Long, endEpochDay: Long): Flow<List<DailyUsageStat>> {
        return visible(dao.getStatsBetween(startEpochDay, endEpochDay))
    }

    private fun visible(rows: Flow<List<DailyUsageStat>>) =
        combine(rows, rules.state) { stats, settings ->
            val excluded = settings.policy().excluded
            stats.filterNot { it.packageName in excluded }
        }

    fun getWeeklySummariesBetween(startEpochDay: Long, endEpochDay: Long): Flow<List<DailyDeviceSummary>> {
        return dailyDeviceSummaryDao.getSummariesBetween(startEpochDay, endEpochDay)
    }

    suspend fun getStatsForDay(epochDay: Long): List<DailyUsageStat> = withContext(Dispatchers.IO) {
        val excluded = rules.refresh().policy().excluded
        dao.getStatsForDay(epochDay).filterNot { it.packageName in excluded }
    }

    suspend fun getDeviceSummaryForDay(epochDay: Long): DailyDeviceSummary? = withContext(Dispatchers.IO) {
        dailyDeviceSummaryDao.getSummaryForDay(epochDay)
    }
}
