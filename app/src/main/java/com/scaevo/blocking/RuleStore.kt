package com.scaevo.blocking

import android.content.Context
import android.os.SystemClock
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
    @ApplicationContext private val context: Context,
    private val legacy: BlocklistRepository,
    private val usage: UsageStatsHelper
) {
    private val prefs = context.getSharedPreferences("scaevo_policy", Context.MODE_PRIVATE)
    private val self = context.packageName
    private val starters = starterRules(self)
    private val evidence = BudgetEvidence(context, usage)
    private val lock = Mutex()
    private val mutable = MutableStateFlow(
        prefs.getString("rules", null)?.let(RuleSettings::decode) ?: RuleSettings()
    )
    val state = mutable.asStateFlow()
    private val undoMutable = MutableStateFlow<ProtectionUndo?>(null)
    val undo = undoMutable.asStateFlow()
    private var receipt: UndoReceipt? = null
    private var revision = 0L
    private var nextReceipt = 0L

    private fun initializeCategories(state: RuleSettings): RuleSettings {
        val ledger = state.ledger
        if (ledger.active.isEmpty() && ledger.pending.isEmpty() && state.revision == 0L) {
            return state.copy(ledger = RuleLedger(starters))
        }
        val key = "category:$self"
        if (key in ledger.active || key in ledger.pending || self in state.policy().excluded) return state
        val existing = state.names.entries.firstOrNull { it.value.equals("Productivity", true) }?.key
        val id = existing ?: generateSequence(1) { it + 1 }
            .map { if (it == 1) "@autoProductivity" else "@autoProductivity$it" }
            .first { it !in state.names }
        val names = if (existing == null) mapOf("name:$id" to "Productivity") else emptyMap()
        return state.copy(ledger = ledger.copy(active = ledger.active + names + (key to id)))
    }

    suspend fun refresh() = change(notifyWidgets = false) { state, _ -> state }

    suspend fun budgetHistory(from: LocalDate, through: LocalDate): Map<LocalDate, List<BudgetOutcome>> =
        evidence.history(from, through)

    suspend fun edit(key: String, value: String?) = editAll(mapOf(key to value))

    suspend fun applySuggestions(suggestions: Map<String, String>): RuleSettings = change { current, now ->
        var ledger = current.ledger
        val occupied = (ledger.active.keys + ledger.pending.keys).map { it.substringAfter(':') }.toMutableSet()
        suggestions.toSortedMap().forEach { (pkg, rawTitle) ->
            val key = "category:$pkg"
            if (key !in ledger.active && key !in ledger.pending) {
                val title = displayName(rawTitle)
                require(title.isNotBlank() && title.length <= 60)
                var id = ledger.active.section("name").entries.firstOrNull {
                    it.value.equals(title, ignoreCase = true)
                }?.key
                if (id == null) {
                    val base = "@auto" + title.filter { it.isLetterOrDigit() }.ifEmpty { "Group" }
                    id = base
                    var suffix = 2
                    while (id in occupied) id = "$base${suffix++}"
                    validate("name:$id", title)
                    ledger = ledger.edit("name:$id", title, now)
                    occupied.add(id)
                }
                validate(key, id)
                ledger = ledger.edit(key, id, now)
            }
        }
        current.copy(ledger = ledger)
    }

    suspend fun editProtection(key: String, value: String): RuleSettings {
        require(key in setOf("delay", "protect:category", "protect:focus", "protect:exclude"))
        var before: String? = null
        var previousPending = emptyMap<String, PendingEdit>()
        var eligible = false
        return change(onCommitted = { updated ->
            if (eligible && updated.ledger.active[key] == value && key !in updated.ledger.pending) {
                val token = ProtectionUndo(++nextReceipt, key, SystemClock.elapsedRealtime() + 30_000L)
                receipt = UndoReceipt(token, before, value, revision, previousPending, updated.ledger.pending)
                undoMutable.value = token
            }
        }) { current, now ->
            validate(key, value)
            before = current.ledger.active[key]
            previousPending = current.ledger.pending
            eligible = key !in current.ledger.pending && if (key == "delay") {
                value.toInt() > (before?.toInt() ?: 0)
            } else value == "1" && before != "1"
            current.copy(ledger = current.ledger.edit(key, value, now))
        }
    }

    suspend fun undoProtection(id: Long): Boolean {
        var undone = false
        change { current, _ ->
            val saved = receipt
            if (saved == null || !saved.permits(id, SystemClock.elapsedRealtime(), revision, current.ledger)) {
                if (saved != null && SystemClock.elapsedRealtime() >= saved.token.untilElapsedMs) clearUndo()
                return@change current
            }
            val values = current.ledger.active.toMutableMap()
            if (saved.before == null) values.remove(saved.token.key) else values[saved.token.key] = saved.before
            undone = true
            current.copy(ledger = current.ledger.copy(active = values, pending = saved.pendingBefore))
        }
        return undone
    }

    private fun clearUndo() {
        receipt = null
        undoMutable.value = null
    }

    private fun checkReferences(ledger: RuleLedger) {
        val names = ledger.active.section("name").keys
        fun checkTarget(id: String) {
            require(!id.startsWith('@') || id in names) {
                "Remove category members, limits, schedules, preset and Relax references first."
            }
        }
        fun reference(key: String, value: String) {
            when (key.substringBefore(':')) {
                "category" -> checkTarget(value)
                "limit", "relax", "icon" -> checkTarget(key.substringAfter(':'))
                "window" -> checkTarget(decodeWindow(value).target)
                "preset" -> FocusPreset.decode(value).targets.forEach(::checkTarget)
            }
        }
        ledger.active.forEach { (key, value) -> reference(key, value) }
        ledger.pending.forEach { (key, edit) -> edit.value?.let { reference(key, it) } }
    }

    private fun RuleSettings.canRestoreRules(): Boolean =
        (ledger.active.isEmpty() || revision <= 1L && ledger.active == starters) &&
            ledger.pending.isEmpty() && focus == null && policy().spentFloors.isEmpty()

    fun freshForRestore(): Boolean = state.value.canRestoreRules()

    suspend fun restoreIfEmpty(values: Map<String, String>): Boolean {
        var restored = false
        change(restoring = true) { current, now ->
            if (!current.canRestoreRules()) return@change current
            values.forEach { (key, value) ->
                validate(key, value)
                RuleLedger().edit(key, value, now)
            }
            val names = values.section("name")
            require(names.keys.all { it.startsWith("@") })
            checkReferences(RuleLedger(values))
            restored = true
            current.copy(ledger = RuleLedger(values))
        }
        return restored
    }

    suspend fun editAll(changes: Map<String, String?>) = change { current, now ->
        val edits = changes.toMutableMap()
        changes.forEach { (key, value) ->
            if (key.startsWith("name:") && value == null) edits["icon:${key.substringAfter(':')}"] = null
        }
        val ledger = edits.entries.fold(current.ledger) { rules, (key, value) ->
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
        if (changes.keys.any { it.startsWith("name:") && changes[it] == null }) checkReferences(ledger)
        val names = ledger.active.section("name")
        changes.forEach { (key, value) ->
            if (value != null && key.startsWith("relax:@")) require(key.substringAfter(':') in names)
            if (value != null && key.startsWith("category:")) require(value in names)
            if (value != null && key.startsWith("icon:")) require(key.substringAfter(':') in names)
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

    private suspend fun change(
        onCommitted: (RuleSettings) -> Unit = {},
        restoring: Boolean = false,
        notifyWidgets: Boolean = true,
        transform: (RuleSettings, Long) -> RuleSettings
    ): RuleSettings =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val original = mutable.value
                val now = System.currentTimeMillis()
                val current = if (original.seeded) original else {
                    val limits = legacy.getAllBlockedApps().first().filter { it.isEnabled }
                        .associate { "limit:${it.packageName}" to (it.dailyLimitMinutes ?: 0).toString() }
                    original.copy(ledger = RuleLedger(limits + original.ledger.active), seeded = true)
                }
                val initial = current.copy(
                    ledger = current.ledger.effective(now),
                    focus = current.focus?.takeIf { it.untilMs > now }
                )
                val seedCategories = !prefs.getBoolean("category_defaults_v1", false)
                val ready = if (seedCategories) initializeCategories(initial) else initial
                if (invalidatesUndo(current.ledger, ready.ledger) || current.focus != ready.focus) clearUndo()
                val transformed = transform(ready, now)
                // Replacing pristine defaults is not a member move in an existing shared budget.
                val proposed = if (restoring && current.canRestoreRules()) transformed
                else preserveConsumption(current, transformed)
                val updated = if (proposed != original) proposed.copy(revision = original.revision + 1) else original
                if (updated != original || seedCategories) {
                    check(prefs.edit().putString("rules", updated.encode())
                        .putBoolean("category_defaults_v1", true).commit())
                }
                if (updated != original) {
                    revision++
                    clearUndo()
                    mutable.value = updated
                    onCommitted(updated)
                    if (notifyWidgets) com.scaevo.worker.WidgetRefreshWorker.refresh(context)
                }
                evidence.submit(EvidenceObservation(updated, now, SystemClock.elapsedRealtime(), ZoneId.systemDefault()))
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
            "icon" -> require(key.startsWith("icon:@") && (value == null || value in categorySymbols))
            "category" -> require(value == null || value.startsWith("@"))
            "exclude", "protect" -> require(value == null || value in setOf("0", "1"))
            "relax" -> require(value == null || value == "1")
            "preset" -> value?.let(FocusPreset::decode)
            "window" -> value?.let(::decodeWindow)
            else -> error("Unknown rule type")
        }
    }
}
