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
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) WidgetRefreshWorker.refresh(context)
    }
    override fun onEnabled(context: Context) = WidgetRefreshWorker.schedule(context)
    override fun onDisabled(context: Context) = WidgetRefreshWorker.cancel(context)
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = WidgetRefreshWorker.refresh(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        WidgetRefreshWorker.refresh(context)

    companion object {
        private const val ACTION_REFRESH = "com.scaevo.widget.REFRESH_TIME_MAP"
        fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, TimeMapWidgetReceiver::class.java))

        fun update(context: Context, ids: IntArray, day: UsageDay?, dark: Boolean, appearance: Appearance) {
            val manager = AppWidgetManager.getInstance(context)
            val scheme = oceanScheme(appearance.palette, dark)
            ids.forEach { id ->
                val width = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val views = RemoteViews(context.packageName, R.layout.time_map_widget)
                views.setInt(R.id.time_map_surface, "setColorFilter", scheme.background.toArgb())
                views.setTextColor(R.id.time_map_title, scheme.onBackground.toArgb())
                views.setTextColor(R.id.time_map_status, scheme.onSurfaceVariant.toArgb())
                views.setTextColor(R.id.time_map_refresh, scheme.onBackground.toArgb())
                views.setOnClickPendingIntent(R.id.time_map_root, dashboard(context, id))
                views.setOnClickPendingIntent(R.id.time_map_refresh, refresh(context, id))
                val background = scheme.background.toArgb()
                val ink = scheme.onBackground.toArgb()
                val primary = scheme.primary.toArgb()
                val accent = if (ColorUtils.calculateContrast(primary, background) >= 3.0) primary else ink
                render(context, views, day, width, accent, ink)
                manager.updateAppWidget(id, views)
            }
        }

        private fun dashboard(context: Context, id: Int): PendingIntent =
            PendingIntent.getActivity(context, id, Intent(context, MainActivity::class.java)
                .setAction("com.scaevo.widget.OPEN_TIME_MAP")
                .putExtra("shortcut", "dashboard").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun refresh(context: Context, id: Int): PendingIntent =
            PendingIntent.getBroadcast(context, id, Intent(context, TimeMapWidgetReceiver::class.java)
                .setAction(ACTION_REFRESH).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun render(context: Context, views: RemoteViews, day: UsageDay?, width: Int, accent: Int, muted: Int) {
            views.setViewVisibility(R.id.time_map_image, if (day == null) View.GONE else View.VISIBLE)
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
            val bitmap = Bitmap.createBitmap(columns * 32, rows * 64, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            hours.forEachIndexed { index, hour ->
                val left = (index % columns * 32 + 4).toFloat()
                val top = (index / columns * 64 + 4).toFloat()
                paint.color = muted
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = if (hour.current) 4f else 2f
                canvas.drawRect(left, top, left + 22f, top + 34f, paint)
                if (!hour.future && hour.durationMs > 0L) {
                    paint.color = accent
                    paint.style = Paint.Style.FILL
                    val fill = (hour.intensity * 28f).coerceAtLeast(3f)
                    canvas.drawRect(left + 3f, top + 31f - fill, left + 19f, top + 31f, paint)
                }
                paint.color = muted
                paint.style = Paint.Style.STROKE
                if (hour.current) {
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(left + 11f, top + 42f, 3f, paint)
                }
                if (hour.future) canvas.drawLine(left, top + 34f, left + 22f, top, paint)
                if (index % 6 == 0) {
                    paint.style = Paint.Style.FILL
                    paint.color = muted
                    paint.textSize = 14f
                    canvas.drawText(index.toString().padStart(2, '0'), left, top + 56f, paint)
                }
            }
            return bitmap
        }
    }
}
