package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.os.Bundle
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.View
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
                val options = manager.getAppWidgetOptions(id)
                val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 140)
                val views = RemoteViews(context.packageName, R.layout.weekly_widget)
                views.setInt(R.id.weekly_widget_shape, "setColorFilter", scheme.background.toArgb())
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
                val showTotal = height >= 96
                val showStamp = height >= 140 && width >= 180
                views.setViewVisibility(R.id.weekly_widget_total, if (showTotal) View.VISIBLE else View.GONE)
                views.setViewVisibility(R.id.weekly_widget_stamp, if (showStamp) View.VISIBLE else View.GONE)
                views.setTextViewTextSize(R.id.weekly_widget_total, TypedValue.COMPLEX_UNIT_SP,
                    if (width < 200) 16f else 18f)
                views.setOnClickPendingIntent(R.id.weekly_widget_root, historyLaunch(context))

                val chartHeight = (height - 16 - 36 - (if (showTotal) 22 else 0) -
                    (if (showStamp) 16 else 0)).coerceAtLeast(12)
                views.setImageViewBitmap(R.id.weekly_widget_chart,
                    chartBitmap(week, today, width, chartHeight, accent, ink))
                views.setContentDescription(R.id.weekly_widget_chart, week.days.joinToString("; ") { day ->
                    val date = day.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
                    val value = day.totalMs?.let { formatDuration(it) }
                        ?: context.getString(R.string.history_widget_missing)
                    context.getString(
                        if (day.date == today) R.string.history_widget_day_today else R.string.history_widget_day,
                        date, value)
                })
                manager.updateAppWidget(id, views)
            }
        }

        private fun chartBitmap(week: WidgetWeek, today: LocalDate, widthDp: Int, heightDp: Int,
                                accent: Int, ink: Int): Bitmap {
            val showLabels = heightDp >= 28
            val chartWidthDp = (widthDp - 24).coerceAtLeast(120)
            val scale = (900f / chartWidthDp).coerceIn(1.5f, 3f)
            val widthPx = (chartWidthDp * scale).toInt().coerceAtLeast(220)
            val heightPx = (heightDp * scale).toInt().coerceAtLeast(24)
            val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val labelBand = if (showLabels) 13f * scale else 0f
            val baseline = heightPx - labelBand
            val top = 4f * scale
            val plotH = (baseline - top).coerceAtLeast(6f)
            val slot = widthPx / 7f
            val barW = minOf(slot * 0.42f, 26f * scale).coerceAtLeast(2f)
            val radius = barW / 2f
            val peak = week.days.mapNotNull { it.totalMs }.maxOrNull()?.coerceAtLeast(1L) ?: 1L

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f * scale
            paint.color = ink
            paint.alpha = 70
            canvas.drawLine(0f, baseline, widthPx.toFloat(), baseline, paint)

            week.days.forEachIndexed { index, day ->
                val cx = slot * (index + 0.5f)
                val left = cx - barW / 2f
                val right = cx + barW / 2f
                paint.pathEffect = null
                if (day.totalMs == null) {
                    val placeholderH = (plotH * 0.16f).coerceAtLeast(4f * scale)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 1.4f * scale
                    paint.color = ink
                    paint.alpha = 110
                    paint.pathEffect = DashPathEffect(floatArrayOf(2.5f * scale, 2.5f * scale), 0f)
                    canvas.drawRoundRect(left, baseline - placeholderH, right, baseline, radius, radius, paint)
                } else {
                    val barH = (day.totalMs.toFloat() / peak * plotH).coerceAtLeast(3f * scale)
                    paint.style = Paint.Style.FILL
                    paint.color = if (day.date == today) ink else accent
                    paint.alpha = 255
                    canvas.save()
                    canvas.clipRect(0f, 0f, widthPx.toFloat(), baseline)
                    canvas.drawRoundRect(left, baseline - barH, right, baseline + radius, radius, radius, paint)
                    canvas.restore()
                }
            }

            if (showLabels) {
                paint.pathEffect = null
                paint.style = Paint.Style.FILL
                paint.color = ink
                paint.textSize = 10f * scale
                paint.textAlign = Paint.Align.CENTER
                val pattern = DateTimeFormatter.ofPattern("EEEEE")
                week.days.forEachIndexed { index, day ->
                    val cx = slot * (index + 0.5f)
                    paint.alpha = when {
                        day.date == today -> 255
                        day.totalMs == null -> 110
                        else -> 175
                    }
                    paint.isFakeBoldText = day.date == today
                    canvas.drawText(day.date.format(pattern), cx, heightPx - 2f * scale, paint)
                }
                paint.isFakeBoldText = false
            }
            return bitmap
        }
    }
}
