package com.scaevo.worker

import android.content.Context
import android.content.res.Configuration
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.*
import com.scaevo.blocking.RuleStore
import com.scaevo.data.repository.UsageRepository
import com.scaevo.data.settings.UserSettingsRepository
import com.scaevo.data.settings.isDark
import com.scaevo.focus.BankStore
import com.scaevo.ui.report.Period
import com.scaevo.ui.report.ReportRange
import com.scaevo.ui.report.UsageRangeReader
import com.scaevo.widget.*
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

@HiltWorker
class WidgetRefreshWorker @AssistedInject constructor(
    @Assisted context: Context, @Assisted params: WorkerParameters,
    private val repository: UsageRepository, private val settings: UserSettingsRepository,
    private val rules: RuleStore, private val bank: BankStore, private val history: UsageRangeReader
) : CoroutineWorker(context, params) {
    private var retryNeeded = false

    override suspend fun doWork(): Result = renderLock.withLock { refreshWidgets() }

    private suspend fun refreshWidgets(): Result {
        val context = applicationContext
        val ids = WidgetIds(context)
        if (ids.empty()) { cancel(context); return Result.success() }
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val today = now.atZone(zone).toLocalDate()
        val needDay = ids.usage.isNotEmpty() || ids.budget.isNotEmpty() || ids.map.isNotEmpty() ||
            ids.opening.isNotEmpty() || ids.weekly.isNotEmpty() || ids.usual.isNotEmpty()
        val day = if (needDay) readSource { repository.readDay(today, zone, now) } else Source.Unavailable
        val ruleState = if (needDay) readSource { rules.refresh() } else Source.Unavailable
        val bankState = if (ids.focus.isNotEmpty()) readSource { bank.projectedWhenReady() } else Source.Unavailable
        val reports = if (ids.weekly.isNotEmpty() || ids.usual.isNotEmpty()) readSource {
            history.read(ReportRange(Period.Custom, today.minusDays(7), today.minusDays(1)))
        } else Source.Unavailable
        if (!widgetSnapshotCurrent(zone, today, ZoneId.systemDefault(), Instant.now())) {
            return if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
        }
        val validDay = day.valueOrNull()?.takeIf { it.date == today }
        val days = widgetHistory(today, reports.valueOrNull().orEmpty(), validDay)
        val stamp = validDay?.let { Instant.ofEpochMilli(it.asOfMs) } ?: now
        render(ids, day, ruleState, bankState, reports, today, stamp, zone, days)
        return if (retryNeeded && runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
    }

    private suspend fun render(ids: WidgetIds, daySource: Source<com.scaevo.data.repository.UsageDay?>,
        ruleSource: Source<com.scaevo.blocking.RuleSettings>, bankSource: Source<com.scaevo.focus.BankState>,
        historySource: Source<List<com.scaevo.ui.report.ReportDay>>,
        today: java.time.LocalDate, now: Instant, zone: ZoneId, days: List<WidgetHistoryDay>) {
        val context = applicationContext
        val appearance = settings.appearance.value
        val dark = appearance.mode.isDark(context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
        val config = WidgetConfigStore(context)
        val day = daySource.valueOrNull()?.takeIf { it.date == today }
        val ruleState = ruleSource.valueOrNull()
        if (daySource !is Source.Failed && ruleSource is Source.Success) ids.usage.forEach { id -> safely { UsageWidgetReceiver.update(context, intArrayOf(id), day, dark,
            appearance, ruleState?.policy()?.categories.orEmpty()) } }
        if (daySource !is Source.Failed && ruleSource is Source.Success) ids.budget.forEach { id -> safely { BudgetWidgetReceiver.update(context, id,
            config.get(WidgetTarget.Budget, id), widgetConfigureIntent(context, id, WidgetTarget.Budget),
            ruleState, day, dark, appearance) } }
        ids.focus.forEach { id -> safely {
            FocusWidgetReceiver.update(context, intArrayOf(id), bankSource.valueOrNull(), dark, appearance)
        } }
        if (daySource !is Source.Failed) ids.map.forEach { id -> safely { TimeMapWidgetReceiver.update(context, intArrayOf(id), day, dark, appearance) } }
        if (daySource !is Source.Failed && ruleSource is Source.Success) ids.opening.forEach { id -> safely { OpeningWidgetReceiver.update(context, intArrayOf(id),
            if (ruleState == null) null else day, dark,
            appearance, config.get(WidgetTarget.Opening, id)?.let { mapOf(id to it) }.orEmpty(),
            ruleState?.policy()?.excluded.orEmpty()) } }
        if (daySource !is Source.Failed && historySource is Source.Success) ids.weekly.forEach { id -> safely { WeeklyWidgetReceiver.update(context, intArrayOf(id), today,
            days, dark, appearance, now, zone) } }
        if (daySource !is Source.Failed && historySource is Source.Success) ids.usual.forEach { id -> safely { UsualWidgetReceiver.update(context, intArrayOf(id), today,
            now.atZone(zone).hour, days, dark, appearance, now, zone) } }
    }

    private suspend fun <T> readSource(block: suspend () -> T): Source<T> {
        coroutineContext.ensureActive()
        return try {
            Source.Success(block())
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            Log.w("WidgetRefresh", "Widget data read failed", failure)
            if (permissionFailure(failure)) Source.Unavailable else {
                retryNeeded = true
                Source.Failed
            }
        }
    }

    private suspend fun <T> safely(block: suspend () -> T): T? {
        coroutineContext.ensureActive()
        return try {
            block()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            Log.w("WidgetRefresh", "Widget data or rendering failed", failure)
            if (!permissionFailure(failure)) retryNeeded = true
            null
        }
    }

    companion object {
        private const val PERIODIC = "widget_refresh_periodic"
        private const val MAX_RETRIES = 3
        private val renderLock = Mutex()
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<WidgetRefreshWorker>(15, TimeUnit.MINUTES)
                    .setInitialDelay(15, TimeUnit.MINUTES).build())
        }
        fun cancel(context: Context) {
            if (!WidgetIds(context).empty()) return
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        }
        fun refresh(context: Context) {
            if (WidgetIds(context).empty()) { cancel(context); return }
            schedule(context)
            WorkManager.getInstance(context).enqueueUniqueWork("widget_now", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build())
        }
    }
}

private sealed class Source<out T> {
    data class Success<T>(val value: T) : Source<T>()
    object Unavailable : Source<Nothing>()
    object Failed : Source<Nothing>()
    fun valueOrNull(): T? = (this as? Success)?.value
}

private fun permissionFailure(failure: Throwable): Boolean {
    var current: Throwable? = failure
    repeat(10) {
        val cause = current ?: return false
        if (cause is SecurityException) return true
        current = cause.cause?.takeUnless { it === cause }
    }
    return false
}

private class WidgetIds(context: Context) {
    val usage = UsageWidgetReceiver.ids(context)
    val budget = BudgetWidgetReceiver.ids(context)
    val focus = FocusWidgetReceiver.ids(context)
    val map = TimeMapWidgetReceiver.ids(context)
    val opening = OpeningWidgetReceiver.ids(context)
    val weekly = WeeklyWidgetReceiver.ids(context)
    val usual = UsualWidgetReceiver.ids(context)
    fun empty() = listOf(usage, budget, focus, map, opening, weekly, usual).all { it.isEmpty() }
}
