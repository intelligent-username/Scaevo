package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.scaevo.R
import com.scaevo.data.settings.Appearance
import com.scaevo.ui.theme.oceanScheme
import com.scaevo.ui.utils.formatDuration
import com.scaevo.worker.WidgetRefreshWorker
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.TimeZone
import kotlin.math.abs

class UsualWidgetReceiver : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) WidgetRefreshWorker.refresh(context)
    }
    override fun onEnabled(context: Context) = WidgetRefreshWorker.schedule(context)
    override fun onDisabled(context: Context) = WidgetRefreshWorker.cancel(context)
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        WidgetRefreshWorker.refresh(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        WidgetRefreshWorker.refresh(context)

    companion object {
        private const val ACTION_REFRESH = "com.scaevo.widget.REFRESH_USUAL"
        fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, UsualWidgetReceiver::class.java))

        fun update(context: Context, ids: IntArray, today: LocalDate, cutoff: Int,
                   days: List<WidgetHistoryDay>, dark: Boolean, appearance: Appearance,
                   asOf: Instant, zone: ZoneId) {
            val manager = AppWidgetManager.getInstance(context)
            val comparison = widgetComparison(today, cutoff, days, zone)
            val scheme = oceanScheme(appearance.palette, dark)
            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.usual_widget)
                views.setInt(R.id.usual_widget_surface, "setColorFilter", scheme.background.toArgb())
                views.setTextColor(R.id.usual_widget_title, scheme.onSurfaceVariant.toArgb())
                views.setTextColor(R.id.usual_widget_result, scheme.onBackground.toArgb())
                views.setTextColor(R.id.usual_widget_details, scheme.onBackground.toArgb())
                views.setTextColor(R.id.usual_widget_sample, scheme.onSurfaceVariant.toArgb())
                views.setTextColor(R.id.usual_widget_stamp, scheme.onSurfaceVariant.toArgb())
                views.setTextColor(R.id.usual_widget_refresh, scheme.onBackground.toArgb())
                views.setOnClickPendingIntent(R.id.usual_widget_root, historyLaunch(context))
                views.setOnClickPendingIntent(R.id.usual_widget_refresh, PendingIntent.getBroadcast(
                    context, id, Intent(context, UsualWidgetReceiver::class.java)
                        .setAction(ACTION_REFRESH).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                views.setTextViewText(R.id.usual_widget_stamp, historyStamp(context, asOf, zone))
                render(context, views, comparison, today, zone)
                val height = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 100)
                views.setViewVisibility(R.id.usual_widget_sample, if (height < 180) View.GONE else View.VISIBLE)
                views.setViewVisibility(R.id.usual_widget_details, if (height < 150) View.GONE else View.VISIBLE)
                manager.updateAppWidget(id, views)
            }
        }

        private fun render(context: Context, views: RemoteViews, result: WidgetComparison, date: LocalDate, zone: ZoneId) {
            if (result !is WidgetComparison.Ready) {
                val message = when (result) {
                    WidgetComparison.Waiting -> R.string.usual_widget_waiting
                    WidgetComparison.Insufficient -> R.string.usual_widget_insufficient
                    else -> R.string.history_widget_unavailable
                }
                views.setTextViewText(R.id.usual_widget_result, context.getString(message))
                views.setTextViewText(R.id.usual_widget_details, "")
                views.setTextViewText(R.id.usual_widget_sample, "")
                return
            }
            val minutes = (abs(result.todayMs - result.averageMs) + 30_000L) / 60_000L
            val text = when {
                minutes == 0L -> context.getString(R.string.usual_widget_same)
                result.todayMs > result.averageMs -> context.getString(R.string.usual_widget_more, minutes)
                else -> context.getString(R.string.usual_widget_less, minutes)
            }
            val formatter = DateFormat.getTimeFormat(context).apply { timeZone = TimeZone.getTimeZone(zone) }
            val cutoff = formatter.format(Date.from(date.atTime(result.cutoff, 0).atZone(zone).toInstant()))
            views.setTextViewText(R.id.usual_widget_result, text)
            views.setTextViewText(R.id.usual_widget_details, context.getString(R.string.usual_widget_details,
                formatDuration(result.todayMs), formatDuration(result.averageMs)))
            views.setTextViewText(R.id.usual_widget_sample, context.resources.getQuantityString(
                R.plurals.usual_widget_sample, result.samples, cutoff, result.samples))
        }
    }
}
