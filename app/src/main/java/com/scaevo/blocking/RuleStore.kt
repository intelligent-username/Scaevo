package com.scaevo.blocking

import android.content.Context
import com.scaevo.data.repository.BlocklistRepository
import com.scaevo.data.usage.UsageStatsHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RuleStore @Inject constructor(
    @ApplicationContext context: Context,
    private val legacy: BlocklistRepository,
    private val usage: UsageStatsHelper
) {
    private val prefs = context.getSharedPreferences("scaevo_policy", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val mutable = MutableStateFlow(
        prefs.getString("rules", null)?.let(RuleSettings::decode) ?: RuleSettings()
    )
    val state = mutable.asStateFlow()

    suspend fun refresh() = change { state, _ -> state }

    suspend fun edit(key: String, value: String?) = editAll(mapOf(key to value))

    suspend fun restoreIfEmpty(values: Map<String, String>): Boolean {
        var restored = false
        change { current, now ->
            if (current.ledger.active.isNotEmpty() || current.ledger.pending.isNotEmpty() ||
                current.focus != null || current.policy().spentFloors.isNotEmpty()) return@change current
            values.forEach { (key, value) ->
                validate(key, value)
                RuleLedger().edit(key, value, now)
            }
            val names = values.section("name")
            require(names.keys.all { it.startsWith("@") })
            require(values.section("category").values.all { it in names })
            require(values.section("limit").keys.all { !it.startsWith("@") || it in names })
            restored = true
            current.copy(ledger = RuleLedger(values))
        }
        return restored
    }

    suspend fun editAll(changes: Map<String, String?>) = change { current, now ->
        val ledger = changes.entries.fold(current.ledger) { rules, (key, value) ->
            validate(key, value)
            val old = rules.active[key]
            val extendsRestriction = when {
                old == null || value == null -> false
                key.startsWith("window:") -> decodeWindow(value).covers(decodeWindow(old))
                key.startsWith("preset:") -> {
                    val previous = FocusPreset.decode(old)
                    val next = FocusPreset.decode(value)
                    next.minutes >= previous.minutes && next.targets.containsAll(previous.targets)
                }
                else -> false
            }
            rules.edit(key, value, now, extendsRestriction)
        }
        current.copy(ledger = ledger)
    }

    suspend fun cancel(key: String) = change { current, _ ->
        current.copy(ledger = current.ledger.cancel(key))
    }

    suspend fun startFocus(id: String) = change { current, now ->
        val preset = current.presets.getValue(id)
        val active = current.focus
        require(active == null || active.untilMs <= now)
        // Freeze category membership too, so a later reclassification cannot end focus.
        val members = current.policy().categories.filterValues { it in preset.targets }.keys
        current.copy(focus = FocusSession(preset.name, preset.targets + members,
            now + preset.minutes * 60_000L))
    }

    private suspend fun change(transform: (RuleSettings, Long) -> RuleSettings): RuleSettings =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val original = mutable.value
                val now = System.currentTimeMillis()
                val current = if (original.seeded) original else {
                    val limits = legacy.getAllBlockedApps().first().filter { it.isEnabled }
                        .associate { "limit:${it.packageName}" to (it.dailyLimitMinutes ?: 0).toString() }
                    original.copy(ledger = RuleLedger(limits + original.ledger.active), seeded = true)
                }
                val ready = current.copy(
                    ledger = current.ledger.effective(now),
                    focus = current.focus?.takeIf { it.untilMs > now }
                )
                val updated = preserveConsumption(current, transform(ready, now))
                if (updated != original) {
                    check(prefs.edit().putString("rules", updated.encode()).commit())
                    mutable.value = updated
                }
                updated
            }
        }

    private fun preserveConsumption(before: RuleSettings, after: RuleSettings): RuleSettings {
        if (before.ledger.active === after.ledger.active) return after
        val zone = ZoneId.systemDefault()
        val date = LocalDate.now(zone)
        val old = before.policy(date)
        val new = after.policy(date)
        val removed = old.categories.filter { (pkg, group) ->
            pkg !in old.excluded && (new.categories[pkg] != group || pkg in new.excluded)
        }
        if (removed.isEmpty() && old.spentFloors.isEmpty()) return after
        val offsets = old.spentFloors.toMutableMap()
        if (removed.isNotEmpty()) {
            val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val day = checkNotNull(usage.snapshot(start, System.currentTimeMillis(), zone = zone)?.takeIf { it.hasEvents }) {
                "Usage access is required to preserve today's shared budgets."
            }
            removed.forEach { (pkg, group) ->
                val used = day.byPackage[pkg]?.sum() ?: 0L
                offsets[group] = (offsets[group] ?: 0L) + used
                offsets["$group:$pkg"] = used
            }
        }
        // Rejoining restores the actual package counter, not a second copy of it.
        new.categories.forEach { (pkg, group) ->
            if (pkg !in new.excluded) {
                val credit = offsets.remove("$group:$pkg") ?: 0L
                if (credit > 0) offsets[group] = (offsets[group] ?: 0L) - credit
            }
        }
        return after.copy(offsets = offsets, offsetDay = date.toEpochDay())
    }

    private fun validate(key: String, value: String?) {
        require(key.length in 1..300)
        if (key != "delay") require(key.substringAfter(':', "").matches(Regex("@?[A-Za-z0-9_.-]+")))
        when (key.substringBefore(':')) {
            "delay" -> require(key == "delay")
            "limit" -> require(key.substringAfter(':', "").isNotBlank())
            "name" -> require(value == null || value.isNotBlank() && value.length <= 60)
            "category" -> require(value == null || value.startsWith("@"))
            "exclude", "protect" -> require(value == null || value in setOf("0", "1"))
            "preset" -> value?.let(FocusPreset::decode)
            "window" -> value?.let(::decodeWindow)
            else -> error("Unknown rule type")
        }
    }
}
