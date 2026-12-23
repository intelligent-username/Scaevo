package com.scaevo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri

enum class WidgetTarget { Budget, Opening }

const val EXTRA_FROM_WIDGET = "widget_config_from_widget"

class WidgetConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("widget_targets", Context.MODE_PRIVATE)
    private fun key(type: WidgetTarget, id: Int) = "${type.name}:$id"
    fun get(type: WidgetTarget, id: Int): String? = prefs.getString(key(type, id), null)
    fun put(type: WidgetTarget, id: Int, target: String) {
        check(prefs.edit().putString(key(type, id), target).commit())
    }
    fun getSet(type: WidgetTarget, id: Int): Set<String> =
        when (val stored = prefs.all[key(type, id)]) {
            is Set<*> -> stored.filterIsInstance<String>().toSet()
            is String -> setOf(stored)
            else -> emptySet()
        }
    fun putSet(type: WidgetTarget, id: Int, targets: Set<String>) {
        check(prefs.edit().putStringSet(key(type, id), targets.toSet()).commit())
    }
    fun remove(type: WidgetTarget, ids: IntArray) {
        val edit = prefs.edit()
        ids.forEach { edit.remove(key(type, it)) }
        edit.apply()
    }
}

fun widgetTarget(context: Context, id: Int): WidgetTarget? {
    if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return null
    val provider = AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider ?: return null
    return when (provider) {
        ComponentName(context, BudgetWidgetReceiver::class.java) -> WidgetTarget.Budget
        ComponentName(context, OpeningWidgetReceiver::class.java) -> WidgetTarget.Opening
        else -> null
    }
}

fun widgetConfigureIntent(context: Context, id: Int, type: WidgetTarget): PendingIntent {
    val intent = Intent(context, WidgetConfigActivity::class.java)
        .setData(Uri.parse("scaevo://widget/${type.name.lowercase()}/$id"))
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        .putExtra(EXTRA_FROM_WIDGET, true)
    return PendingIntent.getActivity(context, id, intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}
