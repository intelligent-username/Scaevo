package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.scaevo.R
import com.scaevo.data.repository.UsageDay
import com.scaevo.data.settings.Appearance
import com.scaevo.ui.theme.oceanScheme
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
        OpeningWidgetSnapshots.remove(context, ids)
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
                   selectedPackages: Map<Int, Set<String>>, excluded: Set<String>) {
            val manager = AppWidgetManager.getInstance(context)
            val scheme = oceanScheme(appearance.palette, dark)
            val ink = scheme.onBackground.toArgb()
            val muted = scheme.onSurfaceVariant.toArgb()
            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.opening_widget)
                views.setInt(R.id.opening_shape, "setColorFilter", scheme.background.toArgb())
                views.setTextColor(R.id.opening_label, ink)
                views.setTextColor(R.id.opening_empty, muted)
                views.setTextColor(R.id.opening_stamp, muted)
                views.setTextColor(R.id.opening_refresh, scheme.primary.toArgb())
                val refresh = Intent(context, OpeningWidgetReceiver::class.java).setAction(REFRESH)
                    .setData(Uri.parse("scaevo://widget/opening/$id/refresh"))
                views.setOnClickPendingIntent(R.id.opening_refresh, PendingIntent.getBroadcast(
                    context, id, refresh, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                views.setOnClickPendingIntent(R.id.opening_root, widgetConfigureIntent(context, id, WidgetTarget.Opening))
                render(context, manager, views, id, day, ink, muted, selectedPackages[id].orEmpty(), excluded)
                manager.updateAppWidget(id, views)
                manager.notifyAppWidgetViewDataChanged(id, R.id.opening_list)
            }
        }

        private fun render(context: Context, manager: AppWidgetManager, views: RemoteViews, id: Int,
                           day: UsageDay?, ink: Int, muted: Int, selected: Set<String>, excluded: Set<String>) {
            var excludedCount = 0
            var missingCount = 0
            val items = selected.mapNotNull { pkg ->
                if (pkg in excluded) {
                    excludedCount++
                    return@mapNotNull null
                }
                val label = appLabel(context, pkg)
                if (label == null) {
                    missingCount++
                    return@mapNotNull null
                }
                if (day == null) return@mapNotNull OpeningWidgetItem(pkg, label, 0, 0L)
                val app = day.apps.firstOrNull { it.packageName == pkg }
                OpeningWidgetItem(pkg, label, app?.launchCount ?: 0, app?.totalForegroundMs ?: 0L)
            }.sortedWith(compareByDescending<OpeningWidgetItem> { it.openings }
                .thenByDescending { it.durationMs }
                .thenBy { it.label.lowercase() })

            val error = when {
                selected.isEmpty() -> R.string.opening_widget_select
                day == null -> R.string.opening_widget_access
                items.isEmpty() && excludedCount > 0 -> R.string.opening_widget_excluded
                items.isEmpty() && missingCount > 0 -> R.string.opening_widget_reselect
                items.isEmpty() -> R.string.opening_widget_select
                else -> null
            }

            val title = if (items.size == 1) items.first().label
                else selected.singleOrNull()?.let { appLabel(context, it) }
                    ?: context.getString(R.string.opening_widget_name)
            views.setTextViewText(R.id.opening_label, title)
            if (error != null || items.isEmpty()) {
                OpeningWidgetSnapshots.remove(context, intArrayOf(id))
                views.setViewVisibility(R.id.opening_list, View.GONE)
                views.setViewVisibility(R.id.opening_empty, View.VISIBLE)
                views.setTextViewText(R.id.opening_empty, context.getString(error ?: R.string.opening_widget_select))
                views.setTextViewText(R.id.opening_stamp, "")
                return
            }

            OpeningWidgetSnapshots.save(context, id, OpeningWidgetSnapshot(items, ink, muted))
            val serviceIntent = Intent(context, OpeningWidgetService::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            serviceIntent.data = Uri.parse(serviceIntent.toUri(Intent.URI_INTENT_SCHEME))
            val template = PendingIntent.getActivity(
                context, id + 1_000_000,
                Intent(context, WidgetConfigActivity::class.java)
                    .setData(Uri.parse("scaevo://widget/opening/$id"))
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(EXTRA_FROM_WIDGET, true),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            views.setRemoteAdapter(R.id.opening_list, serviceIntent)
            views.setPendingIntentTemplate(R.id.opening_list, template)
            views.setViewVisibility(R.id.opening_list, View.VISIBLE)
            views.setViewVisibility(R.id.opening_empty, View.GONE)
            views.setTextViewText(R.id.opening_stamp, context.getString(R.string.time_opening_widget_as_of,
                DateFormat.getTimeFormat(context).format(Date(day!!.asOfMs))))
        }

        private fun appLabel(context: Context, pkg: String): String? = try {
            val manager = context.packageManager
            manager.getApplicationLabel(manager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }
}
