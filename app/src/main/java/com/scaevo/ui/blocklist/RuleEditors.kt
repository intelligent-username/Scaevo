package com.scaevo.ui.blocklist

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.scaevo.blocking.*
import com.scaevo.ui.components.CategoryIcon
import com.scaevo.ui.theme.seriesColor
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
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
    val category = kind == "name" || kind == "finance"
    val members = kind == "members" || category
    val self = LocalContext.current.packageName
    val preset = settings.presets[id]
    val schedule = settings.ledger.active[editor]?.takeIf { window }?.let(::decodeWindow)
    val initial = policy.limits[id]
    var mode by rememberSaveable(editor) { mutableStateOf(when (initial) {
        null -> "None"; 0 -> "Block"; else -> "Daily"
    }) }
    var title by rememberSaveable(editor) {
        mutableStateOf(if (kind == "finance") "Finance" else preset?.name ?: settings.names[id].orEmpty())
    }
    var symbol by rememberSaveable(editor) {
        mutableStateOf(if (kind == "finance") "Wallet" else settings.icons[id])
    }
    var choosingIcon by rememberSaveable(editor) { mutableStateOf(kind == "name") }
    var minutes by rememberSaveable(editor) {
        mutableStateOf(if (members) initial?.toString().orEmpty()
            else (preset?.minutes ?: initial?.takeIf { it > 0 } ?: 30).toString())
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
    val validLimit = minutes.isEmpty() || (minutes.toIntOrNull() ?: -1) in 0..1440
    val valid = when {
        focus -> title.isNotBlank() && displayName(title).length <= 80 && validMinutes && selected.isNotEmpty()
        window -> days.isNotEmpty() && selected.size == 1 &&
            schedule != WindowRule(selected.single(), days.toSet(), start, end)
        members -> title.isNotBlank() && displayName(title).length <= 60 && symbol != null && validLimit
        else -> mode != "Daily" || validMinutes
    }
    val heading = when {
        focus -> "Focus preset"
        window -> if (schedule == null) "New schedule" else "Edit schedule"
        category -> "New category"
        members -> "Select apps"
        else -> targetNames[id] ?: id
    }
    AlertDialog(
        onDismissRequest = close,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(heading, Modifier.weight(1f))
                if (members && symbol != null) IconButton(onClick = { choosingIcon = !choosingIcon },
                    modifier = Modifier.semantics { contentDescription = "Change icon: $symbol" }) {
                    CategoryIcon(symbol, tint = if (category) MaterialTheme.colorScheme.primary else seriesColor(id))
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (members || focus) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(title, { title = it.take(if (focus) 80 else 60) },
                            Modifier.weight(EditorNameWeight), singleLine = true, label = { Text("Name") },
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
                        OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(4) },
                            Modifier.weight(1f), singleLine = true,
                            label = { Text(if (focus) "Minutes" else "Limit (min)", style = MaterialTheme.typography.bodySmall) },
                            isError = if (focus) !validMinutes else !validLimit,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                }
                if (members) {
                    if (choosingIcon) {
                        Text("Choose an icon", style = MaterialTheme.typography.titleSmall)
                        LazyVerticalGrid(GridCells.Adaptive(48.dp), Modifier.heightIn(max = 240.dp)) {
                            items(categorySymbols, key = { it }) { option ->
                                FilledTonalIconToggleButton(checked = symbol == option, onCheckedChange = {
                                    symbol = option
                                    choosingIcon = false
                                }, modifier = Modifier.semantics { contentDescription = option }) {
                                    CategoryIcon(option, tint = LocalContentColor.current)
                                }
                            }
                        }
                    }
                    TargetPicker(emptyMap(), apps, memberSelection.toSet(), false, settings.icons,
                        filterSelection = true, hint = when {
                            minutes.isEmpty() -> "No daily limit. Enter 1–1440 minutes or 0 to always block."
                            minutes.toIntOrNull() == 0 -> "Always blocked. Clear the limit to remove the block."
                            !validMinutes -> "Use 1–1440 minutes, 0 to block or leave blank."
                            else -> "Daily limit. Clear for no limit or enter 0 to always block."
                        } + if (suggested.isNotEmpty()) "\nReview the suggested Finance apps before saving." else "") {
                        memberSelection = it.toList()
                    }
                }
                if (kind == "limit" && id == self) {
                    Text("Scaevo tracks its own usage but stays accessible so you can manage restrictions.")
                } else if (kind == "limit") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("None", "Daily", "Block").forEach {
                            FilterChip(mode == it, { mode = it }, { Text(it) })
                        }
                    }
                    if (mode == "Block") Text("Always blocked", color = MaterialTheme.colorScheme.error)
                }
                if (mode == "Daily" && kind == "limit" && id != self) {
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
                        Choice(label, group.orEmpty() == key, key, settings.icons[key]) {
                            group = key.takeIf { it.isNotEmpty() }
                        }
                    }
                }
                if (window) {
                    if (LocalDensity.current.fontScale > 1.4f) {
                        TimeField("From", start, Modifier.fillMaxWidth()) { start = it }
                        TimeField("Until", end, Modifier.fillMaxWidth()) { end = it }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TimeField("From", start, Modifier.weight(1f)) { start = it }
                            TimeField("Until", end, Modifier.weight(1f)) { end = it }
                        }
                    }
                    Text(scheduleLength(start, end), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ScheduleDays(days) { days = it }
                    val target = selected.singleOrNull()
                    Text(if (target == null) "Choose an app or category" else "Block ${targetNames[target] ?: target}",
                        style = MaterialTheme.typography.titleSmall)
                }
                if (focus || window) {
                    TargetPicker(settings.names, apps - self, selected.toSet(), window, settings.icons,
                        filterSelection = focus, hint = if (focus && !validMinutes) "Use 1–1440 minutes." else null) {
                        selected = it.toList()
                    }
                }
                if (settings.ledger.delayDays > 0) {
                    if (!window) Text("Protected changes wait ${settings.ledger.delayDays * 24} hours")
                    else if (schedule != null && settings.ledger.active["protect:focus"] == "1")
                        Text("Reducing this block takes effect after ${settings.ledger.delayDays * 24} hours.")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val key = id.ifBlank { (if (category) "@" else "") + UUID.randomUUID() }
                val edits = mutableMapOf<String, String?>()
                when {
                    members -> {
                        if (title.trim() != settings.names[key]) edits["name:$key"] = displayName(title)
                        if (category || symbol != settings.icons[key] || "name:$key" in edits) edits["icon:$key"] = symbol
                        val cap = minutes.toIntOrNull()
                        if (cap != initial) edits["limit:$key"] = cap?.toString()
                        edits.putAll(memberEdits(key, apps, policy.categories, memberSelection.toSet()))
                    }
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
private fun Choice(label: String, selected: Boolean, id: String, symbol: String?, select: () -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(selected, role = Role.Checkbox) { select() }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(selected, null)
        if (symbol != null) CategoryIcon(symbol, Modifier.padding(start = 12.dp), seriesColor(id))
        Text(label, Modifier.padding(start = 12.dp))
    }
}

private val dayPresets = mapOf("Weekdays" to (1..5).toList(), "Weekend" to listOf(6, 7), "Every day" to (1..7).toList())

internal fun scheduleDays(days: Collection<Int>): String =
    dayPresets.entries.firstOrNull { it.value == days.sorted() }?.key ?: days.sorted().joinToString(", ") {
        DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault())
    }

internal fun scheduleLength(start: Int, end: Int): String {
    if (start == end) return "24 hours · ends next day"
    val minutes = (end - start + 1440) % 1440
    val duration = listOfNotNull(
        if (minutes >= 60) "${minutes / 60}h" else null,
        if (minutes % 60 > 0) "${minutes % 60}m" else null
    ).joinToString(" ")
    return if (end < start) "$duration · ends next day" else duration
}

@Composable
private fun ScheduleDays(days: List<Int>, change: (List<Int>) -> Unit) {
    val locale = Locale.getDefault()
    val colors = MaterialTheme.colorScheme
    Text("Starts on", style = MaterialTheme.typography.titleSmall)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale
        val columns = (maxWidth.value / (56f * scale.coerceAtLeast(1f))).toInt().coerceIn(1, 4)
        val presetColumns = if (maxWidth.value >= 234f * scale) 3 else 1
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            dayPresets.entries.chunked(presetColumns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { (name, preset) ->
                        OutlinedButton(onClick = { change(preset) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            contentPadding = PaddingValues(2.dp)) {
                            Text(name, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            (1..7).chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { day ->
                        val active = day in days
                        val weekday = DayOfWeek.of(day)
                        Surface(Modifier.weight(1f), shape = MaterialTheme.shapes.medium,
                            color = if (active) colors.primary else colors.surfaceVariant,
                            contentColor = if (active) colors.onPrimary else colors.onSurfaceVariant) {
                            Box(Modifier.heightIn(min = 48.dp)
                                .semantics { contentDescription = weekday.getDisplayName(TextStyle.FULL, locale) }
                                .toggleable(active, role = Role.Checkbox) {
                                    change(if (active) days - day else days + day)
                                }, contentAlignment = Alignment.Center) {
                                Text(weekday.getDisplayName(TextStyle.SHORT, locale), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (days.isEmpty()) Text("Select a start day.", color = colors.error)
            else Text(scheduleDays(days), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun scheduleTime(value: Int): String {
    val pattern = if (DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "h:mm a"
    return LocalTime.ofSecondOfDay(value * 60L).format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
}

@Composable
private fun TimeField(label: String, value: Int, modifier: Modifier, set: (Int) -> Unit) {
    val context = LocalContext.current
    OutlinedButton(onClick = {
        TimePickerDialog(context, { _, h, m -> set(h * 60 + m) },
            value / 60, value % 60, DateFormat.is24HourFormat(context)).show()
    }, modifier = modifier, shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(8.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(scheduleTime(value), style = MaterialTheme.typography.titleMedium)
        }
    }
}
