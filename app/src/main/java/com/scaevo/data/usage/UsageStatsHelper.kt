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

private const val LEGACY_BLOCKED_ACTIVITY = "com.scaevo.blocking.BlockedActivity"

class UsageStatsHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val packages = context.packageManager

    data class AppForegroundDuration(val packageName: String, val totalForegroundMs: Long)

    fun snapshot(
        startMs: Long,
        endMs: Long,
        includeHomeScreen: Boolean = false,
        excluded: Set<String> = emptySet(),
        zone: ZoneId = ZoneId.systemDefault()
    ): UsageSnapshot? {
        if (!hasUsagePermission() || endMs < startMs) return null
        val timeline = UsageTimeline(startMs, endMs, zone)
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

    fun queryForegroundDurationsForRange(
        startMs: Long, endMs: Long, includeHomeScreen: Boolean = false
    ): List<AppForegroundDuration> =
        snapshot(startMs, endMs, includeHomeScreen)?.byPackage.orEmpty()
            .map { (pkg, hours) -> AppForegroundDuration(pkg, hours.sum()) }

    fun queryLaunchCounts(startMs: Long, endMs: Long, includeHomeScreen: Boolean = false) =
        snapshot(startMs, endMs, includeHomeScreen)?.openings.orEmpty()

    fun queryHourlyBreakdown(startMs: Long, endMs: Long, includeHomeScreen: Boolean = false) =
        snapshot(startMs, endMs, includeHomeScreen)?.hourly() ?: LongArray(24)

    fun queryUnlockCount(startMs: Long, endMs: Long) =
        snapshot(startMs, endMs)?.unlocks ?: 0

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

    fun isHomePackage(packageName: String?): Boolean =
        packageName != null && packageName == currentHome()
}
