package com.scaevo.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onNavigateBack: () -> Unit) {
    val dark by viewModel.darkModeEnabled.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val host = remember { SnackbarHostState() }
    val ledger = settings.ledger
    val days = ledger.delayDays
    var restore by rememberSaveable { mutableStateOf<String?>(null) }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        it?.let { uri -> viewModel.export(uri, false) }
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) {
        it?.let { uri -> viewModel.export(uri, true) }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { restore = it?.toString() }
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
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            SettingToggle("Dark mode", dark, viewModel::setDarkModeEnabled)
            Section("Strict budgets")
            SettingToggle("Delay limit changes", days > 0) { viewModel.edit("delay", if (it) "1" else "0") }
            AnimatedVisibility(days > 0) {
                Column {
                    var draft by remember(days, ledger.pending["delay"]) { mutableFloatStateOf(days.coerceAtLeast(1).toFloat()) }
                    Text("${draft.toInt()} ${if (draft.toInt() == 1) "day" else "days"}", style = MaterialTheme.typography.headlineMedium)
                    Slider(draft, { draft = it }, valueRange = 1f..7f, steps = 5,
                        onValueChangeFinished = {
                            viewModel.edit("delay", draft.roundToInt().toString())
                            draft = days.toFloat()
                        })
                    Text("More time, removing a limit or shortening this delay must wait. Tighter limits apply immediately.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    mapOf("category" to "Category changes", "focus" to "Schedules and focus",
                        "exclude" to "Tracking exclusions").forEach { (key, label) ->
                        SettingToggle(label, ledger.active["protect:$key"] == "1") {
                            viewModel.edit("protect:$key", if (it) "1" else "0")
                        }
                    }
                }
            }
            ledger.pending.forEach { (key, pending) ->
                val due = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(pending.dueMs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val target = key.substringAfter(':', "")
                    val label = settings.names[target] ?: settings.presets[target]?.name ?: target
                    val value = when (key.substringBefore(':')) {
                        "delay" -> "${pending.value ?: "0"} days"
                        "limit" -> pending.value?.let { "$it min" } ?: "Remove limit"
                        "protect" -> "Disable protection"
                        "exclude" -> "Exclude"
                        else -> if (pending.value == null) "Remove" else "Change ${key.substringBefore(':')}"
                    }
                    Text(listOf(label, value, due).filter { it.isNotBlank() }.joinToString("\n"), Modifier.weight(1f))
                    TextButton(onClick = { viewModel.cancel(key) }) { Text("Cancel") }
                }
            }
            Section("Data on this phone")
            TextButton(onClick = { backup.launch("Scaevo-${LocalDate.now()}.json") }, enabled = !busy) { Text("Save local backup") }
            TextButton(onClick = { csv.launch("Scaevo-${LocalDate.now()}.csv") }, enabled = !busy) { Text("Export completed days as CSV") }
            TextButton(onClick = { open.launch(arrayOf("application/json", "text/plain")) }, enabled = !busy) { Text("Import backup") }
            Section("Android access")
            TextButton(onClick = { launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }) { Text("Budget warnings") }
            Text("Warnings at 60, 15, 5 and 1 minute remaining", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) { Text("Battery optimization") }
            if (Build.MANUFACTURER.equals("samsung", true)) {
                Text("On Samsung, add Scaevo under Battery → Background usage limits → Never sleeping apps.")
            }
        }
    }
    restore?.let { uri ->
        AlertDialog(onDismissRequest = { restore = null }, title = { Text("Import missing days?") },
            text = { Text("Existing days stay unchanged. Only a fresh setup imports rules and theme. Active focus, pending edits and today’s counters stay on this phone.") },
            confirmButton = { TextButton(onClick = { viewModel.restore(Uri.parse(uri)); restore = null }) { Text("Import") } },
            dismissButton = { TextButton(onClick = { restore = null }) { Text("Cancel") } })
    }
}

@Composable
private fun Section(label: String) {
    Spacer(Modifier.height(12.dp))
    HorizontalDivider()
    Text(label, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun SettingToggle(label: String, enabled: Boolean, update: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch, onValueChange = update)
        .heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(enabled, null)
    }
}
