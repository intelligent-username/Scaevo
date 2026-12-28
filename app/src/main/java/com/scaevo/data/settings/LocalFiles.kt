package com.scaevo.data.settings

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import androidx.room.withTransaction
import com.scaevo.blocking.RuleStore
import com.scaevo.data.usage.HourArchive
import com.scaevo.data.db.AppDatabase
import com.scaevo.data.db.entity.DailyDeviceSummary
import com.scaevo.data.db.entity.DailyUsageStat
import com.scaevo.focus.BankStore
import com.scaevo.focus.CreditMergeResult
import com.scaevo.focus.estimateCreditBalance
import com.scaevo.focus.freshDestination
import com.scaevo.focus.requestedBackupCredit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import javax.inject.Inject

data class ImportPreview(
    val days: Int, val hasCredit: Boolean, val importedCreditMs: Long?,
    val currentBalanceMs: Long, val estimatedBalanceMs: Long, val estimatedFresh: Boolean
)
data class PendingCreditConfirmation(
    val importedMs: Long, val rulesFresh: Boolean, val currentBalanceMs: Long, val estimatedBalanceMs: Long
)
data class RestoreOutcome(val message: String, val pendingCredit: PendingCreditConfirmation? = null)

private data class ParsedBackup(
    val days: List<Pair<DailyDeviceSummary, List<DailyUsageStat>>>,
    val hourly: Map<Long, Map<String, LongArray>>, val partial: Set<Long>, val blocks: Map<Long, Int>,
    val values: Map<String, String>, val appearance: Appearance, val creditMs: Long?
)

class LocalFiles @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val rules: RuleStore,
    private val archive: HourArchive,
    private val preferences: UserSettingsRepository,
    private val bank: BankStore
) {
    private val stats get() = db.dailyUsageStatDao()
    private val summaries get() = db.dailyDeviceSummaryDao()

    suspend fun export(uri: Uri): String = withContext(Dispatchers.IO) {
        val current = rules.refresh()
        val excluded = current.policy().excluded
        val today = LocalDate.now().toEpochDay()
        val rows = stats.getStatsSince(0).first().filter { it.dateEpochDay < today && it.packageName !in excluded }
        val days = rows.groupBy { it.dateEpochDay }
        val credit = bank.creditSnapshot().state.balanceMs
        val output = checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
        output.bufferedWriter().use { writer ->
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
                val appearance = preferences.appearance.value
                val systemDark = context.resources.configuration.uiMode and
                    Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                writer.write(JSONObject().put("scaevo", 1).put("days", history)
                    .put(CREDIT_FIELD, credit)
                    .put("rules", JSONObject(current.ledger.active))
                    .put("dark", appearance.mode.isDark(systemDark))
                    .put("appearance", appearanceJson(appearance)).toString())
        }
        "Exported ${rows.size} completed app records"
    }

    suspend fun previewImport(uri: Uri): ImportPreview = withContext(Dispatchers.IO) {
        val parsed = parseBackup(uri)
        val snapshot = bank.creditSnapshot()
        val current = snapshot.state.balanceMs
        val imported = parsed.creditMs
        val fresh = imported != null && freshDestination(rules.freshForRestore(), snapshot.untouched)
        val estimated = imported?.let { estimateCreditBalance(it, current, fresh) } ?: current
        ImportPreview(parsed.days.size, imported != null, imported, current, estimated, fresh)
    }

    suspend fun restore(
        uri: Uri, importCredits: Boolean = true, expectedBalanceMs: Long? = null
    ): RestoreOutcome = withContext(Dispatchers.IO) {
        val parsed = parseBackup(uri)
        val fresh = rules.restoreIfEmpty(parsed.values)
        if (fresh) preferences.setAppearance(parsed.appearance)
        val added = restoreDays(parsed)
        val base = "Restored ${added.size} missing days. " +
            if (fresh) "Settings restored." else "Existing rules kept."
        restoreCredit(parsed.creditMs, importCredits, expectedBalanceMs, fresh, base)
    }

    suspend fun applyCredit(importedMs: Long, rulesFresh: Boolean, expectedBalanceMs: Long): CreditMergeResult =
        bank.mergeCreditIfUnchanged(importedMs, rulesFresh, expectedBalanceMs)

    private suspend fun restoreCredit(
        credit: Long?, selected: Boolean, expectedBalanceMs: Long?, fresh: Boolean, base: String
    ): RestoreOutcome {
        val requested = requestedBackupCredit(credit, selected)
            ?: return RestoreOutcome(base + if (credit != null && !selected) " Credit was not imported." else "")
        return try {
            val expected = expectedBalanceMs ?: run {
                val snapshot = bank.creditSnapshot()
                estimateCreditBalance(requested, snapshot.state.balanceMs, freshDestination(fresh, snapshot.untouched))
            }
            when (val result = bank.mergeCreditIfUnchanged(requested, fresh, expected)) {
                is CreditMergeResult.Applied -> RestoreOutcome("$base Credit restored.")
                is CreditMergeResult.Changed -> RestoreOutcome(
                    "$base Balance changed; credit awaits confirmation before applying.",
                    PendingCreditConfirmation(requested, fresh, result.current.balanceMs, result.estimatedBalanceMs)
                )
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            RestoreOutcome("$base Credit was not imported: ${failure.message ?: "unknown error"}.")
        }
    }

    private fun parseBackup(uri: Uri): ParsedBackup {
        val data = checkNotNull(context.contentResolver.openInputStream(uri)).use {
            validateBackup(it, LocalDate.now().toEpochDay())
        }
        val hourly = mutableMapOf<Long, Map<String, LongArray>>()
        val partial = mutableSetOf<Long>()
        val blocks = mutableMapOf<Long, Int>()
        val validated = data.days.map { day ->
            val date = day.date
            val hours = mutableMapOf<String, LongArray>()
            val records = day.apps.map { row ->
                row.bins?.let { hours[row.pkg] = it }
                DailyUsageStat(packageName = row.pkg, appLabel = row.label,
                    dateEpochDay = date, totalForegroundMs = row.ms, launchCount = row.visits)
            }
            if (hours.isNotEmpty()) hourly[date] = hours
            if (day.unlocks == null) partial.add(date)
            day.blocks?.let { blocks[date] = it }
            DailyDeviceSummary(dateEpochDay = date, totalScreenTimeMs = day.apps.sumOf { it.ms },
                unlockCount = day.unlocks ?: 0) to records
        }
        return ParsedBackup(validated, hourly, partial, blocks, data.rules, data.appearance, data.credit)
    }

    private suspend fun restoreDays(parsed: ParsedBackup): Set<Long> {
        val added = mutableSetOf<Long>()
        db.withTransaction {
            for ((summary, rows) in parsed.days) {
                val key = summary.dateEpochDay
                if (summaries.getSummaryForDay(key) != null || stats.getStatsForDay(key).isNotEmpty()) continue
                parsed.hourly[key]?.let { archive.save(key, it) }
                if (rows.isNotEmpty()) stats.upsertAll(rows)
                if (key !in parsed.partial) summaries.upsert(summary)
                added.add(key)
            }
        }
        val history = context.getSharedPreferences("interventions", Context.MODE_PRIVATE)
        val editor = history.edit()
        for (day in added) {
            val key = LocalDate.ofEpochDay(day).toString()
            if (!history.contains(key)) parsed.blocks[day]?.let { editor.putInt(key, it) }
        }
        editor.apply()
        return added
    }

    private fun appearanceJson(value: Appearance): JSONObject = JSONObject()
        .put("mode", value.mode.name).put("palette", value.palette.name)
        .put("graph", value.graph.name).put("density", value.density.name)
        .put("reducedMotion", value.reducedMotion).put("weeklyLaunch", value.weeklyLaunch)
        .put("mondayStart", value.mondayStart).put("showAppNames", value.showAppNames)
        .put("listCategories", value.listCategories)

}
