package com.scaevo.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import com.scaevo.ui.components.SegmentBar
import com.scaevo.ui.theme.seriesColors
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import com.scaevo.data.settings.AppearanceMode
import com.scaevo.data.settings.isDark
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scaevo.blocking.decodeWindow
import com.scaevo.data.settings.DEFAULT_WARNINGS
import com.scaevo.data.settings.Palette
import com.scaevo.data.settings.MainGraph
import com.scaevo.data.settings.DensityMode
import com.scaevo.data.settings.PendingCreditConfirmation
import com.scaevo.focus.creditText
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val extraProtections = mapOf(
    "protect:category" to "Category moves and removals",
    "protect:focus" to "Schedules, presets and Relax",
    "protect:exclude" to "Tracking exclusions"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onNavigateBack: () -> Unit) {
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()
    val dark = appearance.mode.isDark(isSystemInDarkTheme())
    val warnings by viewModel.warningMinutes.collectAsStateWithLifecycle()
    val colorRules by viewModel.colors.collectAsStateWithLifecycle()
    var editColors by rememberSaveable { mutableStateOf(false) }
    val settingsScroll = rememberScrollState()
    if (editColors) {
        ColorEditor(colorRules, onDismiss = { editColors = false }) {
            viewModel.setColors(it)
            editColors = false
        }
        return
    }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val importReview by viewModel.importReview.collectAsStateWithLifecycle()
    val creditReview by viewModel.creditReview.collectAsStateWithLifecycle()
    val undo by viewModel.undo.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val host = remember { SnackbarHostState() }
    val ledger = settings.ledger
    val days = ledger.delayDays
    var proposed by remember { mutableStateOf<Pair<String, String>?>(null) }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        it?.let { uri -> viewModel.export(uri) }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let { uri -> viewModel.previewImport(uri) }
    }
    LaunchedEffect(message) {
        message?.let { host.showSnackbar(it); viewModel.message.value = null }
    }
    fun launch(intent: Intent) {
        runCatching { context.startActivity(intent) }.onFailure { viewModel.message.value = "Open Android Settings manually" }
    }
    Scaffold(snackbarHost = { SnackbarHost(host) }, topBar = {
        TopAppBar(title = { Text("Settings") }, navigationIcon = {
            IconButton(onClick = onNavigateBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        })
    }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(settingsScroll)
            .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Section("Appearance") {
                Text("Theme", style = MaterialTheme.typography.titleMedium)
                SegmentBar(listOf("System", "Light", "Dark"), appearance.mode.ordinal) { index ->
                    viewModel.updateAppearance { it.copy(mode = AppearanceMode.entries[index]) }
                }
                Text("Palette", style = MaterialTheme.typography.titleMedium)
                Palette.entries.forEach { palette ->
                    val selected = appearance.palette == palette
                    val swatch = remember(palette, dark) { seriesColors(palette, dark) }
                    val name = when (palette) {
                        Palette.Ocean -> "Saturated ocean"
                        Palette.Graphite -> "Graphite & glacier"
                        Palette.SeaGlass -> "Ink & sea glass"
                        Palette.Citrus -> "Carbon & citrus"
                        else -> palette.name
                    }
                    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) {
                        viewModel.updateAppearance { it.copy(palette = palette) }
                    }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f))
                        Canvas(Modifier.size(32.dp)) {
                            swatch.forEachIndexed { index, ink ->
                                drawArc(ink, index * 72f - 90f, 72f, useCenter = true)
                            }
                        }
                        RadioButton(selected, null, modifier = Modifier.padding(start = 6.dp))
                    }
                }
                Text("Main graph", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
                SegmentBar(listOf("Bars", "Ring", "Ribbon"), appearance.graph.ordinal, Modifier.padding(vertical = 8.dp)) {
                    val graph = MainGraph.entries[it]
                    viewModel.updateAppearance { current -> current.copy(graph = graph) }
                }
                SettingToggle("Compact spacing", appearance.density == DensityMode.Compact) {
                    val density = if (it) DensityMode.Compact else DensityMode.Spacious
                    viewModel.updateAppearance { current -> current.copy(density = density) }
                }
                SettingToggle("Reduce motion", appearance.reducedMotion) {
                    val enabled = it
                    viewModel.updateAppearance { current -> current.copy(reducedMotion = enabled) }
                }
                Text("Default view", style = MaterialTheme.typography.titleMedium)
                SegmentBar(listOf("Daily", "Weekly"), if (appearance.weeklyLaunch) 1 else 0) {
                    val weekly = it == 1
                    viewModel.updateAppearance { current -> current.copy(weeklyLaunch = weekly) }
                }
                Text("Start week on", style = MaterialTheme.typography.titleMedium)
                SegmentBar(listOf("Sunday", "Monday"), if (appearance.mondayStart) 1 else 0) {
                    val monday = it == 1
                    viewModel.updateAppearance { current -> current.copy(mondayStart = monday) }
                }
                SettingToggle("Show app names", appearance.showAppNames) {
                    val show = it
                    viewModel.updateAppearance { current -> current.copy(showAppNames = show) }
                }
                SettingToggle("Group apps by category", appearance.listCategories) { list ->
                    viewModel.updateAppearance { current -> current.copy(listCategories = list) }
                }
            }
            Section("Protection") {
            SettingToggle("Delay limit increases", days > 0) { proposed = "delay" to if (it) "1" else "0" }
            AnimatedVisibility(days > 0) {
                Column {
                    var draft by remember(days, ledger.pending["delay"]) { mutableFloatStateOf(days.coerceAtLeast(1).toFloat()) }
                    val duration = draft.roundToInt()
                    Text("$duration ${if (duration == 1) "day" else "days"}", style = MaterialTheme.typography.titleMedium)
                    Slider(draft, { draft = it }, valueRange = 1f..7f, steps = 5, enabled = !busy,
                        onValueChangeFinished = {
                            val next = draft.roundToInt()
                            if (next != days && ledger.pending["delay"]?.value != next.toString()) {
                                proposed = "delay" to next.toString()
                            }
                            draft = days.coerceAtLeast(1).toFloat()
                        })
                    Text("Raising or removing limits and shortening or disabling protection must wait. Stricter limits apply immediately.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Also delay", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                    extraProtections.forEach { (key, label) ->
                        SettingToggle(label, ledger.active[key] == "1") {
                            proposed = key to if (it) "1" else "0"
                        }
                    }
                }
            }
            undo?.let { receipt ->
                var remaining by remember(receipt.id) { mutableLongStateOf(receipt.untilElapsedMs - SystemClock.elapsedRealtime()) }
                LaunchedEffect(receipt.id) {
                    while (remaining > 0) {
                        delay(250)
                        remaining = receipt.untilElapsedMs - SystemClock.elapsedRealtime()
                    }
                }
                if (remaining > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Undo available for ${(remaining + 999) / 1000}s", Modifier.weight(1f))
                    TextButton(onClick = { viewModel.undo(receipt.id) }, enabled = !busy) { Text("Undo") }
                }
            }
            if (ledger.pending.isNotEmpty()) Text("Scheduled changes", Modifier.padding(vertical = 12.dp),
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            ledger.pending.entries.sortedBy { it.value.dueMs }.forEach { (key, pending) ->
                val due = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(pending.dueMs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val kind = key.substringBefore(':')
                    val target = if (kind == "window") ledger.active[key]?.let { decodeWindow(it).target }.orEmpty()
                        else key.substringAfter(':', "")
                    val label = when (kind) {
                        "delay" -> "Delay limit increases"
                        "protect" -> extraProtections[key] ?: target
                        "preset" -> settings.presets[target]?.name ?: target
                        else -> settings.names[target] ?: target
                    }
                    settings.icons[target]?.let {
                        com.scaevo.ui.components.CategoryIcon(it, Modifier.padding(end = 8.dp), com.scaevo.ui.theme.seriesColor(target))
                    }
                    val value = when (kind) {
                        "delay" -> when (pending.value) {
                            null, "0" -> "Off"
                            "1" -> "1 day"
                            else -> "${pending.value} days"
                        }
                        "limit" -> pending.value?.let { "$it min" } ?: "Remove limit"
                        "protect" -> "Off"
                        "exclude" -> "Exclude from tracking"
                        "relax" -> "Remove Relax restriction"
                        "category" -> pending.value?.let { "Move to ${settings.names[it] ?: it}" } ?: "Leave category"
                        "window" -> if (pending.value == null) "Remove schedule" else "Change schedule"
                        else -> if (pending.value == null) "Remove $kind" else "Change $kind"
                    }
                    Text(listOf(label, value, due).filter { it.isNotBlank() }.joinToString("\n"), Modifier.weight(1f))
                    TextButton(onClick = { viewModel.cancel(key) }) { Text("Cancel") }
                }
            }
            SettingToggle("Change color", colorRules.enabled, onEdit = { editColors = true }) {
                viewModel.setColors(colorRules.copy(enabled = it))
            }
            }
            Section("Android access") {
                WarningEditor(warnings, viewModel::setWarnings)
                SettingLink("Notification settings", "Allow budget warnings") {
                    launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }
                SettingLink("Usage access") { launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                SettingLink("Accessibility access") { launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                val samsung = Build.MANUFACTURER.equals("samsung", true)
                SettingLink("Battery optimization", if (samsung) "Add Scaevo to Never sleeping apps under Background usage limits" else null) {
                    launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
            Section("Local data") {
                SettingLink("Save backup", "History, rules, theme and available credit", !busy) { backup.launch("Scaevo-${LocalDate.now()}.json") }
                SettingLink("Import JSON", "Add missing days; preview credit first", !busy) { open.launch(arrayOf("application/json")) }
            }
            SettingLink("Scaevo app info") {
                launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }
        }
    }
    importReview?.let { ImportDialog(it, busy, viewModel::confirmImport, viewModel::dismissImport) }
    creditReview?.let { CreditDialog(it, busy, viewModel::confirmUpdatedCredit, viewModel::declineUpdatedCredit) }
    proposed?.let { (key, value) ->
        val current = ledger.active[key] ?: "0"
        AlertDialog(
            onDismissRequest = { proposed = null },
            title = { Text("Confirm protection change?") },
            text = {
                val label = extraProtections[key] ?: "Delay in days"
                fun describe(v: String) = if (key == "delay") v else if (v == "1") "On" else "Off"
                val effect = when {
                    ledger.pending[key]?.value == value -> "This change is already scheduled. Its date will stay the same."
                    current == value && key !in ledger.pending -> "This setting is already active."
                    current == value -> "This cancels the scheduled change."
                    current.toInt() > value.toInt() -> "The current protection stays active for ${days * 24} hours."
                    key in ledger.pending -> "This replaces a pending change and takes effect immediately."
                    else -> "Applies immediately. Undo is available for 30 seconds, unless another rule changes first."
                }
                Text("$label: ${describe(current)} → ${describe(value)}.\n\n$effect")
            },
            confirmButton = { TextButton(onClick = { viewModel.edit(key, value); proposed = null }, enabled = !busy) { Text("Confirm") } },
            dismissButton = { TextButton(onClick = { proposed = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ImportDialog(review: ImportReview, busy: Boolean, confirm: (Boolean) -> Unit, dismiss: () -> Unit) {
    var importCredit by remember(review) { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text("Import missing days?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Existing days stay unchanged. Only a fresh setup imports rules and theme. Active focus, pending edits and today’s counters stay on this phone.")
                if (review.preview.hasCredit) {
                    Text("Backup credits: ${creditText(review.preview.importedCreditMs ?: 0)}")
                    Text("Current balance: ${creditText(review.preview.currentBalanceMs)}")
                    Text("Estimated after import: ${creditText(review.preview.estimatedBalanceMs)}")
                    Text("An older backup can restore credits you already spent.")
                    Text("A running balance can change before confirmation. If it does, review the updated result before credits are applied.")
                    Row(
                        Modifier.fillMaxWidth().toggleable(
                            value = importCredit, enabled = !busy, role = Role.Checkbox, onValueChange = { importCredit = it }
                        ).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Import Focus/Relax credits", Modifier.weight(1f))
                        Checkbox(importCredit, null, modifier = Modifier.clearAndSetSemantics {}, enabled = !busy)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { confirm(review.preview.hasCredit && importCredit) }, enabled = !busy) { Text("Import") }
        },
        dismissButton = { TextButton(onClick = dismiss, enabled = !busy) { Text("Cancel") } }
    )
}

@Composable
private fun CreditDialog(
    pending: PendingCreditConfirmation, busy: Boolean, confirm: () -> Unit, decline: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!busy) decline() },
        title = { Text("Credit balance changed") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The balance changed while the import ran.")
                Text("Backup credits: ${creditText(pending.importedMs)}")
                Text("Updated current balance: ${creditText(pending.currentBalanceMs)}")
                Text("Updated estimated result: ${creditText(pending.estimatedBalanceMs)}")
                Text("Days were imported. Rules and theme were restored if this was a fresh setup. Import credits with this updated result?")
            }
        },
        confirmButton = { TextButton(onClick = confirm, enabled = !busy) { Text("Import credits") } },
        dismissButton = { TextButton(onClick = decline, enabled = !busy) { Text("Keep current balance") } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WarningEditor(warnings: List<Int>, save: (String) -> Boolean) {
    var editing by rememberSaveable { mutableStateOf(false) }
    SettingLink("Budget warnings", "${warnings.joinToString(", ")} min left") { editing = true }
    if (!editing) return

    var draft by rememberSaveable(warnings) { mutableStateOf(warnings) }
    var input by rememberSaveable { mutableStateOf("") }
    val minutes = input.toIntOrNull()
    val error = when {
        input.isBlank() -> null
        minutes == null || minutes !in 1..1440 -> "Enter 1–1440 minutes."
        minutes in draft -> "Already added."
        else -> null
    }
    val updated = if (minutes != null && error == null) (draft + minutes).sortedDescending() else draft
    AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text("Budget warnings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    draft.forEach { value ->
                        InputChip(selected = false, onClick = { draft = draft - value },
                            label = { Text("$value min") },
                            trailingIcon = { Icon(Icons.Default.Close, "Remove $value min warning", Modifier.size(18.dp)) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(input, { value ->
                        if (value.length <= 4 && value.all { it in '0'..'9' }) input = value
                    }, Modifier.weight(1f), label = { Text("Minutes left") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = error != null)
                    TextButton(onClick = { draft = updated; input = "" }, enabled = minutes != null && error == null) {
                        Text("Add")
                    }
                }
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                else if (updated.isEmpty()) Text("Add at least one warning.")
                TextButton(onClick = { draft = DEFAULT_WARNINGS; input = "" }) { Text("Restore defaults") }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (save(updated.joinToString(","))) editing = false },
                enabled = error == null && updated.isNotEmpty()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } }
    )
}

@Composable
private fun Section(label: String, content: @Composable () -> Unit) {
    Text(label, Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) { content() }
    }
}

@Composable
private fun SettingLink(title: String, detail: String? = null, enabled: Boolean = true, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = open)
        .heightIn(min = 64.dp).padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SettingToggle(
    label: String,
    enabled: Boolean,
    onEdit: (() -> Unit)? = null,
    update: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch, onValueChange = update)
        .heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 8.dp))
        if (onEdit != null) TextButton(onClick = onEdit) { Text("Edit") }
        Switch(checked = enabled, onCheckedChange = null, modifier = Modifier.clearAndSetSemantics {})
    }
}
