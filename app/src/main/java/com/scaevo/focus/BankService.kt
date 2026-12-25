package com.scaevo.focus

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import java.util.Locale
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

    private fun notification(state: BankState): Notification {
        val focus = state.mode == BankMode.Focus
        val pause = Intent(this, BankService::class.java).setAction(PAUSE)
            .setData(Uri.parse("scaevo://bank/pause/${state.runId}")).putExtra(RUN, state.runId)
        val action = PendingIntent.getService(this, 0, pause, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val now = System.currentTimeMillis()
        val whenMs = if (focus) now - state.sessionMs else now + state.balanceMs
        val elapsed = formatDuration(state.sessionMs)
        val title = when {
            focus && state.running -> "Focus mode active"
            focus -> "Focus paused"
            state.running -> "Relax mode active"
            else -> "Relax paused"
        }
        val detail = when {
            focus && state.running -> "In focus in the background for $elapsed"
            focus -> "Paused after $elapsed"
            state.running -> "Relaxing · ${formatDuration(state.balanceMs)} available"
            else -> "Relax paused · ${formatDuration(state.balanceMs)} available"
        }
        val builder = NotificationCompat.Builder(this, BankAlerts.STATUS)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setContentIntent(BankAlerts.content(this))
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setShowWhen(state.running)
            .setWhen(whenMs).setUsesChronometer(state.running)
            .setChronometerCountDown(!focus)
            .addAction(0, "Pause", action)
        if (Build.VERSION.SDK_INT >= 36) {
            // API 36 base promotes colorized notifications; Android 16 QPR1+ replaces that
            // with an explicit opt-in and rejects colorized notifications.
            builder.setColorized(!supportsPromotedRequest())
        }
        val notification = builder.build()
        requestPromotedOngoing(notification)
        return notification
    }

    private fun formatDuration(ms: Long): String {
        val total = ms.coerceAtLeast(0L) / 1000
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return if (hours > 0) String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(Locale.US, "%d:%02d", minutes, seconds)
    }

    private fun supportsPromotedRequest(): Boolean = try {
        Notification::class.java.getMethod("isRequestPromotedOngoing")
        true
    } catch (_: NoSuchMethodException) {
        false
    }

    private fun requestPromotedOngoing(notification: Notification) {
        if (Build.VERSION.SDK_INT < 36 || !supportsPromotedRequest()) return
        try {
            val key = Notification::class.java
                .getField("EXTRA_REQUEST_PROMOTED_ONGOING").get(null) as? String ?: return
            notification.extras?.putBoolean(key, true)
        } catch (_: Throwable) {
            // Leave the standard ongoing timer notification when promotion cannot be requested.
        }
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
