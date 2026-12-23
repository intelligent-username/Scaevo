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
import kotlin.math.roundToInt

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
                val options = manager.getAppWidgetOptions(id)
                val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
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
                render(context, views, day, width, height, accent, ink)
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

        private fun render(context: Context, views: RemoteViews, day: UsageDay?, width: Int, height: Int, accent: Int, ink: Int) {
            views.setViewVisibility(R.id.time_map_image, if (day == null) View.GONE else View.VISIBLE)
            if (day == null) {
                views.setTextViewText(R.id.time_map_status, context.getString(R.string.time_map_widget_access))
                return
            }
            val time = Instant.ofEpochMilli(day.asOfMs).atZone(ZoneId.systemDefault())
            val hours = timeMapHours(day.snapshot.byPackage.values, time.hour)
            views.setTextViewText(R.id.time_map_status, context.getString(R.string.time_opening_widget_as_of,
                DateFormat.getTimeFormat(context).format(Date(day.asOfMs))))
            views.setImageViewBitmap(R.id.time_map_image, mapBitmap(hours, width, height, accent, ink))
            views.setContentDescription(R.id.time_map_image, hours.mapIndexed { hour, value ->
                when {
                    value.future -> context.getString(R.string.time_map_widget_future, hour)
                    value.current -> context.getString(R.string.time_map_widget_current, hour, formatDuration(value.durationMs))
                    else -> context.getString(R.string.time_map_widget_hour, hour, formatDuration(value.durationMs))
                }
            }.joinToString("; "))
        }

        private fun mapBitmap(hours: List<TimeMapHour>, widthDp: Int, heightDp: Int, accent: Int, ink: Int): Bitmap {
            val chartWidthDp = (widthDp - 32).coerceAtLeast(120)
            val chartHeightDp = (heightDp - 68).coerceAtLeast(40)
            val scale = (900f / chartWidthDp).coerceIn(1.5f, 3f)
            val widthPx = (chartWidthDp * scale).roundToInt().coerceAtLeast(240)
            val heightPx = (chartHeightDp * scale).roundToInt().coerceAtLeast(72)
            val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val labelBand = 14f * scale
            val baseline = heightPx - labelBand
            val top = 4f * scale
            val plotH = (baseline - top).coerceAtLeast(8f)
            val slot = widthPx / 24f
            val barW = (slot * 0.58f).coerceAtLeast(2f)
            val radius = barW / 2f

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f * scale
            paint.color = ink
            paint.alpha = 70
            canvas.drawLine(0f, baseline, widthPx.toFloat(), baseline, paint)

            hours.forEachIndexed { index, hour ->
                val cx = slot * (index + 0.5f)
                paint.style = Paint.Style.FILL
                if (hour.future || hour.durationMs <= 0L || hour.intensity <= 0f) {
                    paint.color = ink
                    paint.alpha = if (hour.future) 40 else 95
                    val dot = (barW * 0.26f).coerceIn(1.2f * scale, 2.4f * scale)
                    canvas.drawCircle(cx, baseline - dot, dot, paint)
                } else {
                    val barH = (hour.intensity.coerceIn(0f, 1f) * plotH).coerceAtLeast(3f * scale)
                    paint.color = if (hour.current) ink else accent
                    paint.alpha = 255
                    val left = cx - barW / 2f
                    val right = cx + barW / 2f
                    canvas.save()
                    canvas.clipRect(0f, 0f, widthPx.toFloat(), baseline)
                    canvas.drawRoundRect(left, baseline - barH, right, baseline + radius, radius, radius, paint)
                    canvas.restore()
                }
            }

            paint.style = Paint.Style.FILL
            paint.color = ink
            paint.alpha = 170
            paint.textSize = 9.5f * scale
            paint.textAlign = Paint.Align.CENTER
            listOf(0, 6, 12, 18).forEach { hourIndex ->
                val label = hourIndex.toString().padStart(2, '0')
                val x = if (hourIndex == 0) 0f else slot * (hourIndex + 0.5f)
                paint.textAlign = if (hourIndex == 0) Paint.Align.LEFT else Paint.Align.CENTER
                canvas.drawText(label, x, heightPx - 2f * scale, paint)
            }
            return bitmap
        }
    }
}
