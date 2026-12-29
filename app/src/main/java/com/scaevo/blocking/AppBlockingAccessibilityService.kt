package com.scaevo.blocking

import android.accessibilityservice.AccessibilityService
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.util.Log
import android.view.Display
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.scaevo.MainActivity
import com.scaevo.R
import com.scaevo.blocking.BlockSession.Phase
import com.scaevo.blocking.BlockSession.Signal
import com.scaevo.blocking.BlockSession.Surface
import com.scaevo.data.settings.UserSettingsRepository
import com.scaevo.data.usage.UsageStatsHelper
import com.scaevo.focus.BankStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AppBlockingAccessibilityService : AccessibilityService() {
    private val entryPoint by lazy {
        EntryPointAccessors.fromApplication(applicationContext, BlockingServiceEntryPoint::class.java)
    }
    private val rules by lazy { entryPoint.ruleStore() }
    private val usageStatsHelper by lazy { entryPoint.usageStatsHelper() }
    private val bank by lazy { entryPoint.bankStore() }
    private val preferences by lazy { entryPoint.userSettingsRepository() }
    private val history by lazy { getSharedPreferences("interventions", MODE_PRIVATE) }
    private val overlay by lazy { BlockOverlay(this, preferences, ::onFirstDraw, ::lostCover) }
    private val colorOverlay by lazy { ColorOverlay(this) }
    private val ops by lazy { getSystemService(APP_OPS_SERVICE) as AppOpsManager }
    private val debug by lazy { applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 }

    private var connection: CoroutineScope? = null
    private var session = BlockSession(0, connected = false)
    private var roles: Set<String>? = null
    private var rolesJob: Job? = null
    private var retryFrame: Job? = null
    private var pendingWindows: Job? = null
    private val owners = mutableMapOf<Int, String>()
    private val coveredWindow = CoveredWindow()
    private var wake: Job? = null
    private var safety: Job? = null
    private var exitTimeout: Job? = null
    private var ruleWake: Job? = null
    private var settings: RuleSettings? = null
    private var rulesReady = false
    private var bankReady = false
    private var bankFailed = false
    private var rejected = false
    private val recovery = CoverRecovery()
    private var retryCover: Job? = null
    private var drawTimeout: Job? = null
    private var usage = BlockingUsage()
    private var sampleSequence = 0L
    private var model: BlockOverlayModel? = null
    private var label = ""
    private var labelJob: Job? = null
    private var retryExit = false
    private var trace = 0L
    private var opaqueDrawn = false
    private var homeAttempted = false
    private var heldAt = 0L
    private var launchers: Set<String> = emptySet()
    private val blockedTargets = mutableSetOf<String>()
    private var pane: Pane? = null

    private data class Observation(
        val id: Int, val pkg: String?, val stateChange: Boolean,
        val time: Long, val receipt: Long
    )

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val receipt = SystemClock.uptimeMillis()
        if (event == null || connection == null) return
        if (Build.VERSION.SDK_INT >= 33 && secondaryDisplay(event.displayId)) return
        if (event.eventTime < session.lastEventTime) return
        val stateChange = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (!stateChange && event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return
        // The target is already Home under the cover, so the system Home gesture only
        // re-announces the launcher. Treat that as leaving the cover.
        if (stateChange && session.phase == Phase.Held && model?.leaving != true &&
            SystemClock.uptimeMillis() - heldAt > 800L &&
            event.packageName?.toString()?.let { it in launchers } == true) {
            requestExit(BlockExit.Home)
            return
        }
        if (stateChange && event.packageName?.toString() == packageName && overlay.attached &&
            session.phase != Phase.Leaving) return
        // Window animation and inset changes arrive in bursts. Read the live list once
        // per frame, but never queue a foreground change behind a geometry update.
        if (!stateChange) {
            if (pendingWindows?.isActive != true) pendingWindows = connection?.launch {
                delay(16L)
                pendingWindows = null
                accept()
            }
            return
        }
        pendingWindows?.cancel()
        if (owners[event.windowId] != event.packageName?.toString()) owners.remove(event.windowId)
        accept(Observation(event.windowId, event.packageName?.toString()?.takeIf { it.isNotBlank() },
            stateChange, event.eventTime, receipt))
    }

    /** Serialize foreground transitions before running any policy or asynchronous work. */
    private fun accept(event: Observation? = null, refresh: Boolean = false, finalAttempt: Boolean = false) {
        if (connection == null) return
        if (!awake()) return suspendTracking()
        var surface = inspect(event)
        // A previously blocked app reopened from recents or new task: cover it while
        // the window list settles instead of showing its first frames.
        val hinted = event?.pkg
        if (surface == Surface.Unknown && event?.stateChange == true && session.phase != Phase.Held &&
            hinted != null && hinted in blockedTargets) {
            surface = Surface.App(hinted)
        }
        // Do not destroy the window in response to its own focus transfer. The retry
        // job has a fixed deadline: a stream of unknown events cannot extend it.
        if (surface == Surface.Unknown && !finalAttempt) {
            retryInspection()
            return
        }
        val previous = session
        session = session.reduce(Signal.Observe(surface, event?.time))
        if (surface == Surface.Ime || surface == Surface.Overlay) return
        // The cover is pinned over Home after holding the target in the background.
        if (session.phase == Phase.Held) {
            retryFrame?.cancel()
            retryFrame = null
            if (refresh) reconcile()
            return
        }
        val changed = previous.foregroundEpoch != session.foregroundEpoch
        if (changed) resetTarget()
        if (surface == Surface.Unknown) {
            mark("unresolved")
            hide()
            return
        }
        val recovering = retryFrame?.isActive == true
        retryFrame?.cancel()
        retryFrame = null
        if (surface == Surface.Essential) {
            if (model != null) mark("essential")
            countedTarget = null
            recovery.select(null)
            hide()
            return
        }
        val nextPane = (surface as Surface.App).pane
        val resized = pane != nextPane
        pane = nextPane
        if (changed) {
            recovery.select(session.target)
            if (countedTarget != session.target) countedTarget = null
            trace++
            event?.let { mark("event", it.time); mark("receipt", it.receipt) }
        }
        if (changed || refresh || resized || recovering) reconcile()
    }

    private fun retryInspection() {
        if (retryFrame?.isActive == true) return
        retryFrame = connection?.launch {
            for (wait in listOf(16L, 48L, 112L)) {
                delay(wait)
                accept(refresh = true)
            }
            delay(224L)
            retryFrame = null
            accept(finalAttempt = true, refresh = true)
        }
    }

    private fun inspect(event: Observation?): Surface {
        if (roles == null) return Surface.Unknown
        return try {
            val list = windows
            try {
                classify(list, event)
            } finally {
                if (Build.VERSION.SDK_INT < 33) list.forEach { it.recycle() }
            }
        } catch (_: RuntimeException) {
            Log.w(TAG, "Window identity unavailable")
            Surface.Unknown
        }
    }

    private fun classify(list: List<AccessibilityWindowInfo>, event: Observation?): Surface {
        val visible = list.filter {
            Build.VERSION.SDK_INT < 30 || it.displayId == Display.DEFAULT_DISPLAY
        }
        // Root lookup is synchronous cross-process work. Only cache successful
        // lookups for the lifetime of a continuously visible application window.
        owners.keys.removeAll { id -> visible.none { it.id == id && it.type == AccessibilityWindowInfo.TYPE_APPLICATION } }
        val primary = visible.map { identity(it) }
        // Our own package emits events for the overlay window itself. Never use those
        // event hints: a stale window list would classify the overlay as essential and
        // tear the cover down in a loop. Resolve our own package from the window list only.
        val state = event?.takeIf { it.stateChange && !it.pkg.isNullOrBlank() && it.pkg != packageName }
        val keep = session.target?.takeIf { overlay.attached }
        val area = if (primary.any { it.kind == WindowKind.App && it.owner != null && it.owner !in roles.orEmpty() })
            safeArea() else null
        return coveredWindow.resolve(primary, roles.orEmpty(), area,
            state?.id?.takeIf { it >= 0 }, state?.pkg, keep)
    }

    private fun identity(window: AccessibilityWindowInfo): WindowIdentity {
        val kind = when (window.type) {
            AccessibilityWindowInfo.TYPE_APPLICATION -> WindowKind.App
            AccessibilityWindowInfo.TYPE_INPUT_METHOD -> WindowKind.Ime
            AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
            AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY -> WindowKind.Own
            else -> WindowKind.System
        }
        val region = Region()
        if (Build.VERSION.SDK_INT >= 30) window.getRegionInScreen(region)
        val owner = if (kind == WindowKind.App && !window.isInPictureInPictureMode) {
            owners[window.id] ?: appPackage(window)?.also { if (window.id >= 0) owners[window.id] = it }
        } else null
        return WindowIdentity(window.id, kind, owner, window.isActive, window.isFocused,
            window.isInPictureInPictureMode, region.bounds.pane(), region.isRect)
    }

    private fun safeArea(): Pane? {
        if (Build.VERSION.SDK_INT < 30) return null
        val metrics = (getSystemService(WINDOW_SERVICE) as WindowManager).currentWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        return Rect(metrics.bounds).apply { inset(insets) }.pane()
    }

    private fun Rect.pane() = Pane(left, top, right, bottom)

    private fun appPackage(window: AccessibilityWindowInfo): String? {
        val root = window.root ?: return null
        return try {
            root.packageName?.toString()?.takeIf { it.isNotBlank() }
        } finally {
            if (Build.VERSION.SDK_INT < 33) root.recycle()
        }
    }

    private fun awake() = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive &&
        !(getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    private fun loadRoles() {
        rolesJob?.cancel()
        rolesJob = connection?.launch {
            while (isActive) {
                try {
                    val loaded = withContext(Dispatchers.IO) { essentialPackages() }
                    roles = loaded
                    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    launchers = withContext(Dispatchers.IO) {
                        packageManager.queryIntentActivities(home, 0).map { it.activityInfo.packageName }.toSet()
                    }
                    updateStatus()
                    accept(refresh = true)
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: SecurityException) {
                    Log.w(TAG, "Essential roles unavailable")
                    roles = null
                    suspendTracking()
                    updateStatus()
                    delay(RETRY_MS)
                }
            }
        }
    }

    private fun essentialPackages(): Set<String> {
        val input = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val keyboard = input?.let { ComponentName.unflattenFromString(it)?.packageName }
        val dialer = (getSystemService(TELECOM_SERVICE) as? TelecomManager)?.defaultDialerPackage
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launchers = packageManager.queryIntentActivities(home, 0).map { it.activityInfo.packageName }
        val current = packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        val controllers = packageManager.queryIntentActivities(
            Intent("android.content.pm.action.REQUEST_PERMISSIONS"), PackageManager.MATCH_SYSTEM_ONLY
        ).map { it.activityInfo.packageName }
        return systemPackages + packageName + launchers + controllers +
            listOfNotNull(keyboard, dialer, current?.activityInfo?.packageName)
    }

    private fun resetTarget() {
        if (opaqueDrawn) usageStatsHelper.finishCover()
        colorOverlay.hide()
        cancelRecovery()
        wake?.cancel()
        exitTimeout?.cancel()
        labelJob?.cancel()
        labelJob = null
        label = ""
        retryExit = false
        opaqueDrawn = false
        homeAttempted = false
        heldAt = 0L
    }

    private fun invalidateUsage() {
        usage.invalidate()
        sampleSequence++
    }

    private fun evidence(policy: BudgetPolicy, pkg: String, now: ZonedDateTime, elapsed: Long): BlockingUsage.Evidence {
        if (!policy.needsUsage(pkg)) return BlockingUsage.Evidence()
        val targets = setOfNotNull(pkg, policy.categories[pkg])
        return usage.evidence(now, elapsed, pkg, session.foregroundEpoch, usageStatsHelper::coveredMs) { totals ->
            targets.any { target ->
                val cap = policy.limits[target] ?: 0
                cap > 0 && policy.consumed(target, totals) >= cap * 60_000L
            }
        }
    }

    /** A completion rechecks the newest foreground, never the original request's decision. */
    private fun requestUsage(pkg: String) {
        val scope = connection ?: return
        val request = usage.begin(ZonedDateTime.now(), SystemClock.elapsedRealtime(), pkg,
            session.foregroundEpoch) ?: return
        scope.launch {
            val totals = withContext(Dispatchers.IO) { scanLock.withLock { snapshot(request) } }
            if (usage.finish(request, ZonedDateTime.now(), SystemClock.elapsedRealtime(), totals,
                    hasEvents = totals != null)) sampleSequence++
            if (session.target != null) accept(refresh = true)
        }
    }

    private fun snapshot(request: BlockingUsage.Request): Map<String, Long>? = try {
        usageStatsHelper.snapshot(request.startMs, request.endMs, zone = request.cutoff.zone)
            ?.takeIf { it.hasEvents }?.byPackage?.mapValues { it.value.sum() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Log.w(TAG, "Usage unavailable")
        null
    }

    private fun reconcile() {
        val pkg = session.target ?: return
        val current = settings ?: return
        if (session.phase == Phase.Leaving || current != rules.state.value) return
        val elapsed = SystemClock.elapsedRealtime()
        val now = ZonedDateTime.now()
        val policy = current.policy(now.toLocalDate())
        val sample = evidence(policy, pkg, now, elapsed)
        val live = if (bankReady) bank.projected() else null
        val result = policy.resolve(pkg, now, sample.totals, live, sample.unavailable, bankFailed)
        val colors = preferences.colors.value
        val held = session.phase == Phase.Held
        mark("decision")
        if (result is BlockDecision.Allow) {
            blockedTargets -= pkg
            session = session.reduce(Signal.Allow)
            countedTarget = null
            hide()
            if (!held) colorOverlay.show(colors.resolve(pkg, policy.categories[pkg], result.decision.remainingMs), pane)
        } else {
            blockedTargets += pkg
            colorOverlay.hide()
            if (!cover(pkg, current, result)) return
        }
        val warnings = preferences.warningMinutes.value
        // An enforced denial freezes usage. Still wake for rule, bank and day changes
        // and retry unavailable evidence; never poll Android for a frozen countdown.
        val frozen = result is BlockDecision.Block && !sample.unavailable
        val refresh = if (frozen) null else sample.refreshInMs
        val wait = policy.nextWake(pkg, now, if (frozen) null else sample.totals, live,
            current.ledger.pending.values, if (colors.enabled) warnings + colors.thresholds else warnings, refresh)
        armWake(elapsed + wait)
        if (refresh == 0L) requestUsage(pkg)
        if (result is BlockDecision.Allow && !held) warning(current, policy, result.decision)
        else lookupLabel(pkg)
    }

    private fun armWake(deadline: Long) {
        wake?.cancel()
        wake = connection?.launch {
            delay((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
            accept(refresh = true)
        }
    }

    private fun cover(pkg: String, current: RuleSettings, result: BlockDecision): Boolean {
        if (recovery.gated) return false
        session = session.reduce(Signal.Cover)
        val explanation = (result as? BlockDecision.Block)?.explanation
        val next = BlockOverlayModel(session.foregroundEpoch, pkg, explanation, label,
            current.names, retry = retryExit, pane = pane)
        if (!render(next)) return false
        if (safety?.isActive != true) safety = connection?.launch {
            while (isActive && model != null) {
                delay(SAFETY_MS)
                if (opaqueDrawn) usageStatsHelper.checkpointCover()
                accept()
            }
        }
        return true
    }

    private fun render(next: BlockOverlayModel): Boolean {
        val previous = model
        model = next
        if (!overlay.showOrUpdate(next, ::requestExit)) {
            lostCover()
            return false
        }
        if (next != previous) mark(if (previous == null) "add" else "update")
        if (!opaqueDrawn && drawTimeout?.isActive != true) {
            drawTimeout = connection?.launch {
                delay(SAFETY_MS)
                if (!opaqueDrawn && model?.episode == next.episode) lostCover()
            }
        }
        return true
    }

    private fun lostCover() {
        if (model == null) return
        mark("lost")
        val leaving = session.phase == Phase.Leaving
        session = session.reduce(Signal.ExitFailed).reduce(Signal.Allow)
        wake?.cancel()
        exitTimeout?.cancel()
        hide()
        rejected = true
        updateStatus()
        if (leaving || connection == null) return
        val wait = recovery.failed() ?: return
        val failed = token() ?: return
        retryCover = connection?.launch {
            delay(wait)
            retryCover = null
            if (session.connection != failed.connection || session.foregroundEpoch != failed.foregroundEpoch ||
                session.target != failed.target) return@launch
            recovery.resume()
            // Reinspect and resolve live rules and usage, never replay the failed model.
            accept(refresh = true)
        }
    }

    private fun cancelRecovery() {
        retryCover?.cancel()
        retryCover = null
        recovery.resume()
        drawTimeout?.cancel()
        drawTimeout = null
    }

    private fun hide() {
        cancelRecovery()
        safety?.cancel()
        safety = null
        if (model == null) return
        mark("remove")
        if (opaqueDrawn) usageStatsHelper.finishCover()
        coveredWindow.clear()
        model = null
        retryExit = false
        opaqueDrawn = false
        homeAttempted = false
        heldAt = 0L
        overlay.hide()
    }

    private fun token() = settings?.let { session.token(it.revision, sampleSequence) }

    private fun current(token: BlockSession.Token) = session.accepts(token, rules.state.value.revision,
        sampleSequence, awake(), roles != null && token.target !in roles.orEmpty())

    private fun lookupLabel(pkg: String) {
        if (label.isNotEmpty() || labelJob?.isActive == true) return
        val token = token() ?: return
        labelJob = connection?.launch {
            val name = withContext(Dispatchers.IO) { appLabel(pkg) }
            labelJob = null
            if (model == null || session.target != pkg) return@launch
            if (current(token)) label = name
            accept(refresh = true)
        }
    }

    private fun appLabel(pkg: String): String = try {
        usageStatsHelper.getAppLabel(pkg).take(200).ifBlank { pkg }
    } catch (_: SecurityException) {
        pkg
    }

    private fun requestExit(exit: BlockExit) {
        val shown = model ?: return
        if ((session.phase != Phase.Covered && session.phase != Phase.Held) || shown.leaving) return
        accept(refresh = true)
        if (model?.episode != shown.episode ||
            (session.phase != Phase.Covered && session.phase != Phase.Held)) return
        session = session.reduce(Signal.Exit)
        retryExit = false
        if (!render(checkNotNull(model).copy(leaving = true, retry = false))) return
        if (session.held && (exit == BlockExit.Home || exit == BlockExit.Recents)) {
            // The target is already Home under the cover; reveal launcher or overview.
            session = session.reduce(Signal.Dismiss)
            hide()
            if (exit == BlockExit.Recents) navigate(BlockExit.Recents)
            return
        }
        if (!navigate(exit)) return restoreExit()
        exitTimeout = connection?.launch {
            delay(SAFETY_MS)
            restoreExit()
        }
    }

    private fun navigate(exit: BlockExit): Boolean = try {
        when (exit) {
            BlockExit.Home -> performGlobalAction(GLOBAL_ACTION_HOME)
            BlockExit.Recents -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            BlockExit.Focus -> {
                startActivity(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("shortcut", "focus"))
                true
            }
        }
    } catch (_: RuntimeException) {
        Log.w(TAG, "Requested exit unavailable")
        false
    }

    private fun restoreExit() {
        if (session.phase != Phase.Leaving) return
        session = session.reduce(Signal.ExitFailed)
        retryExit = true
        accept(refresh = true)
    }

    private fun mark(stage: String, time: Long = SystemClock.uptimeMillis()) {
        if (debug) Log.d(TAG, "${session.connection}:$trace $stage $time")
    }

    private fun onFirstDraw(drawn: BlockOverlayModel) {
        if (drawn != model || drawn.episode != session.foregroundEpoch || !awake()) return
        drawTimeout?.cancel()
        recovery.drawn()
        if (rejected) {
            rejected = false
            updateStatus()
        }
        if (!opaqueDrawn) {
            opaqueDrawn = true
            usageStatsHelper.startCover(drawn.target)
            mark("opaque")
        }
        // Full-screen covers background the target so playback and background work stop
        // while the cover stays pinned over the launcher until an explicit exit.
        if (drawn.explanation != null && drawn.pane == null && !homeAttempted &&
            session.phase == Phase.Covered) {
            homeAttempted = true
            if (performGlobalAction(GLOBAL_ACTION_HOME)) {
                session = session.reduce(Signal.Hold)
                heldAt = SystemClock.uptimeMillis()
                mark("held")
            }
        }
        if (drawn.explanation == null) return
        mark("reason")
        if (countedTarget == drawn.target) return
        countedTarget = drawn.target
        val key = LocalDate.now().toString()
        connection?.launch(Dispatchers.IO) {
            historyLock.withLock {
                history.edit().putInt(key, history.getInt(key, 0) + 1).apply()
            }
        }
    }

    private fun warning(current: RuleSettings, policy: BudgetPolicy, decision: BudgetPolicy.Decision) {
        val remaining = decision.remainingMs ?: return
        val budget = decision.target ?: return
        val cap = policy.limits.getValue(budget)
        val minutes = preferences.warningMinutes.value.lastOrNull {
            it < cap && remaining <= it * 60_000L
        } ?: return
        val token = token() ?: return
        val day = LocalDate.now().toEpochDay()
        connection?.launch {
            val name = current.names[budget] ?: withContext(Dispatchers.IO) { appLabel(token.target) }
            if (!current(token) || session.phase != Phase.Tracking || minutes !in preferences.warningMinutes.value) {
                return@launch
            }
            withContext(Dispatchers.IO) {
                historyLock.withLock { warn(budget, name, minutes, day) }
            }
        }
    }

    private fun warn(target: String, label: String, minutes: Int, day: Long) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val key = "warning:$target:$minutes"
        if (day != LocalDate.now().toEpochDay() || history.getLong(key, -1) == day ||
            !manager.areNotificationsEnabled()) return
        val channel = "budget_warnings"
        manager.createNotificationChannel(NotificationChannel(channel, "Time remaining",
            NotificationManager.IMPORTANCE_DEFAULT))
        val notice = NotificationCompat.Builder(this, channel).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(label).setContentText("$minutes min left today").setAutoCancel(true).build()
        try {
            manager.notify(target, minutes, notice)
            history.edit().putLong(key, day).apply()
        } catch (_: SecurityException) {
            Log.w(TAG, "Warning permission denied")
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        disconnect()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        connection = scope
        session = BlockSession(++connections)
        usage = BlockingUsage()
        registerObservers()
        scope.launch { rules.state.collect { if (settings != null) applyRules(it) } }
        scope.launch { bank.state.collect { if (bankReady) accept(refresh = true) } }
        scope.launch { preferences.warningMinutes.collect { if (settings != null) accept(refresh = true) } }
        scope.launch { preferences.colors.collect { if (settings != null) accept(refresh = true) } }
        loadRoles()
        scope.launch { awaitBank() }
        scheduleRefresh(0L)
    }

    private suspend fun awaitBank() {
        try {
            withContext(Dispatchers.IO) { bank.projectedWhenReady() }
            bankReady = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            bankFailed = true
            Log.w(TAG, "Relax balance unavailable")
        }
        if (settings != null) accept(refresh = true)
    }

    private fun scheduleRefresh(wait: Long) {
        ruleWake?.cancel()
        ruleWake = connection?.launch {
            if (wait > 0) delay(wait)
            try {
                rules.refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Log.e(TAG, "Cannot refresh blocking rules")
                rulesReady = false
                updateStatus()
                scheduleRefresh(RETRY_MS)
                return@launch
            }
            rulesReady = true
            applyRules(rules.state.value)
        }
    }

    private fun applyRules(next: RuleSettings) {
        val changed = settings != next
        settings = next
        if (changed) {
            invalidateUsage()
            blockedTargets.clear()
        }
        updateStatus()
        accept(refresh = true)
        val due = next.ledger.pending.values.map { it.dueMs } + listOfNotNull(next.focus?.untilMs)
        ruleWake?.cancel()
        if (!rulesReady) scheduleRefresh(RETRY_MS)
        else due.minOrNull()?.let { scheduleRefresh((it - System.currentTimeMillis()).coerceAtLeast(1L)) }
    }

    private fun updateStatus() {
        val ready = connection != null && roles != null && rulesReady && !rejected
        if (connected.value == ready) return
        connected.value = ready
        if (!ready) {
            stopService(Intent(this, BlockingForegroundService::class.java))
            return
        }
        try {
            BlockingForegroundService.start(applicationContext)
        } catch (_: IllegalStateException) {
            Log.w(TAG, "Foreground service start rejected")
        } catch (_: SecurityException) {
            Log.w(TAG, "Foreground service start denied")
        }
    }

    private val accessObserver = AppOpsManager.OnOpChangedListener { _, _ ->
        connection?.launch {
            invalidateUsage()
            accept(refresh = true)
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (connection == null) return
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> suspendTracking()
                Intent.ACTION_CLOSE_SYSTEM_DIALOGS -> {
                    val reason = intent.getStringExtra("android.intent.extra.REASON")
                    if (session.phase == Phase.Held && model?.leaving != true &&
                        SystemClock.uptimeMillis() - heldAt > 800L &&
                        (reason == "homekey" || reason == "recentapps")) {
                        requestExit(BlockExit.Home)
                    }
                }
                Intent.ACTION_USER_PRESENT, Intent.ACTION_SCREEN_ON -> {
                    invalidateUsage()
                    accept(refresh = true)
                    loadRoles()
                }
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_DATE_CHANGED -> {
                    invalidateUsage()
                    accept(refresh = true)
                    scheduleRefresh(0L)
                }
                else -> loadRoles()
            }
        }
    }

    private fun registerObservers() {
        ContextCompat.registerReceiver(this, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_INPUT_METHOD_CHANGED)
            addAction(TelecomManager.ACTION_DEFAULT_DIALER_CHANGED)
            addAction("android.intent.action.ACTION_PREFERRED_ACTIVITY_CHANGED")
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(this, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        ops.startWatchingMode(AppOpsManager.OPSTR_GET_USAGE_STATS, packageName, accessObserver)
    }

    private fun suspendTracking() {
        pendingWindows?.cancel()
        owners.clear()
        retryFrame?.cancel()
        session = session.reduce(Signal.Lock)
        resetTarget()
        invalidateUsage()
        hide()
    }

    override fun onInterrupt() {
        if (connection == null) return
        suspendTracking()
        retryInspection()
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
        val scope = connection ?: return
        connection = null
        scope.cancel()
        suspendTracking()
        session = session.reduce(Signal.Disconnect)
        settings = null
        roles = null
        rulesReady = false
        bankReady = false
        bankFailed = false
        rejected = false
        blockedTargets.clear()
        recovery.select(null)
        updateStatus()
        unregisterReceiver(receiver)
        ops.stopWatchingMode(accessObserver)
    }

    companion object {
        val connected = MutableStateFlow(false)
        private const val TAG = "ScaevoBlocking"
        private const val SAFETY_MS = 1_000L
        private const val RETRY_MS = 10_000L
        private val scanLock = Mutex()
        private val historyLock = Mutex()
        private var connections = 0L
        private var countedTarget: String? = null
        val systemPackages = setOf("android", "com.android.systemui", "com.android.settings",
            "com.android.phone", "com.android.server.telecom", "com.android.emergency",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.samsung.android.dialer", "com.android.dialer", "com.google.android.dialer",
            "com.android.incallui", "com.samsung.android.incallui", "com.samsung.android.app.telephonyui",
            "com.android.packageinstaller", "com.google.android.packageinstaller",
            "com.sec.android.app.launcher", "com.android.launcher3", "com.google.android.apps.nexuslauncher")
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
