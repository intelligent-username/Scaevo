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
        val day = if (needDay) safely { repository.readDay(today, zone, now) } else null
        val ruleState = if (needDay) safely { rules.refresh() } else null
        val bankState = if (ids.focus.isNotEmpty()) safely { bank.projectedWhenReady() } else null
        val reports = if (ids.weekly.isNotEmpty() || ids.usual.isNotEmpty()) safely {
            history.read(ReportRange(Period.Custom, today.minusDays(7), today.minusDays(1)))
        }.orEmpty() else emptyList()
        val validDate = Instant.now().atZone(zone).toLocalDate() == today
        if (!validDate) return Result.retry()
        val validDay = day?.takeIf { it.date == today }
        val days = widgetHistory(today, reports, validDay)
        render(ids, validDay, ruleState, bankState, today, now, zone, days)
        return if (retryNeeded && runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
    }

    private suspend fun render(ids: WidgetIds, day: com.scaevo.data.repository.UsageDay?,
        ruleState: com.scaevo.blocking.RuleSettings?, bankState: com.scaevo.focus.BankState?,
        today: java.time.LocalDate, now: Instant, zone: ZoneId, days: List<WidgetHistoryDay>) {
        val context = applicationContext
        val appearance = settings.appearance.value
        val dark = appearance.mode.isDark(context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
        val config = WidgetConfigStore(context)
        ids.usage.forEach { id -> safely { UsageWidgetReceiver.update(context, intArrayOf(id), day, dark,
            appearance, ruleState?.policy()?.categories.orEmpty()) } }
        ids.budget.forEach { id -> safely { BudgetWidgetReceiver.update(context, id,
            config.get(WidgetTarget.Budget, id), widgetConfigureIntent(context, id, WidgetTarget.Budget),
            ruleState, day, dark, appearance) } }
        ids.focus.forEach { id -> safely { FocusWidgetReceiver.update(context, intArrayOf(id), bankState, dark, appearance) } }
        ids.map.forEach { id -> safely { TimeMapWidgetReceiver.update(context, intArrayOf(id), day, dark, appearance) } }
        ids.opening.forEach { id -> safely { OpeningWidgetReceiver.update(context, intArrayOf(id),
            if (ruleState == null) null else day, dark,
            appearance, config.get(WidgetTarget.Opening, id)?.let { mapOf(id to it) }.orEmpty(),
            ruleState?.policy()?.excluded.orEmpty()) } }
        ids.weekly.forEach { id -> safely { WeeklyWidgetReceiver.update(context, intArrayOf(id), today,
            days, dark, appearance, now, zone) } }
        ids.usual.forEach { id -> safely { UsualWidgetReceiver.update(context, intArrayOf(id), today,
            now.atZone(zone).hour, days, dark, appearance, now, zone) } }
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
