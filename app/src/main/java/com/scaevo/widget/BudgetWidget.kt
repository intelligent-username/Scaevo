package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.scaevo.MainActivity
import com.scaevo.R
import com.scaevo.blocking.BudgetPolicy
import com.scaevo.blocking.RuleSettings
import com.scaevo.data.repository.UsageDay
import com.scaevo.data.settings.Appearance
import com.scaevo.ui.theme.oceanScheme
import com.scaevo.ui.utils.formatDuration
import com.scaevo.worker.WidgetRefreshWorker
import java.time.ZonedDateTime
import java.util.Date

class BudgetWidgetReceiver : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == REFRESH) WidgetRefreshWorker.refresh(context)
        else super.onReceive(context, intent)
    }
    override fun onEnabled(context: Context) = WidgetRefreshWorker.schedule(context)
    override fun onDisabled(context: Context) = WidgetRefreshWorker.refresh(context)
    override fun onDeleted(context: Context, ids: IntArray) {
        WidgetConfigStore(context).remove(WidgetTarget.Budget, ids)
        WidgetRefreshWorker.refresh(context)
    }
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        WidgetRefreshWorker.refresh(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        WidgetRefreshWorker.refresh(context)

    companion object {
        private const val REFRESH = "com.scaevo.widget.BUDGET_REFRESH"
        fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, BudgetWidgetReceiver::class.java))

        fun update(context: Context, id: Int, target: String?, configure: PendingIntent?,
                   settings: RuleSettings?, day: UsageDay?, dark: Boolean, appearance: Appearance) {
            val scheme = oceanScheme(appearance.palette, dark)
            val views = RemoteViews(context.packageName, R.layout.budget_widget)
            views.setInt(R.id.budget_widget_shape, "setColorFilter", scheme.background.toArgb())
            listOf(R.id.budget_widget_title, R.id.budget_widget_status).forEach {
                views.setTextColor(it, scheme.onBackground.toArgb())
            }
            views.setTextColor(R.id.budget_widget_extra, scheme.onSurfaceVariant.toArgb())
            views.setTextColor(R.id.budget_widget_stamp, scheme.onSurfaceVariant.toArgb())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                views.setColorStateList(R.id.budget_widget_progress, "setProgressTintList",
                    ColorStateList.valueOf(scheme.primary.toArgb()))
                views.setColorStateList(R.id.budget_widget_progress, "setProgressBackgroundTintList",
                    ColorStateList.valueOf(scheme.surfaceVariant.toArgb()))
            }
            views.setTextColor(R.id.budget_widget_configure, scheme.primary.toArgb())
            views.setTextColor(R.id.budget_widget_refresh, scheme.primary.toArgb())
            val refresh = Intent(context, BudgetWidgetReceiver::class.java).setAction(REFRESH)
                .setData(Uri.parse("scaevo://widget/budget/$id/refresh"))
            views.setOnClickPendingIntent(R.id.budget_widget_refresh, PendingIntent.getBroadcast(
                context, id, refresh, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            val intent = Intent(context, MainActivity::class.java)
                .setAction("com.scaevo.widget.OPEN_BUDGET")
                .putExtra("shortcut", "budgets")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            views.setOnClickPendingIntent(R.id.budget_widget_root, PendingIntent.getActivity(
                context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            views.setOnClickPendingIntent(R.id.budget_widget_configure,
                configure ?: widgetConfigureIntent(context, id, WidgetTarget.Budget))
            render(context, views, target, settings, day)
            val manager = AppWidgetManager.getInstance(context)
            manager.updateAppWidget(id, views)
        }

        private fun label(context: Context, target: String, settings: RuleSettings): String? {
            if (target.startsWith("@")) return settings.names[target]
            return try {
                val info = context.packageManager.getApplicationInfo(target, 0)
                context.packageManager.getApplicationLabel(info).toString()
            } catch (_: PackageManager.NameNotFoundException) { null }
        }

        private fun render(context: Context, views: RemoteViews, target: String?,
                           settings: RuleSettings?, day: UsageDay?) {
            val policy = settings?.policy()
            val name = if (target != null && settings != null) label(context, target, settings) else null
            views.setTextViewText(R.id.budget_widget_title, name ?: context.getString(R.string.budget_widget_name))
            val error = when {
                target == null || name == null || policy == null || target !in policy.limits ->
                    R.string.budget_widget_missing
                target in policy.excluded -> R.string.budget_widget_excluded
                policy.limits[target] == 0 -> R.string.budget_widget_always
                day == null -> R.string.budget_widget_access
                else -> null
            }
            if (error != null) {
                views.setTextViewText(R.id.budget_widget_status, context.getString(error))
                views.setViewVisibility(R.id.budget_widget_progress, View.GONE)
                views.setTextViewText(R.id.budget_widget_extra,
                    if (error == R.string.budget_widget_always && target != null && policy != null)
                        restriction(context, policy, target).orEmpty()
                    else "")
                views.setTextViewText(R.id.budget_widget_stamp, "")
                return
            }
            val validDay = checkNotNull(day)
            val validPolicy = checkNotNull(policy)
            val validTarget = checkNotNull(target)
            val usage = validDay.snapshot.byPackage.mapValues { it.value.sum() }
            val value = checkNotNull(budgetWidgetValue(validPolicy, validTarget, usage))
            renderValue(context, views, value)
            val restriction = restriction(context, validPolicy, validTarget)
            val stamp = DateFormat.getTimeFormat(context).format(Date(validDay.asOfMs))
            val asOf = context.getString(R.string.budget_widget_as_of, stamp)
            views.setTextViewText(R.id.budget_widget_extra, restriction.orEmpty())
            views.setTextViewText(R.id.budget_widget_stamp, if (restriction.isNullOrEmpty()) asOf else " · $asOf")
        }

        private fun renderValue(context: Context, views: RemoteViews, value: BudgetWidgetValue) {
            val difference = value.differenceMs
            val status = when {
                difference > 0 -> context.getString(R.string.budget_widget_remaining, formatDuration(difference))
                difference < 0 -> context.getString(R.string.budget_widget_over, formatDuration(-difference))
                else -> context.getString(R.string.budget_widget_reached)
            }
            views.setTextViewText(R.id.budget_widget_status, status)
            views.setViewVisibility(R.id.budget_widget_progress, View.VISIBLE)
            views.setProgressBar(R.id.budget_widget_progress, 1000, value.progress, false)
        }

        private fun restriction(context: Context, policy: BudgetPolicy, target: String): String? {
            val now = ZonedDateTime.now()
            val targets = if (target.startsWith("@")) setOf(target)
                else setOfNotNull(target, policy.categories[target])
            val preset = policy.focus?.let { it.untilMs > now.toInstant().toEpochMilli() &&
                it.targets.any(targets::contains) } == true
            val schedule = policy.schedules.any { it.target in targets && it.activeUntil(now) != null }
            val inheritedBlock = !target.startsWith("@") &&
                policy.categories[target]?.let { policy.limits[it] == 0 } == true
            val other = when {
                preset ->
                    context.getString(R.string.budget_widget_preset)
                schedule ->
                    context.getString(R.string.budget_widget_schedule)
                else -> null
            }
            return listOfNotNull(
                context.getString(R.string.budget_widget_always).takeIf { inheritedBlock }, other
            ).joinToString(" · ").takeIf { it.isNotEmpty() }
        }
    }
}
