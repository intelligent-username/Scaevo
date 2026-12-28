package com.scaevo.data.usage

import android.app.AppOpsManager
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

private const val LEGACY_BLOCKED_ACTIVITY = "com.scaevo.blocking.BlockedActivity"
private const val RETENTION_MS = 10 * 86_400_000L

@Singleton
class UsageStatsHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val packages = context.packageManager
    private val coverPrefs = context.getSharedPreferences("usage_covers", Context.MODE_PRIVATE)
    private val checkpoint = context.getSharedPreferences("usage_cover_checkpoint", Context.MODE_PRIVATE)
    @Volatile private var coverage = Coverage(buildList {
        coverPrefs.getStringSet("intervals", null).orEmpty().mapNotNullTo(this, CoveredTime::decode)
        checkpoint.getString("last", null)?.let(CoveredTime::decode)?.let { add(it) }
    }).since(System.currentTimeMillis() - RETENTION_MS)
    private val writes = Channel<Coverage>(Channel.CONFLATED)
    private var activeCover: CoveredTime? = null
    private var lastPrune = System.currentTimeMillis()

    init {
        // Each immutable index includes all previous closes. A slow disk only needs the newest one.
        CoroutineScope(Dispatchers.IO).launch {
            for (index in writes) coverPrefs.edit().putStringSet("intervals", index.records()).apply()
        }
    }

    @Synchronized
    internal fun startCover(pkg: String) {
        if (activeCover?.pkg == pkg) return
        finishCover()
        val now = System.currentTimeMillis()
        val cover = CoveredTime(pkg, now, now)
        activeCover = cover
        coverage = coverage.during(cover)
    }

    /** Only persist finite intervals: process death must not exempt future foreground use. */
    @Synchronized
    internal fun checkpointCover() {
        val active = activeCover ?: return
        val now = System.currentTimeMillis()
        if (now - active.end < 30_000L) return
        val interval = active.copy(end = now)
        activeCover = interval
        checkpoint.edit().putString("last", interval.encode()).apply()
    }

    @Synchronized
    internal fun finishCover() {
        if (activeCover == null) return
        val now = System.currentTimeMillis()
        activeCover = null
        var closed = coverage.finish(now)
        if (now - lastPrune >= 86_400_000L) {
            closed = closed.since(now - RETENTION_MS)
            lastPrune = now
        }
        coverage = closed
        writes.trySend(closed)
    }

    internal fun coveredMs(pkg: String, start: Long, end: Long): Long =
        coverage.overlap(pkg, start, end)

    fun snapshot(
        startMs: Long,
        endMs: Long,
        includeHomeScreen: Boolean = false,
        excluded: Set<String> = emptySet(),
        zone: ZoneId = ZoneId.systemDefault()
    ): UsageSnapshot? {
        if (!hasUsagePermission() || endMs < startMs) return null
        val timeline = UsageTimeline(startMs, endMs, zone, coverage)
        val ignored = excluded + setOf("android", "com.android.systemui") +
            listOfNotNull(if (includeHomeScreen) null else currentHome())
        val events = usage.queryEvents(startMs - 86_400_000L, endMs) ?: return null
        val event = Event()
        while (events.getNextEvent(event)) {
            val time = event.timeStamp
            timeline.observe(time)
            when (event.eventType) {
                Event.ACTIVITY_RESUMED -> timeline.resume(
                    time, event.packageName?.takeUnless {
                        it.isBlank() || it in ignored ||
                            (it == context.packageName && event.className == LEGACY_BLOCKED_ACTIVITY)
                    }, event.className
                )
                Event.ACTIVITY_PAUSED, Event.ACTIVITY_STOPPED ->
                    timeline.pause(time, event.packageName, event.className)
                Event.KEYGUARD_SHOWN -> timeline.keyguard(time, true)
                Event.KEYGUARD_HIDDEN -> timeline.keyguard(time, false)
                Event.SCREEN_NON_INTERACTIVE -> timeline.screen(time, false)
                Event.SCREEN_INTERACTIVE -> timeline.screen(time, true)
                Event.DEVICE_SHUTDOWN -> timeline.reboot(time, false)
                Event.DEVICE_STARTUP -> timeline.reboot(time, true)
            }
        }
        return timeline.finish().takeIf { hasUsagePermission() }
    }

    @Suppress("DEPRECATION")
    fun hasUsagePermission(): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val op = AppOpsManager.OPSTR_GET_USAGE_STATS
        val uid = android.os.Process.myUid()
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(op, uid, context.packageName)
        } else ops.checkOpNoThrow(op, uid, context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun getAppLabel(packageName: String): String = try {
        packages.getApplicationLabel(packages.getApplicationInfo(packageName, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    }

    data class InstalledApp(val pkg: String, val label: String, val category: Int)

    fun getInstalledUserApps(): List<InstalledApp> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val home = currentHome()
        return packages.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != home }
            .distinctBy { it.activityInfo.packageName }
            .map { result ->
                val info = result.activityInfo
                InstalledApp(info.packageName, info.loadLabel(packages).toString(), info.applicationInfo.category)
            }
            .sortedBy { it.label.lowercase() }
    }

    private fun currentHome(): String? = packages.resolveActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
        PackageManager.MATCH_DEFAULT_ONLY
    )?.activityInfo?.packageName

}
