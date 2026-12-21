package com.scaevo.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.scaevo.data.db.AppDatabase
import com.scaevo.data.db.entity.DailyDeviceSummary
import com.scaevo.data.repository.UsageRepository
import com.scaevo.data.usage.HourArchive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

@HiltWorker
class DailyAggregationWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: UsageRepository,
    private val archive: HourArchive,
    private val database: AppDatabase
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val summaries = database.dailyDeviceSummaryDao()
        val stats = database.dailyUsageStatDao()
        var missingYesterday = false
        // This bounds recovery from Android's rotating event log, never the stored history.
        for (offset in 1L..RECOVERY_DAYS) {
            val date = today.minusDays(offset)
            val key = date.toEpochDay()
            if (summaries.getSummaryForDay(key) != null || stats.getStatsForDay(key).isNotEmpty()) continue
            val day = repository.readDay(date, zone) ?: return retryIfRecent()
            // Expired event logs are not evidence of a zero-use day.
            if (!day.snapshot.hasEvents) {
                if (offset == 1L) missingYesterday = true
                continue
            }
            withContext(Dispatchers.IO) { archive.save(key, day.snapshot.byPackage) }
            database.withTransaction {
                if (summaries.getSummaryForDay(key) != null) return@withTransaction
                val saved = stats.getStatsForDay(key)
                // Retain previously collected rows if this is a legacy partial day.
                val rows = saved.ifEmpty { day.apps }
                if (saved.isEmpty() && rows.isNotEmpty()) stats.upsertAll(rows)
                summaries.upsert(
                    DailyDeviceSummary(
                        dateEpochDay = key,
                        totalScreenTimeMs = rows.sumOf { it.totalForegroundMs },
                        unlockCount = day.snapshot.unlocks
                    )
                )
            }
        }
        return if (missingYesterday) retryIfRecent() else Result.success()
    }

    private fun retryIfRecent(): Result = if (runAttemptCount < 3) Result.retry() else Result.failure()

    companion object {
        const val WORK_NAME = "DailyAggregation"
        private const val RECOVERY_DAYS = 7L

        fun schedule(workManager: WorkManager) {
            // Give a missed overnight run another opportunity before the next midnight.
            val request = PeriodicWorkRequestBuilder<DailyAggregationWorker>(12, TimeUnit.HOURS)
                .setInitialDelay(computeDelayUntil3Am(), TimeUnit.MILLISECONDS)
                .build()

            workManager.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        private fun computeDelayUntil3Am(): Long {
            val now = ZonedDateTime.now()
            val date = if (now.hour >= 3) now.toLocalDate().plusDays(1) else now.toLocalDate()
            val next3am = date.atTime(3, 0).atZone(now.zone)
            return ChronoUnit.MILLIS.between(now, next3am).coerceAtLeast(0)
        }
    }
}
