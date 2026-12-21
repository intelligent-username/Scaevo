package com.scaevo.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
            Section("Appearance") {
                SettingToggle("Dark mode", dark, viewModel::setDarkModeEnabled)
            }
            Section("Protection") {
            SettingToggle("Delay limit increases", days > 0) { viewModel.edit("delay", if (it) "1" else "0") }
            AnimatedVisibility(days > 0) {
                Column {
                    var draft by remember(days, ledger.pending["delay"]) { mutableFloatStateOf(days.coerceAtLeast(1).toFloat()) }
                    Text("${draft.toInt()} ${if (draft.toInt() == 1) "day" else "days"}", style = MaterialTheme.typography.headlineMedium)
                    Slider(draft, { draft = it }, valueRange = 1f..7f, steps = 5,
                        onValueChangeFinished = {
                            viewModel.edit("delay", draft.roundToInt().toString())
                            draft = days.toFloat()
                        })
                    Text("Increasing or removing a limit and shortening this delay must wait. Tighter limits apply immediately.",
                        Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    mapOf("category" to "Category changes", "focus" to "Schedules and focus",
                        "exclude" to "Tracking exclusions").forEach { (key, label) ->
                        SettingToggle(label, ledger.active["protect:$key"] == "1") {
                            viewModel.edit("protect:$key", if (it) "1" else "0")
                        }
                    }
                }
            }
            if (ledger.pending.isNotEmpty()) Text("Scheduled changes", Modifier.padding(vertical = 12.dp),
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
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
            }
            Section("Android access") {
                SettingLink("Budget warnings", "60, 15, 5 and 1 minute remaining") {
                    launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }
                val samsung = Build.MANUFACTURER.equals("samsung", true)
                SettingLink("Battery optimization", if (samsung) "Add Scaevo to Never sleeping apps under Background usage limits" else null) {
                    launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
                SettingLink("Scaevo app info") {
                    launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }
            }
            Section("Local data") {
                SettingLink("Save backup", "History, rules and theme", !busy) { backup.launch("Scaevo-${LocalDate.now()}.json") }
                SettingLink("Import backup", "Add missing days only", !busy) { open.launch(arrayOf("application/json", "text/plain")) }
                SettingLink("Export CSV", "Completed days by app", !busy) { csv.launch("Scaevo-${LocalDate.now()}.csv") }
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
private fun SettingToggle(label: String, enabled: Boolean, update: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch, onValueChange = update)
        .heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(enabled, null)
    }
}
