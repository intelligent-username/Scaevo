package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.scaevo.MainActivity
import com.scaevo.R
import com.scaevo.data.settings.Appearance
import com.scaevo.focus.BankMode
import com.scaevo.focus.BankState
import com.scaevo.ui.theme.oceanScheme
import com.scaevo.ui.utils.formatDuration
import com.scaevo.worker.WidgetRefreshWorker
import java.util.Date

class FocusWidgetReceiver : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) WidgetRefreshWorker.refresh(context)
    }
    override fun onEnabled(context: Context) = WidgetRefreshWorker.schedule(context)
    override fun onDisabled(context: Context) = WidgetRefreshWorker.refresh(context)
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        WidgetRefreshWorker.refresh(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        WidgetRefreshWorker.refresh(context)

    companion object {
        private const val ACTION_REFRESH = "com.scaevo.widget.FOCUS_REFRESH"
        fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, FocusWidgetReceiver::class.java))

        fun update(context: Context, ids: IntArray, state: BankState?, dark: Boolean, appearance: Appearance) {
            val manager = AppWidgetManager.getInstance(context)
            val scheme = oceanScheme(appearance.palette, dark)
            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.focus_widget)
                views.setInt(R.id.focus_widget_root, "setBackgroundColor", scheme.background.toArgb())
                views.setInt(R.id.focus_widget_strip, "setBackgroundColor", scheme.primary.toArgb())
                views.setTextColor(R.id.focus_widget_title, scheme.onBackground.toArgb())
                views.setTextColor(R.id.focus_widget_value, scheme.onBackground.toArgb())
                views.setTextColor(R.id.focus_widget_chronometer, scheme.onBackground.toArgb())
                views.setTextColor(R.id.focus_widget_elapsed_label, scheme.onSurfaceVariant.toArgb())
                views.setTextColor(R.id.focus_widget_detail, scheme.onSurfaceVariant.toArgb())
                views.setTextColor(R.id.focus_widget_stamp, scheme.onSurfaceVariant.toArgb())
                views.setTextColor(R.id.focus_widget_refresh, scheme.primary.toArgb())
                val refresh = Intent(context, FocusWidgetReceiver::class.java).setAction(ACTION_REFRESH)
                    .setData(Uri.parse("scaevo://widget/focus/$id"))
                views.setOnClickPendingIntent(R.id.focus_widget_refresh, PendingIntent.getBroadcast(
                    context, id, refresh, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                val intent = Intent(context, MainActivity::class.java)
                    .setAction("com.scaevo.widget.OPEN_FOCUS")
                    .putExtra("shortcut", "focus")
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                views.setOnClickPendingIntent(R.id.focus_widget_root, PendingIntent.getActivity(
                    context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                render(context, views, state)
                manager.updateAppWidget(id, views)
            }
        }

        private fun render(context: Context, views: RemoteViews, state: BankState?) {
            if (state == null) {
                views.setTextViewText(R.id.focus_widget_value, context.getString(R.string.focus_widget_unavailable))
                return
            }
            val mode = if (state.mode == BankMode.Focus) R.string.focus_widget_focus else R.string.focus_widget_relax
            val status = when {
                state.completed -> R.string.focus_widget_completed
                state.running -> R.string.focus_widget_running
                else -> R.string.focus_widget_paused
            }
            views.setTextViewText(R.id.focus_widget_title, "${context.getString(mode)} · ${context.getString(status)}")
            val live = state.running && !state.completed
            views.setViewVisibility(R.id.focus_widget_elapsed_label,
                if (live && state.mode == BankMode.Relax) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.focus_widget_chronometer, if (live) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.focus_widget_value, if (live) View.GONE else View.VISIBLE)
            if (live) {
                views.setChronometerCountDown(R.id.focus_widget_chronometer, false)
                views.setChronometer(R.id.focus_widget_chronometer,
                    state.anchor.elapsedMs - state.sessionMs, null, true)
            }
            else views.setTextViewText(R.id.focus_widget_value,
                formatDuration(if (state.mode == BankMode.Focus) state.sessionMs else state.balanceMs))
            val secondary = if (state.mode == BankMode.Focus || live)
                context.getString(R.string.focus_widget_balance, formatDuration(state.balanceMs))
            else context.getString(R.string.focus_widget_elapsed, formatDuration(state.sessionMs))
            val stamp = DateFormat.getTimeFormat(context).format(Date(state.anchor.wallMs))
            views.setTextViewText(R.id.focus_widget_detail, secondary)
            val stampLabel = if (live && state.mode == BankMode.Relax)
                R.string.focus_widget_balance_snapshot else R.string.focus_widget_snapshot
            views.setTextViewText(R.id.focus_widget_stamp, context.getString(stampLabel, stamp))
        }
    }
}
