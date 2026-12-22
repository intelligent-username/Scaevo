package com.scaevo.ui.focus

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import com.scaevo.ui.components.SegmentBar
import com.scaevo.ui.theme.LocalAppearance
import com.scaevo.ui.theme.seriesColor
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.scaevo.blocking.section
import com.scaevo.focus.BankAction
import com.scaevo.focus.BankMode
import com.scaevo.ui.blocklist.BlocklistViewModel
import com.scaevo.ui.blocklist.TargetPicker
import java.util.Locale

private fun duration(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return String.format(Locale.getDefault(), "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}

@Composable
fun FocusScreen(viewModel: FocusViewModel, targets: BlocklistViewModel, back: () -> Unit, openPresets: () -> Unit,
                showTitle: Boolean = true) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, viewModel) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            viewModel.visible()
        }
    }
    val state by viewModel.display.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val storeError by viewModel.storeError.collectAsStateWithLifecycle()
    val rules by targets.settings.collectAsStateWithLifecycle()
    val apps by targets.apps.collectAsStateWithLifecycle()
    val feedback by targets.feedback.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(emptySet<String>()) }
    val selected = remember(rules) { rules.policy().relaxTargets }
    val focus = state.mode == BankMode.Focus
    if (focus && state.running) {
        // Cover the app chrome only. System Back leaves the screen without stopping the bank.
        Dialog(onDismissRequest = back, properties = DialogProperties(
            usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false
        )) {
            Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
                Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                    .padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)) {
                    val elapsed = duration(state.sessionMs)
                    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val size = minOf(80f, maxWidth.value / (.63f * elapsed.length) / LocalDensity.current.fontScale)
                        Text(elapsed, fontFamily = FontFamily.Monospace, fontSize = size.sp,
                            lineHeight = (size * 1.2f).sp, maxLines = 1)
                    }
                    OutlinedButton(onClick = { viewModel.action(BankAction.Pause) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFD0D4D8)),
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("Pause") }
                    (error ?: storeError?.message)?.let { Text(it, color = Color(0xFFFFB4AB)) }
                }
            }
        }
        return
    }
    val tone by animateColorAsState(if (focus) MaterialTheme.colorScheme.primary else seriesColor("@autoFinance"),
        tween(if (LocalAppearance.current.reducedMotion) 0 else 280), label = "Timer mode")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (showTitle) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Focus", style = MaterialTheme.typography.headlineMedium)
        }
        SegmentBar(listOf("Focus", "Relax"), if (focus) 0 else 1) {
            if ((it == 0) != focus) viewModel.action(BankAction.Switch)
        }
        Surface(shape = RoundedCornerShape(26.dp), color = tone.copy(alpha = .09f),
            contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(when {
            state.completed -> "Relax complete"
            state.running -> if (focus) "Building time" else "Time remaining"
            state.sessionMs > 0 -> "Paused"
            else -> if (focus) "Ready to focus" else "Ready to relax"
        }, style = MaterialTheme.typography.titleMedium)
        val time = duration(if (focus) state.sessionMs else state.balanceMs + 999)
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val digits = minOf(54f, maxWidth.value / (.63f * time.length) / LocalDensity.current.fontScale)
            Text(time, color = tone, fontFamily = FontFamily.Monospace, fontSize = digits.sp,
                lineHeight = (digits * 1.2f).sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
        Text("Available ${duration(state.balanceMs)}", style = MaterialTheme.typography.titleMedium)
        if (!focus && state.balanceMs + state.sessionMs > 0L) LinearProgressIndicator(
            progress = { state.balanceMs.toFloat() / (state.balanceMs + state.sessionMs) },
            color = tone, modifier = Modifier.fillMaxWidth().height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                if (state.running) viewModel.action(BankAction.Pause) else viewModel.start()
            }, enabled = state.running || state.mode == BankMode.Focus || state.balanceMs > 0,
                modifier = Modifier.weight(1f).heightIn(min = 52.dp), contentPadding = PaddingValues(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = tone)) {
                Text(if (state.running) "Pause" else if (state.sessionMs > 0) "Resume" else "Start")
            }
            OutlinedButton(onClick = { viewModel.action(BankAction.Switch) },
                modifier = Modifier.weight(1f).heightIn(min = 52.dp), contentPadding = PaddingValues(8.dp)) { Text(if (focus) "To Relax" else "To Focus") }
        }
        }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        storeError?.let { Text("Timer storage unavailable: ${it.message}", color = MaterialTheme.colorScheme.error) }
        Text("Each minute of Focus adds one minute of Relax. Both timers keep running with the screen off. Switching pauses the timer.")
        Text("Background alerts may be delayed by Android.", style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        Text("Relax access", style = MaterialTheme.typography.titleLarge)
        Text(when {
            selected.isEmpty() -> "Optional: choose apps to allow only during Relax."
            !focus && state.running -> "${selected.size} selections available, subject to other limits."
            else -> "${selected.size} selections blocked until you start Relax."
        }, color = tone)
        val pending = rules.ledger.pending.keys.count { it.startsWith("relax:") }
        if (pending > 0) Text("$pending restriction changes scheduled")
        feedback?.let { Text(it) }
        OutlinedButton(onClick = {
            draft = selected.toSet()
            targets.loadInventory()
            picking = true
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Choose restricted apps") }
        TextButton(onClick = openPresets, modifier = Modifier.heightIn(min = 48.dp)) { Text("Timed blocking presets →") }
        HorizontalDivider()
        Text("Recent activity", style = MaterialTheme.typography.titleLarge)
        if (history.isEmpty()) Text("No recorded days yet.")
        history.toSortedMap(compareByDescending { it }).forEach { (date, day) ->
            Text("$date  ·  Focus ${duration(day.focusMs)}  ·  Relax ${duration(day.relaxMs)}")
        }
        Spacer(Modifier.height(12.dp))
    }
    if (picking) {
        AlertDialog(onDismissRequest = { picking = false }, title = { Text("Relax access") },
            text = {
                if (apps == null) Text("Loading apps…")
                else TargetPicker(rules.names, apps.orEmpty() - androidx.compose.ui.platform.LocalContext.current.packageName,
                    draft, false, rules.icons) { draft = it }
            },
            confirmButton = {
                TextButton(onClick = {
                    val changes = (selected union draft).filter { (it in selected) != (it in draft) }
                        .associate { "relax:$it" to if (it in draft) "1" else null }
                    if (changes.isNotEmpty()) targets.save(changes)
                    picking = false
                }, enabled = apps != null) { Text("Save") }
            }, dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } })
    }
}
