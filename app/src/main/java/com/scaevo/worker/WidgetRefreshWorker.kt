package com.scaevo.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.*
import com.scaevo.data.repository.UsageRepository
import com.scaevo.data.settings.UserSettingsRepository
import com.scaevo.widget.UsageWidgetReceiver
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

@HiltWorker
class WidgetRefreshWorker @AssistedInject constructor(
    @Assisted context: Context, @Assisted params: WorkerParameters,
    private val repository: UsageRepository, private val settings: UserSettingsRepository
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ids = UsageWidgetReceiver.ids(applicationContext)
        if (ids.isEmpty()) return Result.success()
        val day = try { repository.readDay() }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null }
        UsageWidgetReceiver.update(applicationContext, ids, day, settings.darkModeEnabled.value, settings.appearance.value)
        return Result.success()
    }

    companion object {
        private const val PERIODIC = "widget_refresh_periodic"
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<WidgetRefreshWorker>(15, TimeUnit.MINUTES)
                    .setInitialDelay(15, TimeUnit.MINUTES).build())
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        }

        fun refresh(context: Context) {
            if (UsageWidgetReceiver.ids(context).isEmpty()) return
            WorkManager.getInstance(context).enqueueUniqueWork("widget_now", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build())
        }
    }
}
