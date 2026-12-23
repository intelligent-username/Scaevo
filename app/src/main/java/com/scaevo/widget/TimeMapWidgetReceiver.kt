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
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.scaevo.MainActivity
import com.scaevo.R
import com.scaevo.data.repository.UsageDay
import com.scaevo.data.settings.Appearance
import com.scaevo.ui.theme.oceanScheme
import com.scaevo.ui.utils.formatDuration
import com.scaevo.worker.WidgetRefreshWorker
import java.time.Instant
import java.time.ZoneId
import java.util.Date

class TimeMapWidgetReceiver : AppWidgetProvider() {
    override fun onEnabled(context: Context) = WidgetRefreshWorker.schedule(context)
    override fun onDisabled(context: Context) = WidgetRefreshWorker.cancel(context)
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = WidgetRefreshWorker.refresh(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        WidgetRefreshWorker.refresh(context)

    companion object {
        fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, TimeMapWidgetReceiver::class.java))

        fun update(context: Context, ids: IntArray, day: UsageDay?, dark: Boolean, appearance: Appearance) {
            val manager = AppWidgetManager.getInstance(context)
            val scheme = oceanScheme(appearance.palette, dark)
            ids.forEach { id ->
                val width = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val views = RemoteViews(context.packageName, R.layout.time_map_widget)
                views.setInt(R.id.time_map_root, "setBackgroundColor", scheme.background.toArgb())
                views.setTextColor(R.id.time_map_title, scheme.onBackground.toArgb())
                views.setTextColor(R.id.time_map_status, scheme.onSurfaceVariant.toArgb())
                views.setTextColor(R.id.time_map_markers, scheme.onSurfaceVariant.toArgb())
                views.setOnClickPendingIntent(R.id.time_map_root, dashboard(context, id))
                render(context, views, day, width, scheme.primary.toArgb(), scheme.onSurfaceVariant.toArgb())
                manager.updateAppWidget(id, views)
            }
        }

        private fun dashboard(context: Context, id: Int): PendingIntent =
            PendingIntent.getActivity(context, id, Intent(context, MainActivity::class.java)
                .setAction("com.scaevo.widget.OPEN_TIME_MAP")
                .putExtra("shortcut", "dashboard").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun render(context: Context, views: RemoteViews, day: UsageDay?, width: Int, accent: Int, muted: Int) {
            views.setViewVisibility(R.id.time_map_image, if (day == null) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.time_map_markers, if (day != null && width >= 220) View.VISIBLE else View.GONE)
            if (day == null) {
                views.setTextViewText(R.id.time_map_status, context.getString(R.string.time_map_widget_access))
                return
            }
            val time = Instant.ofEpochMilli(day.asOfMs).atZone(ZoneId.systemDefault())
            val hours = timeMapHours(day.snapshot.byPackage.values, time.hour)
            views.setTextViewText(R.id.time_map_status, context.getString(R.string.time_opening_widget_as_of,
                DateFormat.getTimeFormat(context).format(Date(day.asOfMs))))
            views.setImageViewBitmap(R.id.time_map_image, mapBitmap(hours, width < 220, accent, muted))
            views.setContentDescription(R.id.time_map_image, hours.mapIndexed { hour, value ->
                when {
                    value.future -> context.getString(R.string.time_map_widget_future, hour)
                    value.current -> context.getString(R.string.time_map_widget_current, hour, formatDuration(value.durationMs))
                    else -> context.getString(R.string.time_map_widget_hour, hour, formatDuration(value.durationMs))
                }
            }.joinToString("; "))
        }

        private fun mapBitmap(hours: List<TimeMapHour>, narrow: Boolean, accent: Int, muted: Int): Bitmap {
            val columns = if (narrow) 12 else 24
            val rows = if (narrow) 2 else 1
            val bitmap = Bitmap.createBitmap(columns * 16, rows * 24, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            hours.forEachIndexed { index, hour ->
                val left = (index % columns * 16 + 2).toFloat()
                val top = (index / columns * 24 + 2).toFloat()
                paint.color = if (hour.future) muted else ColorUtils.blendARGB(muted, accent, hour.intensity)
                paint.style = if (hour.future || hour.durationMs == 0L) Paint.Style.STROKE else Paint.Style.FILL
                paint.strokeWidth = if (hour.current) 3f else 1f
                canvas.drawRect(left, top, left + 11f, top + 17f, paint)
                if (hour.current) canvas.drawCircle(left + 5.5f, top + 21f, 1.5f, paint)
                if (hour.future) canvas.drawLine(left, top + 17f, left + 11f, top, paint)
            }
            return bitmap
        }
    }
}
