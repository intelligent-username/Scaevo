package com.scaevo.ui.settings

import androidx.activity.compose.BackHandler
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

private val confirmColor = Color(0xFF216E48)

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
    BackHandler { if (picking) picking = false else onDismiss() }
    val pickingLimit = picking && stage != null
    if (picking && stage == null) {
        AlwaysPickerDialog(inventory, draft.always, ::select, onDismiss = { picking = false })
    }
    // The navigation host already reserves system bars, keyboard and bottom navigation.
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val compact = maxHeight < 420.dp
            Column(Modifier.widthIn(max = 560.dp).fillMaxSize()
                .padding(horizontal = 20.dp, vertical = if (compact) 4.dp else 12.dp)) {
                val scroll = rememberScrollState()
                Column(Modifier.weight(1f).verticalScroll(scroll).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (pickingLimit) "Apps & categories" else "Change color", style = MaterialTheme.typography.headlineSmall)
                    if (!pickingLimit) {
                        SegmentBar(listOf("Always", "Limit 1", "Limit 2"), tab, minCell = 80.dp) { tab = it }
                    }
                    LaunchedEffect(tab, pickingLimit) { scroll.scrollTo(0) }
                    if (pickingLimit) {
                        ColorTargets(inventory, selected.orEmpty(), ::select)
                        TextButton(onClick = { select(emptySet()) }) { Text("Clear selection") }
                    } else {
                        key(tab) {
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
                            }
                        }
                        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val colors = MaterialTheme.colorScheme
                            Button(onClick = onDismiss, colors = ButtonDefaults.buttonColors(
                                containerColor = colors.errorContainer, contentColor = colors.onErrorContainer
                            )) { Text("Cancel") }
                            Button(onClick = { save(rules) }, enabled = error == null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = confirmColor, contentColor = Color.White
                                )) { Text("Save") }
                        }
                    }
                }
                if (pickingLimit) {
                    HorizontalDivider()
                    Button(onClick = { picking = false }, modifier = Modifier.fillMaxWidth()) {
                        Text("Done · ${selected.orEmpty().size} selected")
                    }
                }
            }
        }
    }
}

@Composable
private fun AlwaysPickerDialog(
    inventory: BlocklistViewModel, selected: Set<String>,
    onChange: (Set<String>) -> Unit, onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints {
            val dialogWidth = (maxWidth * 0.85f).coerceAtMost(560.dp)
            val heightLimit = (maxHeight * 0.5f).coerceAtLeast(300.dp)
            Surface(
                modifier = Modifier.width(dialogWidth).heightIn(max = heightLimit),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(Modifier.padding(horizontal = 12.dp).padding(top = 12.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Apps & categories · ${selected.size}", style = MaterialTheme.typography.titleMedium)
                    Column(Modifier.weight(1f, fill = false)) {
                        ColorTargets(inventory, selected, onChange)
                    }
                    Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { onChange(emptySet()) }, enabled = selected.isNotEmpty(),
                            modifier = Modifier.weight(1f, fill = false)) {
                            Text("Clear selection")
                        }
                        Button(onClick = onDismiss, colors = ButtonDefaults.buttonColors(
                            containerColor = confirmColor, contentColor = Color.White
                        )) { Text("Done") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorTargets(
    inventory: BlocklistViewModel, selected: Set<String>, onChange: (Set<String>) -> Unit
) {
    val settings by inventory.settings.collectAsStateWithLifecycle()
    val installed by inventory.apps.collectAsStateWithLifecycle()
    val self = LocalContext.current.packageName
    LaunchedEffect(Unit) { inventory.loadInventory() }
    if (installed == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    TargetPicker(settings.names, installed.orEmpty() - self, selected, false, settings.icons, onChange = onChange)
}

@Composable
private fun FilterControls(filter: ColorFilter, update: (ColorFilter) -> Unit) {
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
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Tint.entries.forEach { tint ->
            Box(Modifier.size(48.dp).clip(CircleShape).selectable(preset == tint, role = Role.RadioButton) {
                update(filter.copy(rgb = tint.rgb))
            }.semantics { contentDescription = tint.label }.padding(3.dp)
                .then(if (preset == tint) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                .padding(5.dp)
                .then(if (tint == Tint.White) Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape) else Modifier)
                .background(Color(tint.rgb or 0xFF000000.toInt()), CircleShape))
        }
    }
    Column {
        val range = ColorFilter.opacityRange
        Text("Opacity · ${filter.strength}%", style = MaterialTheme.typography.bodySmall)
        Slider(filter.strength.toFloat(), { update(filter.copy(strength = it.roundToInt())) },
            Modifier.semantics { contentDescription = "Opacity" },
            valueRange = range.first.toFloat()..range.last.toFloat())
    }
}
