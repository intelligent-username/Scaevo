package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.scaevo.MainActivity
import com.scaevo.R
import com.scaevo.data.repository.UsageDay
import com.scaevo.data.settings.Appearance
import com.scaevo.ui.theme.oceanScheme
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.scaevo.ui.utils.formatDuration
import com.scaevo.worker.WidgetRefreshWorker
import java.util.Date
import kotlin.math.ceil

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
            fun meter(color: Int, fraction: Float, width: Int): Bitmap {
                val bitmap = Bitmap.createBitmap(width, 16, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                val end = width * fraction.coerceIn(0f, 1f)
                paint.color = color
                if (end > 0f) {
                    val tip = ColorUtils.blendARGB(color, if (dark) Color.WHITE else Color.BLACK, .10f)
                    paint.shader = LinearGradient(0f, 0f, end, 0f, color, tip, Shader.TileMode.CLAMP)
                }
                canvas.drawRoundRect(0f, 0f, end, 16f, 5f, 5f, paint)
                return bitmap
            }
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            fun launch(code: Int, route: String) = PendingIntent.getActivity(context, code,
                Intent(context, MainActivity::class.java).putExtra("shortcut", route)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
            val apps = day?.apps.orEmpty().filter { it.totalForegroundMs > 0 }
                .sortedByDescending { it.totalForegroundMs }
            val longest = apps.firstOrNull()?.totalForegroundMs ?: 1L
            val total = day?.apps.orEmpty().sumOf { it.totalForegroundMs }
            val stamp = day?.let {
                val date = Date(it.asOfMs)
                context.getString(R.string.widget_b_usage_as_of,
                    DateFormat.getDateFormat(context).format(date),
                    DateFormat.getTimeFormat(context).format(date))
            }
            ids.forEach { id ->
                val refresh = PendingIntent.getBroadcast(context, id,
                    Intent(context, UsageWidgetReceiver::class.java).setAction(REFRESH)
                        .setData(Uri.parse("scaevo://widget/usage/$id/refresh")), flags)
                val options = manager.getAppWidgetOptions(id)
                // Launchers report the portrait and landscape bounds as a single range.
                val portrait = context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
                val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 200)
                val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val height = if (portrait) options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, minHeight)
                    .coerceAtLeast(minHeight) else minHeight
                val width = if (portrait) minWidth else options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, minWidth)
                    .coerceAtLeast(minWidth)
                val actions = height >= 120 && width >= 170
                val actionBar = if (actions) 48 else 0
                val header = headerSize(context, stamp ?: context.getString(R.string.app_name),
                    width, height - actionBar)
                val metrics = context.resources.displayMetrics
                fun px(dp: Int) = (dp * metrics.density + .5f).toInt()
                val rowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, metrics)
                    typeface = Typeface.DEFAULT_BOLD
                }
                val font = rowPaint.fontMetricsInt
                val rowHeight = maxOf(px(16), font.descent - font.ascent)
                val available = px(height - actionBar - 14 - header.second)
                val firstGap = if (available >= rowHeight + px(6)) 6 else 5
                val listHeight = available - px(firstGap)
                val rows = ((listHeight + px(2)) / (rowHeight + px(2))).coerceIn(0, apps.size)
                val gap = if (rows > 1) minOf(px(5), (listHeight - rows * rowHeight) / (rows - 1)) else 0
                val visible = apps.take(rows)
                val durations = visible.map { formatDuration(it.totalForegroundMs) }
                val widths = durations.map { ceil(rowPaint.measureText(it)).toInt() }
                val widest = widths.maxOrNull() ?: 0
                val room = width - 40 - 6 - 18 - ceil(widest / metrics.density).toInt()
                val labelWidth = (76 + ((width - 300) / 4).coerceIn(0, 44))
                    .coerceAtMost((room - 1).coerceAtLeast(0))
                val barWidth = (room - labelWidth).coerceAtLeast(1)
                val views = RemoteViews(context.packageName, R.layout.usage_widget).apply {
                    setInt(R.id.usage_widget_shape, "setColorFilter", background)
                    setTextViewText(R.id.widget_time, stamp ?: context.getString(R.string.app_name))
                    setTextViewTextSize(R.id.widget_time, TypedValue.COMPLEX_UNIT_SP, header.first)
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
                    visible.forEachIndexed { index, app ->
                        val item = RemoteViews(context.packageName, R.layout.usage_widget_row)
                        item.setViewPadding(R.id.widget_row_root, px(4), if (index == 0) px(firstGap) else gap, px(4), 0)
                        // Reserve the widest duration across rows so every share uses the same scale.
                        item.setViewPadding(R.id.widget_duration, widest - widths[index], 0, 0, 0)
                        item.setTextViewText(R.id.widget_label, app.appLabel)
                        item.setInt(R.id.widget_label, "setWidth", px(labelWidth))
                        item.setTextViewText(R.id.widget_duration, durations[index])
                        item.setTextColor(R.id.widget_label, ink)
                        item.setTextColor(R.id.widget_duration, ink)
                        val color = colorForPackage(app.packageName, background, dark)
                        item.setImageViewBitmap(R.id.widget_share, meter(color,
                            (app.totalForegroundMs.toDouble() / longest).toFloat(), barWidth))
                        val intent = Intent(context, MainActivity::class.java)
                            .setData(Uri.Builder().scheme("scaevo").authority("widget")
                                .appendPath("usage").appendPath(id.toString()).appendPath(app.packageName).build())
                            .putExtra("shortcut", "widget-app:${app.packageName}")
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        item.setOnClickPendingIntent(R.id.widget_row_root,
                            PendingIntent.getActivity(context, 0, intent, flags))
                        addView(R.id.widget_apps, item)
                    }
                }
                manager.updateAppWidget(id, views)
            }
        }

        private fun colorForPackage(pkg: String, background: Int, dark: Boolean): Int {
            val hsl = floatArrayOf(Math.floorMod(pkg.hashCode(), 360).toFloat(), .64f, if (dark) .66f else .40f)
            var color = ColorUtils.HSLToColor(hsl)
            while (ColorUtils.calculateContrast(color, background) < 3.5 && hsl[2] in 0.1f..0.9f) {
                hsl[2] += if (dark) .02f else -.02f
                color = ColorUtils.HSLToColor(hsl)
            }
            return color
        }

        @Suppress("DEPRECATION")
        private fun headerSize(context: Context, text: String, width: Int, height: Int): Pair<Float, Int> {
            val metrics = context.resources.displayMetrics
            val textWidth = ((width - 76).coerceAtLeast(1) * metrics.density).toInt().coerceAtLeast(1)
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT }
            for (size in 9 downTo 5) {
                paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size.toFloat(), metrics)
                val layout = StaticLayout(text, paint, textWidth, Layout.Alignment.ALIGN_NORMAL, 1f, 0f, false)
                val header = maxOf(48, 31 + ceil(layout.height / metrics.density).toInt())
                if (header <= height || size == 5) return size.toFloat() to header
            }
            return 5f to 48
        }

    }
}
