package com.scaevo.focus

import android.app.NotificationManager
import android.app.Service
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@AndroidEntryPoint
class BankService : Service() {
    @Inject lateinit var store: BankStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutex = Mutex()
    private var ticker: Job? = null
    private var lastStart = 0
    private var activeRun: Long? = null

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            store.state.collect { latest ->
                if (!latest.running && activeRun != null) mutex.withLock {
                    val projected = store.projected()
                    if (!projected.running && projected.runId == activeRun) {
                        runCatching { BankAlerts.complete(this@BankService, store) }
                        update(projected)
                    }
                } else if (latest.running && latest.runId == activeRun && latest.mode == BankMode.Relax) {
                    // Credit imports can extend a running Relax session; keep its countdown and alarm in step.
                    BankAlerts.schedule(this@BankService, latest)
                    getSystemService(NotificationManager::class.java)
                        ?.notify(BankAlerts.STATUS_ID, notification(latest))
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        try {
            BankAlerts.channels(this)
            startForeground(BankAlerts.STATUS_ID, notification(store.projected()))
        } catch (error: RuntimeException) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        scope.launch {
            mutex.withLock {
                try {
                    handle(intent, startId)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    android.util.Log.e("FocusTimer", "Unable to update timer", error)
                    stopSelf(startId)
                }
            }
        }
        return START_STICKY
    }

    private suspend fun handle(intent: Intent?, startId: Int) {
        var state = store.dispatch(BankAction.Sync)
        BankAlerts.complete(this, store)
        state = when (intent?.action) {
            START -> store.dispatch(BankAction.Start, intent.getLongExtra(RUN, -1))
            PAUSE -> store.dispatch(BankAction.Pause, intent.getLongExtra(RUN, -1))
            else -> state
        }
        BankAlerts.complete(this, store)
        if (startId == lastStart) update(state)
    }

    private fun update(state: BankState) {
        ticker?.cancel()
        activeRun = state.runId.takeIf { state.running }
        BankAlerts.schedule(this, state)
        if (!state.running) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(lastStart)
            return
        }
        startForeground(BankAlerts.STATUS_ID, notification(state))
        ticker = scope.launch {
            while (true) {
                val remaining = store.projected().balanceMs
                delay(if (state.mode == BankMode.Relax) remaining.coerceIn(1L, 30_000L) else 30_000L)
                mutex.withLock {
                    val current = try {
                        store.dispatch(BankAction.Sync).also {
                            BankAlerts.complete(this@BankService, store)
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Exception) {
                        android.util.Log.w("FocusTimer", "Could not checkpoint timer", error)
                        if (store.projected().completed) {
                            stopSelf(lastStart)
                            return@launch
                        }
                        return@withLock
                    }
                    if (!current.running || current.runId != state.runId) {
                        update(current)
                        return@launch
                    }
                }
            }
        }
    }

    private fun notification(state: BankState): android.app.Notification {
        val pause = Intent(this, BankService::class.java).setAction(PAUSE)
            .setData(Uri.parse("scaevo://bank/pause/${state.runId}")).putExtra(RUN, state.runId)
        val action = PendingIntent.getService(this, 0, pause, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val whenMs = if (state.mode == BankMode.Relax) System.currentTimeMillis() + state.balanceMs
            else System.currentTimeMillis() - state.sessionMs
        return NotificationCompat.Builder(this, BankAlerts.STATUS)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(if (state.mode == BankMode.Focus) "Focus in progress" else "Relax in progress")
            .setContentText("Tap to open Focus").setContentIntent(BankAlerts.content(this))
            .setOngoing(true).setOnlyAlertOnce(true).setWhen(whenMs).setUsesChronometer(state.running)
            .setChronometerCountDown(state.mode == BankMode.Relax)
            .addAction(0, "Pause", action).build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val START = "com.scaevo.bank.START"
        private const val PAUSE = "com.scaevo.bank.PAUSE"
        private const val RUN = "run"

        fun start(context: Context, run: Long) {
            ContextCompat.startForegroundService(context, Intent(context, BankService::class.java)
                .setAction(START).putExtra(RUN, run))
        }
    }
}
