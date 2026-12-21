package com.scaevo.data.settings

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.scaevo.blocking.RuleStore
import com.scaevo.data.usage.HourArchive
import com.scaevo.data.db.AppDatabase
import com.scaevo.data.db.entity.DailyDeviceSummary
import com.scaevo.data.db.entity.DailyUsageStat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import javax.inject.Inject

class LocalFiles @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val rules: RuleStore,
    private val archive: HourArchive,
    private val preferences: UserSettingsRepository
) {
    private val stats get() = db.dailyUsageStatDao()
    private val summaries get() = db.dailyDeviceSummaryDao()

    suspend fun export(uri: Uri, csv: Boolean): String = withContext(Dispatchers.IO) {
        val current = rules.refresh()
        val excluded = current.policy().excluded
        val today = LocalDate.now().toEpochDay()
        val rows = stats.getStatsSince(0).first().filter { it.dateEpochDay < today && it.packageName !in excluded }
        val days = rows.groupBy { it.dateEpochDay }
        val output = checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
        output.bufferedWriter().use { writer ->
            if (csv) {
                writer.appendLine("date,package,app,seconds,openings")
                rows.forEach {
                    writer.appendLine("${LocalDate.ofEpochDay(it.dateEpochDay)},${cell(it.packageName)}," +
                        "${cell(it.appLabel)},${it.totalForegroundMs / 1000},${it.launchCount}")
                }
            } else {
                val history = JSONArray()
                val blocks = context.getSharedPreferences("interventions", Context.MODE_PRIVATE)
                val unlocks = summaries.getSummariesSince(0).first().associate { it.dateEpochDay to it.unlockCount }
                (days.keys + unlocks.keys).filter { it < today }.sorted().forEach { day ->
                    val apps = JSONArray()
                    val hours = archive.read(day, days[day].orEmpty())
                    days[day].orEmpty().forEach { app ->
                        val row = JSONArray(listOf(app.packageName, app.appLabel, app.totalForegroundMs, app.launchCount))
                        hours?.get(app.packageName)?.let { row.put(JSONArray(it.toList())) }
                        apps.put(row)
                    }
                    val record = JSONObject().put("date", day).put("apps", apps)
                    unlocks[day]?.let { record.put("unlocks", it) }
                    val key = LocalDate.ofEpochDay(day).toString()
                    if (blocks.contains(key)) record.put("blocks", blocks.getInt(key, 0))
                    history.put(record)
                }
                writer.write(JSONObject().put("scaevo", 1).put("days", history)
                    .put("rules", JSONObject(current.ledger.active))
                    .put("dark", preferences.darkModeEnabled.value).toString())
            }
        }
        "Exported ${rows.size} completed app records"
    }

    private fun cell(value: String): String {
        val safe = if (value.trimStart().firstOrNull()?.let { it in "=+-@" } == true) "'$value" else value
        return "\"${safe.replace("\"", "\"\"")}\""
    }

    suspend fun restore(uri: Uri): String = withContext(Dispatchers.IO) {
        val text = checkNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { input ->
            val buffer = CharArray(8192)
            buildString {
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(length + count <= 16_777_216) { "Backup exceeds 16 MiB" }
                    append(buffer, 0, count)
                }
            }
        }
        val json = JSONObject(text)
        require(json.getInt("scaevo") == 1) { "Unsupported backup version" }
        val days = json.getJSONArray("days")
        val today = LocalDate.now().toEpochDay()
        val seen = mutableSetOf<Long>()
        val hourly = mutableMapOf<Long, MutableMap<String, LongArray>>()
        val partial = mutableSetOf<Long>()
        val blocks = mutableMapOf<Long, Int>()
        val validated = (0 until days.length()).map { index ->
            val day = days.getJSONObject(index)
            val date = day.getLong("date")
            require(date in 0L until today && seen.add(date))
            val apps = day.getJSONArray("apps")
            val keys = mutableSetOf<String>()
            val records = (0 until apps.length()).map { n ->
                val item = apps.getJSONArray(n)
                val pkg = item.getString(0)
                require(pkg.matches(Regex("[a-zA-Z0-9_.]+")) && pkg.length <= 255 && keys.add(pkg))
                val ms = item.getLong(2)
                val visits = item.getInt(3)
                require(ms in 1L..90_000_000L && visits in 0..100_000)
                item.optJSONArray(4)?.let { bins ->
                    require(bins.length() == 24)
                    val values = LongArray(24) { bins.getLong(it) }
                    require(values.all { it in 0L..7_200_000L } && values.sum() == ms)
                    hourly.getOrPut(date) { mutableMapOf() }[pkg] = values
                }
                DailyUsageStat(packageName = pkg, appLabel = item.getString(1).take(256),
                    dateEpochDay = date, totalForegroundMs = ms, launchCount = visits)
            }
            val total = records.sumOf { it.totalForegroundMs }
            if (!day.has("unlocks")) partial.add(date)
            val count = day.optInt("unlocks", 0)
            if (day.has("blocks")) {
                val interventions = day.getInt("blocks")
                require(interventions in 0..100_000)
                blocks[date] = interventions
            }
            require(total <= 90_000_000L && count in 0..100_000)
            DailyDeviceSummary(dateEpochDay = date, totalScreenTimeMs = total, unlockCount = count) to records
        }
        val saved = json.getJSONObject("rules")
        val values = saved.keys().asSequence().associateWith { saved.getString(it) }
        val dark = json.getBoolean("dark")
        val fresh = rules.restoreIfEmpty(values)
        if (fresh) preferences.setDarkModeEnabled(dark)
        val added = mutableSetOf<Long>()
        db.withTransaction {
            for ((summary, rows) in validated) {
                val key = summary.dateEpochDay
                if (summaries.getSummaryForDay(key) != null || stats.getStatsForDay(key).isNotEmpty()) continue
                hourly[key]?.let { archive.save(key, it) }
                if (rows.isNotEmpty()) stats.upsertAll(rows)
                if (key !in partial) summaries.upsert(summary)
                added.add(key)
            }
        }
        val history = context.getSharedPreferences("interventions", Context.MODE_PRIVATE)
        val editor = history.edit()
        for (day in added) {
            val key = LocalDate.ofEpochDay(day).toString()
            if (!history.contains(key)) blocks[day]?.let { editor.putInt(key, it) }
        }
        editor.apply()
        "Restored ${added.size} missing days. " + if (fresh) "Settings restored." else "Existing rules kept."
    }
}
