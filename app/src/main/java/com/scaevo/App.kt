package com.scaevo

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.WorkManager
import com.scaevo.focus.BankStore
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class App : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var bankStore: BankStore

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        bankStore
        val workManager = WorkManager.getInstance(this)
        com.scaevo.worker.DailyAggregationWorker.schedule(workManager)
        com.scaevo.worker.WidgetRefreshWorker.refresh(this)
    }
}
