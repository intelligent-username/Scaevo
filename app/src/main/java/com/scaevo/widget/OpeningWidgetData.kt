package com.scaevo.widget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class OpeningWidgetItem(
    val packageName: String,
    val label: String,
    val openings: Int,
    val durationMs: Long
)

data class OpeningWidgetSnapshot(
    val items: List<OpeningWidgetItem>,
    val ink: Int,
    val muted: Int
)

internal object OpeningWidgetSnapshots {
    private const val PREFS = "opening_widget_snapshots"
    private fun key(id: Int) = "snapshot:$id"

    fun save(context: Context, id: Int, snapshot: OpeningWidgetSnapshot) {
        val items = JSONArray()
        snapshot.items.forEach { item ->
            items.put(JSONObject()
                .put("packageName", item.packageName)
                .put("label", item.label)
                .put("openings", item.openings)
                .put("durationMs", item.durationMs))
        }
        val root = JSONObject()
            .put("items", items)
            .put("ink", snapshot.ink)
            .put("muted", snapshot.muted)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(key(id), root.toString()).commit()
    }

    fun load(context: Context, id: Int): OpeningWidgetSnapshot? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key(id), null) ?: return null
        return try {
            val root = JSONObject(raw)
            val items = root.optJSONArray("items") ?: return null
            val rows = (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                OpeningWidgetItem(
                    packageName = item.optString("packageName"),
                    label = item.optString("label"),
                    openings = item.optInt("openings"),
                    durationMs = item.optLong("durationMs")
                )
            }
            OpeningWidgetSnapshot(rows, root.optInt("ink"), root.optInt("muted"))
        } catch (_: Exception) {
            null
        }
    }

    fun remove(context: Context, ids: IntArray) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        ids.forEach { edit.remove(key(it)) }
        edit.apply()
    }
}
