package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.scaevo.MainActivity
import com.scaevo.R
import com.scaevo.data.repository.UsageDay
import com.scaevo.data.settings.Appearance
import com.scaevo.ui.theme.oceanScheme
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

        fun update(context: Context, ids: IntArray, day: UsageDay?, dark: Boolean, appearance: Appearance) {
            val manager = AppWidgetManager.getInstance(context)
            val scheme = oceanScheme(appearance.palette, dark)
            val ink = scheme.onBackground.toArgb()
            val accent = scheme.primary.toArgb()
            val background = scheme.background.toArgb()
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            fun launch(code: Int, route: String) = PendingIntent.getActivity(context, code,
                Intent(context, MainActivity::class.java).putExtra("shortcut", route)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
            val refresh = PendingIntent.getBroadcast(context, 3,
                Intent(context, UsageWidgetReceiver::class.java).setAction(REFRESH), flags)
            val apps = day?.apps.orEmpty()
            val total = apps.sumOf { it.totalForegroundMs }
            val time = day?.let { Instant.ofEpochMilli(it.asOfMs).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("d MMM · HH:mm")) }
            ids.forEach { id ->
                val options = manager.getAppWidgetOptions(id)
                val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 200)
                val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val actions = height >= 120 && width >= 170
                val available = height - if (actions) 120 else 72
                val rows = (available / (34 * context.resources.configuration.fontScale)).toInt().coerceIn(0, 3)
                val views = RemoteViews(context.packageName, R.layout.usage_widget).apply {
                    setInt(R.id.widget_root, "setBackgroundColor", background)
                    setTextViewText(R.id.widget_time, time ?: "Scaevo")
                    setTextViewText(R.id.widget_total, if (day == null) "Check access" else formatDuration(total))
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
                        val row = RemoteViews(context.packageName, R.layout.usage_widget_row)
                        row.setTextViewText(R.id.widget_label, app.appLabel)
                        row.setTextViewText(R.id.widget_duration, formatDuration(app.totalForegroundMs))
                        row.setTextColor(R.id.widget_label, ink)
                        row.setTextColor(R.id.widget_duration, ink)
                        row.setProgressBar(R.id.widget_share, 1000, (app.totalForegroundMs * 1000 / total.coerceAtLeast(1)).toInt(), false)
                        addView(R.id.widget_apps, row)
                    }
                }
                manager.updateAppWidget(id, views)
            }
        }
    }
}
