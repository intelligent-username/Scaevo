package com.scaevo.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scaevo.blocking.ColorFilter
import com.scaevo.blocking.ColorRules
import com.scaevo.blocking.ColorStage
import com.scaevo.blocking.Tint
import com.scaevo.ui.blocklist.BlocklistViewModel
import com.scaevo.ui.blocklist.TargetPicker
import com.scaevo.ui.components.SegmentBar
import kotlin.math.roundToInt

private val rulesSaver = Saver<ColorRules, ArrayList<String>>(
    save = { ArrayList(it.encode()) }, restore = { ColorRules.decode(it.toSet()) }
)

@Composable
internal fun ColorEditor(
    initial: ColorRules, onDismiss: () -> Unit,
    inventory: BlocklistViewModel = hiltViewModel(), save: (ColorRules) -> Unit
) {
    var draft by rememberSaveable(stateSaver = rulesSaver) { mutableStateOf(initial) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var first by rememberSaveable { mutableStateOf(initial.first.minutes.toString()) }
    var second by rememberSaveable { mutableStateOf(initial.second.minutes.toString()) }
    val stage = when (tab) { 1 -> draft.first; 2 -> draft.second; else -> null }
    fun update(value: ColorStage) {
        draft = if (tab == 1) draft.copy(first = value) else draft.copy(second = value)
    }
    val selected = if (stage == null) draft.always else stage.targets
    fun select(ids: Set<String>) {
        if (stage == null) draft = draft.copy(always = ids) else update(stage.copy(targets = ids))
    }
    val rules = draft.copy(
        first = draft.first.copy(minutes = if (draft.first.enabled) first.toIntOrNull() ?: 0 else draft.first.minutes),
        second = draft.second.copy(minutes = if (draft.second.enabled) second.toIntOrNull() ?: 0 else draft.second.minutes)
    )
    val error = when {
        rules.first.minutes !in 1..1440 -> "Enter 1–1440 minutes for Limit 1."
        rules.second.minutes !in 1..1440 -> "Enter 1–1440 minutes for Limit 2."
        !rules.valid -> "Limit 1 needs more minutes left than Limit 2."
        rules.first.enabled && rules.first.targets?.isEmpty() == true -> "Choose apps for Limit 1 or select all."
        rules.second.enabled && rules.second.targets?.isEmpty() == true -> "Choose apps for Limit 2 or select all."
        else -> null
    }
    Dialog(onDismissRequest = { if (picking) picking = false else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp)) {
                    Text(if (picking) "Apps & categories" else "Change color", style = MaterialTheme.typography.headlineSmall)
                    if (!picking) {
                        SegmentBar(listOf("Always", "Limit 1", "Limit 2"), tab,
                            Modifier.padding(vertical = 16.dp), minCell = 80.dp) { tab = it }
                    }
                    key(tab, picking) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (picking) {
                                val settings by inventory.settings.collectAsStateWithLifecycle()
                                val installed by inventory.apps.collectAsStateWithLifecycle()
                                val self = LocalContext.current.packageName
                                LaunchedEffect(Unit) { inventory.loadInventory() }
                                if (installed == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                                TargetPicker(settings.names, installed.orEmpty() - self, selected.orEmpty(), false,
                                    settings.icons, hint = "One tint for all selections.", onChange = ::select)
                                TextButton(onClick = { select(emptySet()) }) { Text("Clear selection") }
                            } else {
                                if (stage != null) {
                                    SettingToggle("Use Limit $tab", stage.enabled) { update(stage.copy(enabled = it)) }
                                    if (stage.enabled) {
                                        OutlinedTextField(if (tab == 1) first else second, { value ->
                                            if (value.length <= 4 && value.all(Char::isDigit)) {
                                                if (tab == 1) first = value else second = value
                                            }
                                        }, Modifier.fillMaxWidth(), label = { Text("Minutes left in budget") },
                                            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                    }
                                }
                                if (stage?.enabled != false) {
                                    FilterControls(stage?.filter ?: draft.base) {
                                        if (stage == null) draft = draft.copy(base = it) else update(stage.copy(filter = it))
                                    }
                                    HorizontalDivider()
                                    if (stage != null) {
                                        SettingToggle("All budgeted apps", selected == null) {
                                            update(stage.copy(targets = if (it) null else emptySet()))
                                        }
                                    }
                                    if (selected != null) {
                                        OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                                            Text(if (selected.isEmpty()) "Choose apps & categories" else "Apps & categories · ${selected.size} selected")
                                        }
                                    }
                                    Text(if (stage == null) "Applies without a budget. Timed tints take priority."
                                        else "Uses the lowest remaining app or category budget.",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    if (picking) {
                        Button(onClick = { picking = false }, modifier = Modifier.fillMaxWidth()) {
                            Text("Done · ${selected.orEmpty().size} selected")
                        }
                    } else {
                        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                        else if (!draft.enabled) Text("Off in Protection. Saving won’t turn it on.", style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Cancel") }
                            Button(onClick = { save(rules) }, enabled = error == null, modifier = Modifier.weight(1f)) { Text("Save") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterControls(filter: ColorFilter, update: (ColorFilter) -> Unit) {
    var custom by rememberSaveable { mutableStateOf(false) }
    val preset = Tint.entries.find { it.rgb == filter.rgb }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (label in listOf("Original", "With tint")) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(label, style = MaterialTheme.typography.labelLarge)
                Box(Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(12.dp))) {
                    Row(Modifier.fillMaxSize()) {
                        listOf(0xFF18272D, 0xFF00776D, 0xFF5980E0, 0xFFF69555, 0xFFCD4461, 0xFFF7FAFA).forEach {
                            Spacer(Modifier.weight(1f).fillMaxHeight().background(Color(it)))
                        }
                    }
                    if (label == "With tint") Spacer(Modifier.matchParentSize().background(Color(filter.argb)))
                }
            }
        }
    }
    Text("${preset?.label ?: "Custom"} · #${filter.hex}", style = MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Tint.entries.forEach { tint ->
            Box(Modifier.size(48.dp).clip(CircleShape).selectable(preset == tint, role = Role.RadioButton) {
                update(filter.copy(rgb = tint.rgb))
            }.semantics { contentDescription = tint.label }.padding(3.dp)
                .then(if (preset == tint) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                .padding(5.dp).background(Color(tint.rgb or 0xFF000000.toInt()), CircleShape))
        }
    }
    OutlinedButton(onClick = { custom = true }, modifier = Modifier.fillMaxWidth()) { Text("Custom color") }
    Column {
        Text("Tint opacity · ${filter.strength}%", style = MaterialTheme.typography.titleMedium)
        Slider(filter.strength.toFloat(), { update(filter.copy(strength = it.roundToInt())) },
            Modifier.semantics { contentDescription = "Tint opacity" }, valueRange = 5f..75f)
        Text("Higher opacity covers more of the app. Gray softens colors without removing them.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (custom) CustomColor(filter, { custom = false }) { update(it); custom = false }
}

@Composable
private fun CustomColor(filter: ColorFilter, dismiss: () -> Unit, apply: (ColorFilter) -> Unit) {
    var hex by rememberSaveable { mutableStateOf(filter.hex) }
    val valid = hex.length == 6
    val rgb = if (valid) hex.toInt(16) else filter.rgb
    AlertDialog(onDismissRequest = dismiss, title = { Text("Custom color") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.fillMaxWidth().height(48.dp).background(Color(rgb or 0xFF000000.toInt()), RoundedCornerShape(12.dp)))
            OutlinedTextField(hex, { input ->
                val value = input.trim().removePrefix("#").uppercase()
                if (value.length <= 6 && value.all { it in "0123456789ABCDEF" }) hex = value
            }, label = { Text("Hex color") }, prefix = { Text("#") }, singleLine = true, isError = !valid)
            listOf("Red", "Green", "Blue").forEachIndexed { index, label ->
                val shift = 16 - index * 8
                val channel = (rgb shr shift) and 255
                Text("$label · $channel")
                Slider(channel.toFloat(), { value ->
                    val next = (rgb and (255 shl shift).inv()) or (value.roundToInt() shl shift)
                    hex = filter.copy(rgb = next).hex
                }, Modifier.semantics { contentDescription = label }, valueRange = 0f..255f)
            }
        }
    }, confirmButton = {
        TextButton(onClick = { apply(filter.copy(rgb = rgb)) }, enabled = valid) { Text("Use color") }
    }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}
