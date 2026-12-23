package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.scaevo.MainActivity
import com.scaevo.R
import com.scaevo.data.repository.UsageDay
import com.scaevo.data.settings.Appearance
import com.scaevo.ui.theme.oceanScheme
import com.scaevo.ui.utils.formatDuration
import com.scaevo.worker.WidgetRefreshWorker
import java.util.Date

class OpeningWidgetReceiver : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == REFRESH) WidgetRefreshWorker.refresh(context)
        else super.onReceive(context, intent)
    }
    override fun onEnabled(context: Context) = WidgetRefreshWorker.schedule(context)
    override fun onDisabled(context: Context) = WidgetRefreshWorker.cancel(context)
    override fun onDeleted(context: Context, ids: IntArray) {
        WidgetConfigStore(context).remove(WidgetTarget.Opening, ids)
        WidgetRefreshWorker.refresh(context)
    }
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = WidgetRefreshWorker.refresh(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        WidgetRefreshWorker.refresh(context)

    companion object {
        private const val REFRESH = "com.scaevo.widget.OPENING_REFRESH"
        fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, OpeningWidgetReceiver::class.java))

        fun update(context: Context, ids: IntArray, day: UsageDay?, dark: Boolean, appearance: Appearance,
                   selectedPackages: Map<Int, String>, excluded: Set<String>) {
            val manager = AppWidgetManager.getInstance(context)
            val scheme = oceanScheme(appearance.palette, dark)
            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.opening_widget)
                views.setImageViewBitmap(R.id.opening_shape, panel(scheme.background.toArgb()))
                listOf(R.id.opening_label, R.id.opening_count).forEach { views.setTextColor(it, scheme.onBackground.toArgb()) }
                listOf(R.id.opening_duration, R.id.opening_stamp).forEach { views.setTextColor(it, scheme.onSurfaceVariant.toArgb()) }
                views.setTextColor(R.id.opening_configure, scheme.primary.toArgb())
                views.setTextColor(R.id.opening_refresh, scheme.primary.toArgb())
                val refresh = Intent(context, OpeningWidgetReceiver::class.java).setAction(REFRESH)
                    .setData(Uri.parse("scaevo://widget/opening/$id/refresh"))
                views.setOnClickPendingIntent(R.id.opening_refresh, PendingIntent.getBroadcast(
                    context, id, refresh, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                views.setOnClickPendingIntent(R.id.opening_root, dashboard(context, id))
                views.setOnClickPendingIntent(R.id.opening_configure, widgetConfigureIntent(context, id, WidgetTarget.Opening))
                render(context, views, day, selectedPackages[id], excluded)
                manager.updateAppWidget(id, views)
            }
        }

        private fun panel(color: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
            val path = Path().apply {
                moveTo(0f, 0f); lineTo(104f, 0f); lineTo(128f, 24f)
                lineTo(128f, 128f); lineTo(0f, 128f); close()
            }
            Canvas(bitmap).drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
            return bitmap
        }

        private fun dashboard(context: Context, id: Int): PendingIntent =
            PendingIntent.getActivity(context, id, Intent(context, MainActivity::class.java)
                .setAction("com.scaevo.widget.OPEN_OPENING")
                .putExtra("shortcut", "dashboard").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun render(context: Context, views: RemoteViews, day: UsageDay?, pkg: String?, excluded: Set<String>) {
            val label = pkg?.let { appLabel(context, it) }
            val error = when {
                pkg == null -> R.string.opening_widget_select
                pkg in excluded -> R.string.opening_widget_excluded
                label == null -> R.string.opening_widget_reselect
                day == null -> R.string.opening_widget_access
                else -> null
            }
            views.setTextViewText(R.id.opening_label, label ?: context.getString(R.string.opening_widget_name))
            if (error != null) {
                views.setTextViewText(R.id.opening_count, context.getString(error))
                views.setTextViewText(R.id.opening_duration, "")
                views.setTextViewText(R.id.opening_stamp, "")
                return
            }
            val app = day!!.apps.firstOrNull { it.packageName == pkg }
            val count = app?.launchCount ?: 0
            views.setTextViewText(R.id.opening_count, context.resources.getQuantityString(R.plurals.opening_widget_count, count, count))
            views.setTextViewText(R.id.opening_duration, formatDuration(app?.totalForegroundMs ?: 0L))
            views.setTextViewText(R.id.opening_stamp, context.getString(R.string.time_opening_widget_as_of,
                DateFormat.getTimeFormat(context).format(Date(day.asOfMs))))
        }

        private fun appLabel(context: Context, pkg: String): String? = try {
            val manager = context.packageManager
            manager.getApplicationLabel(manager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }
}
