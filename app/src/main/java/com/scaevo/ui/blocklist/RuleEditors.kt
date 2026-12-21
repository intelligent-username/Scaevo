package com.scaevo.ui.blocklist

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.scaevo.blocking.*
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

@Composable
internal fun RuleEditor(
    editor: String, settings: RuleSettings, apps: Map<String, String>,
    close: () -> Unit, save: (Map<String, String?>) -> Unit, suggested: List<String> = emptyList()
) {
    val kind = editor.substringBefore(':')
    val id = editor.substringAfter(':', "")
    val policy = settings.policy()
    val targetNames = settings.names + apps
    val focus = kind == "preset"
    val window = kind == "window"
    val category = kind == "name"
    val members = kind == "members"
    val preset = settings.presets[id]
    val schedule = settings.ledger.active[editor]?.takeIf { window }?.let(::decodeWindow)
    val initial = policy.limits[id]
    var mode by rememberSaveable(editor) { mutableStateOf(when (initial) {
        null -> "None"; 0 -> "Block"; else -> "Daily"
    }) }
    var title by rememberSaveable(editor) { mutableStateOf(preset?.name ?: settings.names[id].orEmpty()) }
    var minutes by rememberSaveable(editor) {
        mutableStateOf((preset?.minutes ?: initial?.takeIf { it > 0 } ?: 30).toString())
    }
    var excluded by rememberSaveable(editor) { mutableStateOf(id in policy.excluded) }
    var group by rememberSaveable(editor) { mutableStateOf(policy.categories[id]) }
    var selected by rememberSaveable(editor) {
        mutableStateOf(preset?.targets?.toList() ?: listOfNotNull(schedule?.target))
    }
    var days by rememberSaveable(editor) {
        mutableStateOf(schedule?.weekdays?.toList() ?: (1..5).toList())
    }
    var start by rememberSaveable(editor) { mutableIntStateOf(schedule?.startMinute ?: 540) }
    var end by rememberSaveable(editor) { mutableIntStateOf(schedule?.endMinute ?: 1020) }
    var memberSelection by rememberSaveable(editor) {
        mutableStateOf(policy.categories.filterValues { it == id }.keys.toList() + suggested)
    }
    var moveDraft by remember(editor) { mutableStateOf<Map<String, String?>?>(null) }
    val validMinutes = (minutes.toIntOrNull() ?: 0) in 1..1440
    val valid = when {
        focus -> title.isNotBlank() && validMinutes && selected.isNotEmpty()
        window -> days.isNotEmpty() && selected.isNotEmpty()
        category || members -> title.trim().isNotEmpty() && title.trim().length <= 60
        else -> mode != "Daily" || validMinutes
    }
    val heading = when {
        focus -> "Focus preset"
        window -> "Block window"
        category -> "Category"
        members -> settings.names[id] ?: id
        else -> targetNames[id] ?: id
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(heading) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (category || members || focus) {
                    OutlinedTextField(title, { title = it.take(60) }, singleLine = true, label = { Text("Name") },
                        isError = (category || members) && title.trim().isEmpty(),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
                }
                if (members) {
                    if (suggested.isNotEmpty()) Text("Review the suggested Finance apps before saving.")
                    TargetPicker(emptyMap(), apps, memberSelection.toSet(), false) {
                        memberSelection = it.toList()
                    }
                }
                if (!category && !members && !focus && !window) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("None", "Daily", "Block").forEach {
                            FilterChip(mode == it, { mode = it }, { Text(it) })
                        }
                    }
                    if (mode == "Block") Text("Always blocked", color = MaterialTheme.colorScheme.error)
                }
                if (focus || mode == "Daily" && !category && !members && !window) {
                    OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(4) },
                        singleLine = true, label = { Text("Minutes (1–1440)") },
                        isError = !validMinutes,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                if (kind == "limit" && !id.startsWith("@")) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Exclude from reports and timed budgets", Modifier.weight(1f))
                        Switch(excluded, { excluded = it }, Modifier.semantics { contentDescription = "Exclude from reports and budgets" })
                    }
                    Text("Category", style = MaterialTheme.typography.titleSmall)
                    (mapOf("" to "Unassigned") + settings.names).forEach { (key, label) ->
                        Choice(label, group.orEmpty() == key) { group = key.takeIf { it.isNotEmpty() } }
                    }
                }
                if (window) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TimeField("From", start) { start = it }
                        TimeField("Until", end) { end = it }
                    }
                    if (end <= start) Text("Ends the following day")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        (1..7).forEach { day ->
                            FilterChip(day in days, { days = if (day in days) days - day else days + day },
                                { Text(DayOfWeek.of(day).getDisplayName(TextStyle.SHORT, Locale.getDefault())) })
                        }
                    }
                }
                if (focus || window) {
                    TargetPicker(settings.names, apps, selected.toSet(), window) { selected = it.toList() }
                }
                if (settings.ledger.delayDays > 0) Text("Protected changes wait ${settings.ledger.delayDays * 24} hours")
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val key = id.ifBlank { (if (category) "@" else "") + UUID.randomUUID() }
                val edits = mutableMapOf<String, String?>()
                when {
                    members -> {
                        memberEdits(id, apps, policy.categories, memberSelection.toSet()).let(edits::putAll)
                        if (title.trim() != settings.names[id]) edits["name:$id"] = displayName(title)
                    }
                    category -> edits["name:$key"] = displayName(title)
                    focus -> edits["preset:$key"] = FocusPreset(displayName(title), minutes.toInt(), selected.toSet()).encode()
                    window -> edits["window:$key"] = WindowRule(selected.first(), days.toSet(), start, end).encode()
                    else -> {
                        val cap = when (mode) { "None" -> null; "Block" -> "0"; else -> minutes.toInt().toString() }
                        if (cap != initial?.toString()) edits[editor] = cap
                        if (!id.startsWith("@")) {
                            if (group != policy.categories[id]) edits["category:$id"] = group
                            if (excluded != (id in policy.excluded)) edits["exclude:$id"] = if (excluded) "1" else null
                        }
                    }
                }
                if (edits.keys.any { it.startsWith("category:") && it.substringAfter(':') in policy.categories }) {
                    moveDraft = edits
                } else {
                    if (edits.isNotEmpty()) save(edits)
                    close()
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } }
    )
    moveDraft?.let { changes -> AlertDialog(
        onDismissRequest = { moveDraft = null },
        title = { Text("Change category membership?") },
        text = { Text("Existing assignments will change. Protected moves may be scheduled.") },
        confirmButton = { TextButton(onClick = {
            save(changes)
            moveDraft = null
            close()
        }) { Text("Move") } },
        dismissButton = { TextButton(onClick = { moveDraft = null }) { Text("Cancel") } }
    ) }
}

private fun memberEdits(id: String, apps: Map<String, String>, categories: Map<String, String>,
                        selected: Set<String>): Map<String, String?> =
    apps.keys.mapNotNull { pkg ->
        val old = categories[pkg]
        val next = if (pkg in selected) id else if (old == id) null else old
        if (next != old) "category:$pkg" to next else null
    }.toMap()

@Composable
private fun Choice(label: String, selected: Boolean, select: () -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(selected, role = Role.Checkbox) { select() }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(selected, null)
        Text(label, Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun TimeField(label: String, value: Int, set: (Int) -> Unit) {
    val context = LocalContext.current
    OutlinedButton(onClick = {
        TimePickerDialog(context, { _, h, m -> set(h * 60 + m) },
            value / 60, value % 60, DateFormat.is24HourFormat(context)).show()
    }) { Text("$label ${LocalTime.ofSecondOfDay(value * 60L)}") }
}
