package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.text.format.DateFormat
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.scaevo.MainActivity
import com.scaevo.R
import com.scaevo.data.repository.UsageDay
import com.scaevo.data.settings.Appearance
import com.scaevo.ui.report.ReportDay
import com.scaevo.ui.theme.oceanScheme
import com.scaevo.ui.utils.formatDuration
import com.scaevo.worker.WidgetRefreshWorker
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.TimeZone

fun widgetHistory(today: LocalDate, reports: List<ReportDay>, live: UsageDay?): List<WidgetHistoryDay> {
    val history = reports.filter { it.date < today }.map { day ->
        WidgetHistoryDay(day.date, day.total.takeIf { day.unlocks != null },
            day.apps.associate { it.packageName to it.totalForegroundMs }, day.bins)
    }
    val current = live?.takeIf { it.date == today } ?: return history
    return history + WidgetHistoryDay(today, current.apps.sumOf { it.totalForegroundMs },
        current.apps.associate { it.packageName to it.totalForegroundMs }, current.snapshot.byPackage)
}

internal fun historyLaunch(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 0, Intent(context, MainActivity::class.java).setAction("com.scaevo.widget.OPEN_REPORTS")
        .putExtra("shortcut", "reports")
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
)

internal fun historyStamp(context: Context, at: Instant, zone: ZoneId): String {
    val formatter = DateFormat.getTimeFormat(context).apply { timeZone = TimeZone.getTimeZone(zone) }
    return context.getString(R.string.history_widget_as_of, formatter.format(Date.from(at)))
}

class WeeklyWidgetReceiver : AppWidgetProvider() {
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
        private const val ACTION_REFRESH = "com.scaevo.widget.REFRESH_WEEKLY"
        fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, WeeklyWidgetReceiver::class.java))

        fun update(context: Context, ids: IntArray, today: LocalDate, days: List<WidgetHistoryDay>,
                   dark: Boolean, appearance: Appearance, asOf: Instant, zone: ZoneId) {
            val manager = AppWidgetManager.getInstance(context)
            val week = widgetWeek(today, days)
            val scheme = oceanScheme(appearance.palette, dark)
            val ink = scheme.onBackground.toArgb()
            val muted = scheme.onSurfaceVariant.toArgb()
            val primary = scheme.primary.toArgb()
            val accent = if (ColorUtils.calculateContrast(primary, scheme.background.toArgb()) >= 3.0) primary else ink
            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.weekly_widget)
                views.setInt(R.id.weekly_widget_root, "setBackgroundColor", scheme.background.toArgb())
                views.setTextColor(R.id.weekly_widget_title, muted)
                views.setTextColor(R.id.weekly_widget_total, ink)
                views.setTextColor(R.id.weekly_widget_stamp, muted)
                views.setTextColor(R.id.weekly_widget_refresh, ink)
                views.setOnClickPendingIntent(R.id.weekly_widget_refresh, PendingIntent.getBroadcast(
                    context, id, Intent(context, WeeklyWidgetReceiver::class.java)
                        .setAction(ACTION_REFRESH).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                val total = week.totalMs?.let { formatDuration(it) }
                views.setTextViewText(R.id.weekly_widget_total, when {
                    total == null -> context.getString(R.string.history_widget_unavailable)
                    week.partial -> context.getString(R.string.history_widget_partial, total)
                    else -> context.getString(R.string.history_widget_total, total)
                })
                views.setTextViewText(R.id.weekly_widget_stamp, historyStamp(context, asOf, zone))
                views.setOnClickPendingIntent(R.id.weekly_widget_root, historyLaunch(context))
                views.removeAllViews(R.id.weekly_widget_days)
                val peak = week.days.mapNotNull { it.totalMs }.maxOrNull() ?: 0L
                week.days.forEach { day -> views.addView(R.id.weekly_widget_days,
                    dayView(context, day, today, peak, ink, if (day.date == today) ink else accent)) }
                manager.updateAppWidget(id, views)
            }
        }

        private fun dayView(context: Context, day: WidgetHistoryDay, today: LocalDate,
                            peak: Long, ink: Int, accent: Int): RemoteViews {
            val item = RemoteViews(context.packageName, R.layout.weekly_widget_day)
            val date = day.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
            val value = day.totalMs?.let { formatDuration(it) } ?: context.getString(R.string.history_widget_missing)
            val description = context.getString(
                if (day.date == today) R.string.history_widget_day_today else R.string.history_widget_day, date, value)
            val label = day.date.format(DateTimeFormatter.ofPattern("EEEEE"))
            item.setTextViewText(R.id.weekly_day_label,
                label + (if (day.date == today) "*" else "") + (if (day.totalMs == null) "?" else ""))
            item.setTextColor(R.id.weekly_day_label, ink)
            item.setContentDescription(R.id.weekly_day_root, description)
            item.setImageViewBitmap(R.id.weekly_day_bar, bar(day.totalMs, peak, accent))
            return item
        }

        private fun bar(value: Long?, peak: Long, color: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(24, 64, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            if (value == null) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f
                canvas.drawRect(5f, 48f, 19f, 62f, paint)
            } else {
                val height = if (peak == 0L) 2f else (value.toFloat() / peak * 60f).coerceAtLeast(2f)
                canvas.drawRect(5f, 64f - height, 19f, 64f, paint)
            }
            return bitmap
        }
    }
}
