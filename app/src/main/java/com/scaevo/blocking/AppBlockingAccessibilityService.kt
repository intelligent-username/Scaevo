package com.scaevo.blocking

import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import com.scaevo.R
import com.scaevo.data.usage.UsageStatsHelper
import com.scaevo.data.settings.UserSettingsRepository
import com.scaevo.focus.BankMode
import com.scaevo.focus.BankStore
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AppBlockingAccessibilityService : AccessibilityService() {

    private val entryPoint by lazy {
        EntryPointAccessors.fromApplication(
            applicationContext,
            BlockingServiceEntryPoint::class.java
        )
    }
    private val rules by lazy { entryPoint.ruleStore() }
    private val usageStatsHelper by lazy { entryPoint.usageStatsHelper() }
    private val bank by lazy { entryPoint.bankStore() }
    private val preferences by lazy { entryPoint.userSettingsRepository() }
    private val history by lazy { getSharedPreferences("interventions", MODE_PRIVATE) }

    private var connection: CoroutineScope? = null
    private var decision: Job? = null
    private var observedPackage: String? = null
    private var lastWindowTime = 0L
    private val scanLock = Mutex()
    private val handler = Handler(Looper.getMainLooper())
    private var forceStop: ForceStopRequest? = null
    private var forceStopStage = 0
    private class ForceStopRequest(val target: String, val notice: Intent, var deadline: Long)
    private val forceStopPoll = object : Runnable {
        override fun run() {
            val request = forceStop ?: return
            if (!awake() || SystemClock.uptimeMillis() > request.deadline) {
                Log.w(TAG, "Force stop UI timed out for ${request.target}")
                finishForceStop(request)
                return
            }
            val root = rootInActiveWindow
            if (root == null) {
                handler.postDelayed(this, 150)
                return
            }
            val clicked = if (forceStopStage == 0) {
                findForceStopButton(root)?.let(::clickNode) ?: false
            } else {
                findConfirmButton(root)?.let(::clickNode) ?: false
            }
            if (!clicked) {
                handler.postDelayed(this, 150)
                return
            }
            if (forceStopStage == 0) {
                forceStopStage = 1
                request.deadline = SystemClock.uptimeMillis() + 2_000
                handler.postDelayed(this, 250)
            } else {
                handler.postDelayed({ finishForceStop(request) }, 300)
            }
        }
    }
    private val unlockReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            if (awake()) evaluateWindow()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        disconnect()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        connection = scope
        androidx.core.content.ContextCompat.registerReceiver(this, unlockReceiver,
            android.content.IntentFilter(Intent.ACTION_USER_PRESENT).apply { addAction(Intent.ACTION_SCREEN_ON) },
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            BlockingForegroundService.start(applicationContext)
        } catch (error: IllegalStateException) {
            Log.w(TAG, "Foreground service start rejected", error)
        } catch (error: SecurityException) {
            Log.w(TAG, "Foreground service start denied", error)
        }
        scope.launch {
            while (isActive) {
                try {
                    rules.refresh()
                    connected.value = true
                    rules.state.collectLatest { settings ->
                        evaluateWindow()
                        val due = settings.ledger.pending.values.map { it.dueMs } +
                            listOfNotNull(settings.focus?.untilMs)
                        due.minOrNull()?.let {
                            delay((it - System.currentTimeMillis()).coerceAtLeast(1L))
                            rules.refresh()
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.e(TAG, "Cannot load blocking rules", error)
                    connected.value = false
                    delay(10_000)
                }
            }
        }
        scope.launch { bank.state.collectLatest { evaluateWindow() } }
        scope.launch { preferences.warningMinutes.collectLatest { evaluateWindow() } }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (event.eventTime < lastWindowTime) return
        lastWindowTime = event.eventTime
        val target = event.packageName?.toString()?.takeIf { it.isNotBlank() } ?: return
        if (target == "com.android.systemui" || target == "android") {
            if (awake()) evaluateWindow()
            return
        }
        if (target == observedPackage && decision?.isActive == true) return
        observedPackage = target
        evaluateWindow()
    }

    private fun essential(target: String): Boolean {
        if (target == packageName || target in systemPackages) return true
        val input = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        if (input?.let { ComponentName.unflattenFromString(it)?.packageName } == target) return true
        val telecom = getSystemService(TELECOM_SERVICE) as? TelecomManager
        return target == telecom?.defaultDialerPackage || usageStatsHelper.isHomePackage(target)
    }

    private fun evaluateWindow() {
        if (forceStop != null) return
        decision?.cancel()
        val scope = connection ?: return
        val target = observedPackage ?: return
        val settings = rules.state.value
        val policy = settings.policy()
        val targets = setOfNotNull(target, policy.categories[target])
        val timed = targets.any { it in policy.limits }
        val scheduled = policy.schedules.any { it.target in targets }
        val relax = policy.requiresRelax(target)
        if (!timed && !scheduled && !relax && policy.focus?.targets?.any { it in targets } != true) return
        if (essential(target)) return
        decision = scope.launch {
            while (isActive && observedPackage == target && settings == rules.state.value) {
                if (!awake()) {
                    return@launch
                }
                val now = ZonedDateTime.now()
                val current = settings.policy(now.toLocalDate())
                val preliminary = current.evaluate(target, now, null)
                val usage = if (preliminary.reason == "Usage access unavailable") usageToday(now) else null
                val base = if (usage != null) current.evaluate(target, now, usage) else preliminary
                val live = bank.projected()
                val available = live.running && live.mode == BankMode.Relax && live.balanceMs > 0
                val result = current.gateRelax(target, base, available)
                if (result.blocked) {
                    redirect(target, settings, usage, now.toLocalDate())
                    return@launch
                }
                val remaining = result.remainingMs
                if (remaining == null && !scheduled && !relax) return@launch
                val boundary = now.withSecond(0).withNano(0).plusMinutes(1).toInstant().toEpochMilli()
                var deadline = boundary
                if (remaining != null) {
                    val budget = result.target ?: return@launch
                    val cap = current.limits.getValue(budget)
                    val thresholds = preferences.warningMinutes.value.filter { it < cap }
                    thresholds.lastOrNull { remaining <= it * 60_000L }?.let {
                        warn(budget, settings.names[budget] ?: usageStatsHelper.getAppLabel(target), it)
                    }
                    val next = thresholds.firstOrNull { it * 60_000L < remaining } ?: 0
                    deadline = minOf(deadline, now.toInstant().toEpochMilli() + remaining - next * 60_000L)
                }
                if (relax && available) {
                    deadline = minOf(deadline, now.toInstant().toEpochMilli() + live.balanceMs)
                }
                if (remaining != null) deadline = minOf(deadline, now.toInstant().toEpochMilli() + 15_000L)
                delay((deadline - System.currentTimeMillis()).coerceAtLeast(250L))
            }
        }
    }

    private fun awake() = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive &&
        !(getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    private suspend fun usageToday(now: ZonedDateTime): Map<String, Long>? =
        withContext(Dispatchers.IO) {
            // Android's synchronous event query cannot be cancelled mid-scan.
            scanLock.withLock {
                try {
                    val start = now.toLocalDate().atStartOfDay(now.zone).toInstant().toEpochMilli()
                    usageStatsHelper.snapshot(start, now.toInstant().toEpochMilli(), zone = now.zone)
                        ?.takeIf { it.hasEvents }?.byPackage?.mapValues { it.value.sum() }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Usage unavailable; enforcing timed restriction", error)
                    null
                }
            }
        }

    private suspend fun redirect(target: String, settings: RuleSettings, usage: Map<String, Long>?, usageDate: LocalDate) {
        repeat(3) { attempt ->
            if (attempt > 0) delay(200)
            if (!awake() || target != observedPackage || settings != rules.state.value || essential(target)) return
            val live = bank.projected()
            val available = live.running && live.mode == BankMode.Relax && live.balanceMs > 0
            val now = ZonedDateTime.now()
            val policy = settings.policy(now.toLocalDate())
            val currentUsage = usage.takeIf { usageDate == now.toLocalDate() }
            val result = policy.gateRelax(target, policy.evaluate(target, now, currentUsage), available)
            if (!result.blocked) return
            if (performGlobalAction(GLOBAL_ACTION_HOME)) {
                observedPackage = null
                val key = LocalDate.now().toString()
                history.edit().putInt(key, history.getInt(key, 0) + 1).apply()
                val label = try {
                    usageStatsHelper.getAppLabel(target).takeIf { it.isNotBlank() } ?: target
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w(TAG, "App label unavailable", error)
                    target
                }.take(200)
                val explanation = policy.explain(target, now, currentUsage, available)
                val reasons = listOfNotNull(explanation.primary) + explanation.secondary.take(12)
                fun name(reason: BlockReason): String {
                    val targetName = reason.target?.let {
                        settings.names[it] ?: if (it == target) label else it
                    }.orEmpty()
                    return listOf(reason.kind, reason.detail,
                        targetName).filter { it.isNotBlank() }.joinToString(" · ").take(200)
                }
                val notice = Intent(this, BlockedActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra("label", label)
                    .putExtra("target", target)
                    .putExtra("reason", explanation.primary?.kind ?: result.reason)
                    .putExtra("rule", explanation.primary?.let(::name) ?: result.reason)
                    .putExtra("until", explanation.primary?.untilMs ?: 0L)
                    .putStringArrayListExtra("secondary", ArrayList(reasons.drop(1).map {
                        ("${name(it)} · ${it.state.name.lowercase()}" +
                            (it.untilMs?.let { end ->
                                " · ends " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(end))
                            } ?: "")).take(200)
                    }))
                closeBlockedApp(target, notice)
                return
            }
        }
        Log.w(TAG, "HOME action rejected after retries")
    }

    private fun closeBlockedApp(packageName: String, notice: Intent) {
        val manager = getSystemService(ActivityManager::class.java)
        fun kill() {
            try {
                manager?.killBackgroundProcesses(packageName)
            } catch (error: Exception) {
                Log.w(TAG, "Could not close blocked app", error)
            }
        }
        // HOME is asynchronous; retry after the blocked task is actually backgrounded.
        // Android 14+ restricts this to Scaevo's own processes, so fall back to a real force stop.
        kill()
        handler.postDelayed({ kill() }, 500)
        handler.postDelayed({ kill() }, 1_500)
        val scope = connection
        if (scope == null) {
            beginForceStop(packageName, notice)
            return
        }
        scope.launch(Dispatchers.IO) {
            val rooted = rootForceStop(packageName)
            withContext(Dispatchers.Main) {
                if (connection == null) return@withContext
                if (rooted) showNotice(notice) else beginForceStop(packageName, notice)
            }
        }
    }

    private fun rootForceStop(packageName: String): Boolean {
        if (!packageName.matches(Regex("[A-Za-z0-9_.]+"))) return false
        return try {
            val process = ProcessBuilder("su", "-c", "am force-stop $packageName")
                .redirectErrorStream(true).start()
            val finished = process.waitFor(2, TimeUnit.SECONDS)
            if (!finished) {
                process.destroy()
                false
            } else process.exitValue() == 0
        } catch (cancelled: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } catch (error: Exception) {
            false
        }
    }

    private fun beginForceStop(packageName: String, notice: Intent) {
        handler.removeCallbacks(forceStopPoll)
        val request = ForceStopRequest(packageName, notice, SystemClock.uptimeMillis() + 5_000)
        forceStop = request
        forceStopStage = 0
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (error: Exception) {
            Log.w(TAG, "Could not open app info", error)
            finishForceStop(request)
            return
        }
        handler.postDelayed(forceStopPoll, 250)
    }

    private fun finishForceStop(request: ForceStopRequest) {
        if (forceStop !== request) return
        handler.removeCallbacks(forceStopPoll)
        forceStop = null
        forceStopStage = 0
        performGlobalAction(GLOBAL_ACTION_HOME)
        observedPackage = null
        showNotice(request.notice)
    }

    private fun showNotice(notice: Intent) {
        try {
            startActivity(notice)
        } catch (error: Exception) {
            Log.w(TAG, "Block notice unavailable", error)
        }
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        repeat(4) {
            val candidate = current ?: return false
            if (candidate.isClickable && candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            current = candidate.parent
        }
        return false
    }

    private fun findNode(node: AccessibilityNodeInfo,
                         predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (predicate(node)) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findNode(child, predicate)?.let { return it }
        }
        return null
    }

    private fun findForceStopButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val ids = listOf(
            "com.android.settings:id/force_stop_button",
            "com.android.settings:id/force_stop",
            "com.samsung.android.settings:id/force_stop_button",
            "com.miui.securitycenter:id/force_stop_button"
        )
        for (id in ids) {
            root.findAccessibilityNodeInfosByViewId(id)
                ?.firstOrNull { it.isEnabled && it.isVisibleToUser }?.let { return it }
        }
        return findNode(root) { node ->
            if (!node.isEnabled || !node.isVisibleToUser) return@findNode false
            val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
            text == "force stop" || text == "force close" || text == "stop" ||
                text == "强行停止" || text == "强制停止"
        }
    }

    private fun findConfirmButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val ids = listOf("android:id/button1", "com.android.settings:id/button1")
        for (id in ids) {
            root.findAccessibilityNodeInfosByViewId(id)
                ?.firstOrNull { it.isEnabled && it.isVisibleToUser }?.let { return it }
        }
        return findNode(root) { node ->
            if (!node.isEnabled || !node.isVisibleToUser) return@findNode false
            if (node.viewIdResourceName.orEmpty().contains("force_stop")) return@findNode false
            val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
            text == "ok" || text == "yes" || text == "confirm" || text == "force stop" ||
                text == "确定" || text == "强制停止" || text == "强行停止"
        }
    }

    private fun warn(target: String, label: String, minutes: Int) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val key = "warning:$target:$minutes"
        val day = LocalDate.now().toEpochDay()
        if (history.getLong(key, -1) == day || !manager.areNotificationsEnabled()) return
        val channel = "budget_warnings"
        manager.createNotificationChannel(NotificationChannel(channel, "Time remaining", NotificationManager.IMPORTANCE_DEFAULT))
        val notice = NotificationCompat.Builder(this, channel).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(label).setContentText("$minutes min left today").setAutoCancel(true).build()
        try {
            manager.notify(target, minutes, notice)
            history.edit().putLong(key, day).apply()
        } catch (error: SecurityException) {
            Log.w(TAG, "Warning permission denied", error)
        }
    }

    override fun onInterrupt() {
        decision?.cancel()
        observedPackage = null
    }

    override fun onUnbind(intent: Intent): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        if (connection != null) unregisterReceiver(unlockReceiver)
        connection?.cancel()
        connection = null
        decision = null
        handler.removeCallbacksAndMessages(null)
        forceStop = null
        forceStopStage = 0
        observedPackage = null
        connected.value = false
        stopService(Intent(this, BlockingForegroundService::class.java))
    }

    companion object {
        val connected = MutableStateFlow(false)
        private const val TAG = "ScaevoBlocking"
        val systemPackages = setOf("android", "com.android.systemui", "com.android.settings",
            "com.android.phone", "com.android.server.telecom", "com.android.emergency",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.samsung.android.dialer", "com.android.dialer", "com.google.android.dialer")
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface BlockingServiceEntryPoint {
        fun ruleStore(): RuleStore
        fun usageStatsHelper(): UsageStatsHelper
        fun bankStore(): BankStore
        fun userSettingsRepository(): UserSettingsRepository
    }
}
