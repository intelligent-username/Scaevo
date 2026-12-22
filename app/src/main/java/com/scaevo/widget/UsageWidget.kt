package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.scaevo.MainActivity
import com.scaevo.R
import com.scaevo.data.repository.UsageDay
import com.scaevo.data.settings.Appearance
import com.scaevo.ui.theme.oceanScheme
import com.scaevo.ui.theme.seriesColors
import androidx.compose.ui.graphics.toArgb
import com.scaevo.ui.utils.formatDuration
import com.scaevo.worker.WidgetRefreshWorker
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class UsageWidgetReceiver : AppWidgetProvider() {
    override fun onEnabled(context: Context) = WidgetRefreshWorker.schedule(context)
    override fun onDisabled(context: Context) = WidgetRefreshWorker.cancel(context)
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        WidgetRefreshWorker.refresh(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        WidgetRefreshWorker.refresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == REFRESH) WidgetRefreshWorker.refresh(context)
        else super.onReceive(context, intent)
    }

    companion object {
        private const val REFRESH = "com.scaevo.widget.REFRESH"
        fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, UsageWidgetReceiver::class.java))

        fun update(context: Context, ids: IntArray, day: UsageDay?, dark: Boolean, appearance: Appearance,
                   categories: Map<String, String> = emptyMap()) {
            val manager = AppWidgetManager.getInstance(context)
            val scheme = oceanScheme(appearance.palette, dark)
            val ink = scheme.onBackground.toArgb()
            val accent = scheme.primary.toArgb()
            val background = scheme.background.toArgb()
            val track = scheme.surfaceVariant.toArgb()
            val muted = scheme.onSurfaceVariant.toArgb()
            val series = seriesColors(appearance.palette, dark)
            fun barColor(pkg: String): Int {
                val group = categories[pkg]
                val index = when (group) {
                    "@autoSocial" -> 0
                    "@autoProductivity", "@autoWork" -> 1
                    "@autoVideo", "@autoEntertainment" -> 2
                    "@autoWeb", "@autoGames" -> 3
                    "@autoFinance" -> 4
                    null -> -1
                    else -> (group.hashCode() and Int.MAX_VALUE) % series.size
                }
                return if (index < 0) muted else series[index % series.size].toArgb()
            }
            val scale = context.resources.configuration.fontScale.coerceIn(1f, 2f)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            fun launch(code: Int, route: String) = PendingIntent.getActivity(context, code,
                Intent(context, MainActivity::class.java).putExtra("shortcut", route)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
            val refresh = PendingIntent.getBroadcast(context, 3,
                Intent(context, UsageWidgetReceiver::class.java).setAction(REFRESH), flags)
            val apps = day?.apps.orEmpty().filter { it.totalForegroundMs > 0 }
            val total = day?.apps.orEmpty().sumOf { it.totalForegroundMs }
            val stamp = day?.let { Instant.ofEpochMilli(it.asOfMs).atZone(ZoneId.systemDefault()) }
            val fullTime = stamp?.format(DateTimeFormatter.ofPattern("d MMM · HH:mm"))
            val shortTime = stamp?.format(DateTimeFormatter.ofPattern("HH:mm"))
            ids.forEach { id ->
                val options = manager.getAppWidgetOptions(id)
                val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 200)
                val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val actions = height >= 120 && width >= 170
                val header = 48
                val actionBar = if (actions) 48 else 0
                val pitch = (16 * scale).toInt() + 26
                val available = height - header - actionBar
                val rows = (available / pitch).coerceIn(0, 6)
                val extra = if (rows > 0) (available - rows * pitch).coerceAtLeast(0) / rows else 0
                val rowTop = ((8 + extra) * context.resources.displayMetrics.density).toInt()
                val views = RemoteViews(context.packageName, R.layout.usage_widget).apply {
                    setInt(R.id.widget_root, "setBackgroundColor", background)
                    setTextViewText(R.id.widget_time, (if (width < 210) shortTime else fullTime)
                        ?: context.getString(R.string.app_name))
                    setTextViewText(R.id.widget_total,
                        if (day == null) context.getString(R.string.widget_check_access) else formatDuration(total))
                    setTextColor(R.id.widget_total, ink)
                    setTextColor(R.id.widget_time, ink)
                    setTextColor(R.id.widget_refresh, accent)
                    setTextColor(R.id.widget_focus, accent)
                    setTextColor(R.id.widget_budgets, accent)
                    setOnClickPendingIntent(R.id.widget_root, launch(0, "dashboard"))
                    setOnClickPendingIntent(R.id.widget_refresh, refresh)
                    setOnClickPendingIntent(R.id.widget_focus, launch(1, "focus"))
                    setOnClickPendingIntent(R.id.widget_budgets, launch(2, "budgets"))
                    setViewVisibility(R.id.widget_actions, if (actions) View.VISIBLE else View.GONE)
                    removeAllViews(R.id.widget_apps)
                    apps.take(rows).forEach { app ->
                        val item = RemoteViews(context.packageName, R.layout.usage_widget_row)
                        item.setViewPadding(R.id.widget_row_root, 0, rowTop, 0, 0)
                        item.setTextViewText(R.id.widget_label, app.appLabel)
                        item.setTextViewText(R.id.widget_duration, formatDuration(app.totalForegroundMs))
                        item.setTextColor(R.id.widget_label, ink)
                        item.setTextColor(R.id.widget_duration, ink)
                        item.setTextColor(R.id.widget_share_text, muted)
                        if (width >= 200) {
                            item.setViewVisibility(R.id.widget_share_text, View.VISIBLE)
                            item.setTextViewText(R.id.widget_share_text,
                                "${Math.round(app.totalForegroundMs * 100.0 / total.coerceAtLeast(1))}%")
                        } else {
                            item.setViewVisibility(R.id.widget_share_text, View.GONE)
                        }
                        item.setProgressBar(R.id.widget_share, 1000, (app.totalForegroundMs * 1000 / total.coerceAtLeast(1)).toInt(), false)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            item.setColorStateList(R.id.widget_share, "setProgressTintList",
                                ColorStateList.valueOf(barColor(app.packageName)))
                            item.setColorStateList(R.id.widget_share, "setProgressBackgroundTintList", ColorStateList.valueOf(track))
                        }
                        addView(R.id.widget_apps, item)
                    }
                }
                manager.updateAppWidget(id, views)
            }
        }
    }
}
