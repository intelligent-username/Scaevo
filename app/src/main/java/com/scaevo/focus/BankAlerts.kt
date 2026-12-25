package com.scaevo.focus

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.scaevo.MainActivity
import com.scaevo.worker.WidgetRefreshWorker
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable

internal object BankAlerts {
    const val STATUS = "bank_status"
    private const val COMPLETE = "bank_complete_urgent"
    const val STATUS_ID = 1002
    private const val COMPLETE_ID = 1003

    fun channels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(STATUS, "Focus timer", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel(COMPLETE, "Relax complete", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(false)
        })
    }

    fun content(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).putExtra("shortcut", "focus")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, STATUS_ID, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun alarm(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, BankAlarmReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(alarm(context))
    }

    fun schedule(context: Context, state: BankState) {
        cancel(context)
        if (!state.running || state.mode != BankMode.Relax || state.balanceMs <= 0) return
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val at = state.anchor.elapsedMs + state.balanceMs
        if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) {
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarm(context))
                return
            } catch (_: SecurityException) {
                // Access can change between the permission check and scheduling.
            }
        }
        manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarm(context))
    }

    suspend fun complete(context: Context, store: BankStore) {
        if (!store.projected().completed) return
        withContext(NonCancellable) {
            if (store.claimCompletion() != null) notifyCompletion(context)
        }
    }

    private fun notifyCompletion(context: Context) {
        channels(context)
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
        vibrator?.vibrate(VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE))
        val open = content(context)
        val notification = NotificationCompat.Builder(context, COMPLETE)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Relax complete")
            .setContentText("Your available time has ended.")
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true).build()
        try {
            context.getSystemService(NotificationManager::class.java)?.notify(COMPLETE_ID, notification)
        } catch (_: SecurityException) {
            // Notification permission is optional.
        }
        val focus = Intent(context, MainActivity::class.java).putExtra("shortcut", "focus")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        try {
            context.startActivity(focus)
        } catch (failure: Exception) {
            android.util.Log.w("FocusTimer", "Could not open Focus tab", failure)
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface BankAlarmEntryPoint {
    fun bankStore(): BankStore
}

class BankAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            settleBankAlarm(
                settle = {
                    val completed = withTimeoutOrNull(8_000) {
                        val store = EntryPointAccessors.fromApplication(context, BankAlarmEntryPoint::class.java).bankStore()
                        store.dispatch(BankAction.Sync)
                        BankAlerts.complete(context, store)
                        true
                    }
                    if (completed == null) {
                        android.util.Log.w("FocusTimer", "Timed out settling timer alarm")
                    }
                },
                onSettlementFailure = { error ->
                    android.util.Log.w("FocusTimer", "Could not settle timer alarm", error)
                },
                refresh = { WidgetRefreshWorker.refresh(context) },
                onRefreshFailure = { error ->
                    android.util.Log.w("FocusTimer", "Could not refresh widgets after timer alarm", error)
                },
                finish = { pending.finish() }
            )
        }
    }
}
