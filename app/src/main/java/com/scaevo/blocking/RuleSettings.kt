package com.scaevo.blocking

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

data class FocusPreset(val name: String, val minutes: Int, val targets: Set<String>) {
    init {
        require(name.isNotBlank() && name.length <= 80 && minutes in 1..1440)
        require(targets.isNotEmpty() && targets.none { it.isBlank() })
    }

    fun encode(): String = JSONObject().put("name", name).put("minutes", minutes)
        .put("targets", JSONArray(targets.toList())).toString()

    companion object {
        fun decode(value: String): FocusPreset {
            val json = JSONObject(value)
            val targets = json.getJSONArray("targets")
            return FocusPreset(json.getString("name"), json.getInt("minutes"),
                (0 until targets.length()).map { targets.getString(it) }.toSet())
        }
    }
}

fun WindowRule.encode(): String =
    listOf(target, weekdays.sorted().joinToString(","), startMinute, endMinute).joinToString("|")

fun decodeWindow(value: String): WindowRule {
    val parts = value.split('|')
    require(parts.size == 4 && parts[0].isNotBlank())
    return WindowRule(parts[0], parts[1].split(',').map(String::toInt).toSet(),
        parts[2].toInt(), parts[3].toInt())
}

fun Map<String, String>.section(prefix: String): Map<String, String> =
    filterKeys { it.startsWith("$prefix:") }.mapKeys { it.key.substringAfter(':') }

data class RuleSettings(
    val ledger: RuleLedger = RuleLedger(),
    val focus: FocusSession? = null,
    val offsets: Map<String, Long> = emptyMap(),
    val offsetDay: Long = 0,
    val seeded: Boolean = false,
    val revision: Long = 0
) {
    val names by lazy { ledger.active.section("name") }
    val icons by lazy {
        names.mapValues { (id, name) -> ledger.active["icon:$id"] ?: defaultSymbol(id, name) }
    }
    val presets by lazy { ledger.active.section("preset").mapValues { FocusPreset.decode(it.value) } }

    private val basePolicy by lazy { with(ledger.active) {
        BudgetPolicy(
            categories = section("category"),
            excluded = section("exclude").filterValues { it == "1" }.keys,
            limits = section("limit").mapValues { it.value.toInt() },
            schedules = section("window").values.map(::decodeWindow),
            focus = focus,
            relaxTargets = section("relax").filterValues { it == "1" }.keys
        )
    } }
    private val policyWithOffsets by lazy { basePolicy.copy(spentFloors = offsets) }

    fun policy(date: LocalDate = LocalDate.now()): BudgetPolicy =
        if (offsets.isNotEmpty() && date.toEpochDay() == offsetDay) policyWithOffsets else basePolicy

    fun encode(): String {
        val queued = JSONObject()
        ledger.pending.forEach { (key, edit) ->
            queued.put(key, JSONObject().put("due", edit.dueMs).put("value", edit.value))
        }
        val json = JSONObject().put("version", 1).put("active", JSONObject(ledger.active))
            .put("queued", queued).put("offsets", JSONObject(offsets))
            .put("day", offsetDay).put("seeded", seeded).put("revision", revision)
        focus?.let {
            json.put("session", FocusPreset(it.name, 1, it.targets).encode()).put("until", it.untilMs)
        }
        return json.toString()
    }

    companion object {
        fun decode(text: String): RuleSettings {
            val json = JSONObject(text)
            require(json.getInt("version") == 1)
            val active = json.getJSONObject("active")
            val queued = json.getJSONObject("queued")
            val offsets = json.getJSONObject("offsets")
            val pending = queued.keys().asSequence().associateWith { key ->
                val item = queued.getJSONObject(key)
                PendingEdit(if (item.has("value")) item.getString("value") else null, item.getLong("due"))
            }
            val focus = if (json.has("session")) {
                val preset = FocusPreset.decode(json.getString("session"))
                FocusSession(preset.name, preset.targets, json.getLong("until"))
            } else null
            return RuleSettings(
                RuleLedger(active.keys().asSequence().associateWith(active::getString), pending),
                focus, offsets.keys().asSequence().associateWith(offsets::getLong),
                json.getLong("day"), json.getBoolean("seeded"), json.optLong("revision", 0)
            )
        }
    }
}
