package com.scaevo.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.scaevo.R
import com.scaevo.ui.utils.formatDuration

class OpeningWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        OpeningWidgetFactory(
            applicationContext,
            intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        )
}

private class OpeningWidgetFactory(
    private val context: Context,
    private val widgetId: Int
) : RemoteViewsService.RemoteViewsFactory {

    private var snapshot: OpeningWidgetSnapshot? = null

    override fun onCreate() {
        snapshot = OpeningWidgetSnapshots.load(context, widgetId)
    }

    override fun onDataSetChanged() {
        snapshot = OpeningWidgetSnapshots.load(context, widgetId)
    }

    override fun onDestroy() {
        snapshot = null
    }

    override fun getCount(): Int = snapshot?.items?.size ?: 0

    override fun getViewAt(position: Int): RemoteViews? {
        val current = snapshot ?: return null
        val item = current.items.getOrNull(position) ?: return null
        val views = RemoteViews(context.packageName, R.layout.opening_widget_row)
        views.setTextViewText(R.id.opening_row_label, item.label)
        views.setTextColor(R.id.opening_row_label, current.ink)
        views.setTextViewText(
            R.id.opening_row_count,
            context.resources.getQuantityString(R.plurals.opening_widget_count, item.openings, item.openings)
        )
        views.setTextColor(R.id.opening_row_count, current.ink)
        views.setTextViewText(R.id.opening_row_duration, formatDuration(item.durationMs))
        views.setTextColor(R.id.opening_row_duration, current.muted)
        views.setOnClickFillInIntent(
            R.id.opening_row_root,
            Intent().putExtra("shortcut", "widget-app:${item.packageName}")
        )
        return views
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long =
        snapshot?.items?.getOrNull(position)?.packageName?.hashCode()?.toLong() ?: position.toLong()

    override fun hasStableIds(): Boolean = true
}
