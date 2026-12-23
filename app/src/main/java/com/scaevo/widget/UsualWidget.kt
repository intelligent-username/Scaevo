package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.scaevo.R
import com.scaevo.data.settings.Appearance
import com.scaevo.ui.theme.oceanScheme
import com.scaevo.worker.WidgetRefreshWorker
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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
            val ink = scheme.onBackground.toArgb()
            val muted = scheme.onSurfaceVariant.toArgb()
            val primary = scheme.primary.toArgb()
            val accent = if (ColorUtils.calculateContrast(primary, scheme.background.toArgb()) >= 3.0) primary else ink
            ids.forEach { id ->
                val options = manager.getAppWidgetOptions(id)
                val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
                val views = RemoteViews(context.packageName, R.layout.usual_widget)
                views.setInt(R.id.usual_widget_surface, "setColorFilter", scheme.background.toArgb())
                views.setTextColor(R.id.usual_widget_title, muted)
                listOf(R.id.usual_widget_today_columns, R.id.usual_widget_normally_columns,
                    R.id.usual_widget_today_rows, R.id.usual_widget_normally_rows).forEach {
                    views.setTextColor(it, ink)
                }
                views.setTextColor(R.id.usual_widget_compare, accent)
                views.setTextColor(R.id.usual_widget_message, ink)
                views.setTextColor(R.id.usual_widget_stamp, muted)
                views.setTextColor(R.id.usual_widget_refresh, ink)
                views.setOnClickPendingIntent(R.id.usual_widget_root, historyLaunch(context))
                views.setOnClickPendingIntent(R.id.usual_widget_refresh, PendingIntent.getBroadcast(
                    context, id, Intent(context, UsualWidgetReceiver::class.java)
                        .setAction(ACTION_REFRESH).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                views.setTextViewText(R.id.usual_widget_stamp, historyStamp(context, asOf, zone))
                views.setViewVisibility(R.id.usual_widget_stamp,
                    if (height >= 140 && width >= 180) View.VISIBLE else View.GONE)
                render(context, views, comparison, width, height)
                manager.updateAppWidget(id, views)
            }
        }

        private fun render(context: Context, views: RemoteViews, result: WidgetComparison, width: Int, height: Int) {
            if (result !is WidgetComparison.Ready) {
                val message = when (result) {
                    WidgetComparison.Waiting -> R.string.usual_widget_waiting
                    WidgetComparison.Insufficient -> R.string.usual_widget_insufficient
                    else -> R.string.history_widget_unavailable
                }
                views.setViewVisibility(R.id.usual_widget_facts, View.GONE)
                views.setViewVisibility(R.id.usual_widget_message, View.VISIBLE)
                views.setTextViewText(R.id.usual_widget_message, context.getString(message))
                return
            }
            views.setViewVisibility(R.id.usual_widget_facts, View.VISIBLE)
            views.setViewVisibility(R.id.usual_widget_message, View.GONE)

            val columns = (width >= 200 && width >= height * 1.15f) || (height < 90 && width >= 180)
            views.setViewVisibility(R.id.usual_widget_columns, if (columns) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.usual_widget_rows, if (columns) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.usual_widget_compare, if (height < 90) View.GONE else View.VISIBLE)

            val todayMinutes = ((result.todayMs + 30_000L) / 60_000L).toInt().coerceAtLeast(0)
            val normalMinutes = ((result.averageMs + 30_000L) / 60_000L).toInt().coerceAtLeast(0)
            val todayText = context.resources.getQuantityString(
                R.plurals.usual_widget_today, todayMinutes, todayMinutes)
            val normalText = context.resources.getQuantityString(
                R.plurals.usual_widget_normally, normalMinutes, normalMinutes)
            val diff = ((abs(result.todayMs - result.averageMs) + 30_000L) / 60_000L).toInt()
            val compare = when {
                diff == 0 -> context.getString(R.string.usual_widget_same)
                result.todayMs > result.averageMs -> context.resources.getQuantityString(
                    R.plurals.usual_widget_more, diff, diff)
                else -> context.resources.getQuantityString(
                    R.plurals.usual_widget_less, diff, diff)
            }
            listOf(R.id.usual_widget_today_columns, R.id.usual_widget_today_rows).forEach {
                views.setTextViewText(it, todayText)
            }
            listOf(R.id.usual_widget_normally_columns, R.id.usual_widget_normally_rows).forEach {
                views.setTextViewText(it, normalText)
            }
            views.setTextViewText(R.id.usual_widget_compare, compare)

            val factSize = if (columns) {
                (((width - 32) / 2f) / 9.2f).coerceIn(11f, 20f)
            } else {
                ((width - 32) / 9.2f).coerceIn(12f, 22f)
            }
            listOf(R.id.usual_widget_today_columns, R.id.usual_widget_normally_columns,
                R.id.usual_widget_today_rows, R.id.usual_widget_normally_rows).forEach {
                views.setTextViewTextSize(it, TypedValue.COMPLEX_UNIT_SP, factSize)
            }
            val compareSize = (width / 19f).coerceIn(10f, 14f)
            views.setTextViewTextSize(R.id.usual_widget_compare, TypedValue.COMPLEX_UNIT_SP, compareSize)
        }
    }
}
