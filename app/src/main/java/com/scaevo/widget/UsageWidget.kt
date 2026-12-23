package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import com.scaevo.ui.theme.seriesColors
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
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
            val iconColors = mutableMapOf<String, Int>()
            fun iconColor(pkg: String): Int = iconColors.getOrPut(pkg) {
                runCatching {
                    val icon = context.packageManager.getApplicationIcon(pkg).toBitmap(48, 48, Bitmap.Config.ARGB_8888)
                    val pixels = IntArray(icon.width * icon.height)
                    icon.getPixels(pixels, 0, icon.width, 0, 0, icon.width, icon.height)
                    val hsv = FloatArray(3)
                    val buckets = mutableMapOf<Int, Int>()
                    for (pixel in pixels) {
                        if (Color.alpha(pixel) < 192) continue
                        Color.colorToHSV(pixel, hsv)
                        if (hsv[1] < .2f || hsv[2] < .15f) continue
                        val key = ((hsv[0] / 15).toInt() shl 8) or
                            ((hsv[1] * 4).toInt().coerceAtMost(3) shl 4) or
                            (hsv[2] * 4).toInt().coerceAtMost(3)
                        buckets[key] = (buckets[key] ?: 0) + 1
                    }
                    val key = buckets.maxByOrNull { it.value }?.key ?: return@runCatching barColor(pkg)
                    val color = Color.HSVToColor(floatArrayOf(
                        ((key shr 8) + .5f) * 15f,
                        (((key shr 4) and 15) + .5f) / 4f,
                        ((key and 15) + .5f) / 4f
                    ))
                    if (ColorUtils.calculateContrast(color, track) >= 1.5) color else barColor(pkg)
                }.getOrElse { barColor(pkg) }
            }
            fun meter(color: Int, fraction: Float): Bitmap {
                val bitmap = Bitmap.createBitmap(256, 16, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                paint.color = track
                canvas.drawRoundRect(0f, 0f, 256f, 16f, 8f, 8f, paint)
                canvas.save()
                canvas.clipRect(0f, 0f, 256f * fraction.coerceIn(0f, 1f), 16f)
                paint.color = color
                canvas.drawRoundRect(0f, 0f, 256f, 16f, 8f, 8f, paint)
                canvas.restore()
                return bitmap
            }
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            fun launch(code: Int, route: String) = PendingIntent.getActivity(context, code,
                Intent(context, MainActivity::class.java).putExtra("shortcut", route)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
            val apps = day?.apps.orEmpty().filter { it.totalForegroundMs > 0 }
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
                val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 200)
                val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val actions = height >= 120 && width >= 170
                val actionBar = if (actions) 48 else 0
                val header = headerSize(context, stamp ?: context.getString(R.string.app_name),
                    width, height - actionBar)
                val pitch = rowTextHeight(context) + 26
                val available = height - header.second - actionBar - 20
                val rows = (available / pitch).coerceIn(0, 6)
                val extra = if (rows > 0) (available - rows * pitch).coerceAtLeast(0) / rows else 0
                val rowTop = ((8 + extra) * context.resources.displayMetrics.density).toInt()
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
                    apps.take(rows).forEach { app ->
                        val item = RemoteViews(context.packageName, R.layout.usage_widget_row)
                        val inset = (4 * context.resources.displayMetrics.density).toInt()
                        item.setViewPadding(R.id.widget_row_root, inset, rowTop, inset, 0)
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
                        item.setImageViewBitmap(R.id.widget_share, meter(iconColor(app.packageName),
                            (app.totalForegroundMs.toDouble() / total.coerceAtLeast(1)).toFloat()))
                        addView(R.id.widget_apps, item)
                    }
                }
                manager.updateAppWidget(id, views)
            }
        }

        @Suppress("DEPRECATION")
        private fun headerSize(context: Context, text: String, width: Int, height: Int): Pair<Float, Int> {
            val metrics = context.resources.displayMetrics
            val textWidth = ((width - 80).coerceAtLeast(1) * metrics.density).toInt().coerceAtLeast(1)
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT }
            for (size in 10 downTo 5) {
                paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size.toFloat(), metrics)
                val layout = StaticLayout(text, paint, textWidth, Layout.Alignment.ALIGN_NORMAL, 1f, 0f, false)
                val header = maxOf(48, 34 + ceil(layout.height / metrics.density).toInt())
                if (header <= height || size == 5) return size.toFloat() to header
            }
            return 5f to 48
        }

        private fun rowTextHeight(context: Context): Int {
            val metrics = context.resources.displayMetrics
            val paint = Paint().apply {
                textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, metrics)
                typeface = Typeface.DEFAULT_BOLD
            }
            val font = paint.fontMetrics
            return ceil((font.descent - font.ascent) / metrics.density).toInt().coerceAtLeast(16) + 2
        }
    }
}
