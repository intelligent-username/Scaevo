package com.scaevo.ui.focus

import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.scaevo.data.settings.isDark
import com.scaevo.focus.BankDay
import com.scaevo.ui.components.SegmentBar
import com.scaevo.ui.components.subtabMotion
import com.scaevo.ui.theme.LocalAppearance
import com.scaevo.ui.theme.seriesColors
import com.scaevo.ui.utils.formatDuration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.scaevo.focus.BankAction
import com.scaevo.focus.BankMode
import com.scaevo.ui.blocklist.BlocklistViewModel
import com.scaevo.ui.blocklist.PresetContent
import com.scaevo.ui.blocklist.TargetPicker
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collect

private fun duration(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return String.format(Locale.getDefault(), "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}

@Composable
private fun RunningTimer(elapsed: String, centerY: Int) {
    val density = LocalDensity.current
    val topInset = WindowInsets.safeDrawing.getTop(density)
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp)) {
        val size = minOf(80f, maxWidth.value / (.63f * elapsed.length) / density.fontScale)
        Layout(content = {
            Text(elapsed, fontFamily = FontFamily.Monospace, fontSize = size.sp,
                lineHeight = (size * 1.2f).sp, maxLines = 1)
        }) { measurables, constraints ->
            val timer = measurables.single().measure(constraints)
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            layout(width, height) {
                val y = (centerY - topInset - timer.height / 2).coerceIn(0, height - timer.height)
                timer.placeRelative((width - timer.width) / 2, y)
            }
        }
    }
}

@Composable
fun FocusScreen(viewModel: FocusViewModel, targets: BlocklistViewModel, back: () -> Unit,
                showTitle: Boolean = true, active: Boolean = true) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, viewModel) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            viewModel.visible()
        }
    }
    val state by viewModel.display.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val yearFocusMs by viewModel.yearFocusMs.collectAsStateWithLifecycle()
    val range by viewModel.range.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val storeError by viewModel.storeError.collectAsStateWithLifecycle()
    val rules by targets.settings.collectAsStateWithLifecycle()
    val apps by targets.apps.collectAsStateWithLifecycle()
    val actions = remember(targets, active) { targets.Actions() }
    var feedback by remember(actions) { mutableStateOf<String?>(null) }
    LaunchedEffect(actions, active) {
        if (active) actions.feedback.collect { feedback = it }
    }
    var picking by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(emptySet<String>()) }
    val selected = remember(rules) { rules.policy().relaxTargets }
    val focus = state.mode == BankMode.Focus
    var timerCenterY by remember { mutableIntStateOf(0) }
    if (focus && state.running) {
        // Pure black fills the display so OLED pixels stay off; tapping anywhere pauses the stopwatch.
        val pauseInteraction = remember { MutableInteractionSource() }
        Dialog(onDismissRequest = back, properties = DialogProperties(
            usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false
        )) {
            val view = LocalView.current
            DisposableEffect(view) {
                val previousKeepScreenOn = view.keepScreenOn
                view.keepScreenOn = true
                val window = (view.parent as? DialogWindowProvider)?.window
                val controller = window?.let { WindowInsetsControllerCompat(it, view) }
                if (window != null) {
                    window.setBackgroundDrawable(ColorDrawable(AndroidColor.BLACK))
                    window.decorView.setBackgroundColor(AndroidColor.BLACK)
                    WindowCompat.setDecorFitsSystemWindows(window, false)
                    controller?.isAppearanceLightStatusBars = false
                    controller?.isAppearanceLightNavigationBars = false
                    controller?.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    controller?.hide(WindowInsetsCompat.Type.systemBars())
                }
                onDispose {
                    view.keepScreenOn = previousKeepScreenOn
                    runCatching { controller?.show(WindowInsetsCompat.Type.systemBars()) }
                }
            }
            Surface(
                Modifier.fillMaxSize().clickable(
                    interactionSource = pauseInteraction,
                    indication = null,
                    onClickLabel = "Pause focus timer"
                ) { viewModel.action(BankAction.Pause) },
                color = Color.Black, contentColor = Color.White
            ) {
                if (timerCenterY > 0) RunningTimer(duration(state.sessionMs), timerCenterY)
            }
        }
        // On a direct launch into a running session, measure the normal timer once behind the dialog.
        if (timerCenterY > 0) return
    }
    val appearance = LocalAppearance.current
    val dark = appearance.mode.isDark(isSystemInDarkTheme())
    val palette = remember(appearance.palette, dark) { seriesColors(appearance.palette, dark) }
    val focusColor = palette[1]
    val relaxColor = palette[2]
    val tone by animateColorAsState(if (focus) focusColor else relaxColor,
        tween(if (appearance.reducedMotion) 0 else 280), label = "Timer mode")
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (showTitle) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Focus", style = MaterialTheme.typography.headlineMedium)
        }
        SegmentBar(listOf("Focus", "Relax"), if (focus) 0 else 1) {
            if ((it == 0) != focus) viewModel.action(BankAction.Switch)
        }
        val relaxTotal = state.balanceMs + state.sessionMs
        val drain by animateFloatAsState(
            if (!focus && relaxTotal > 0L) state.balanceMs.toFloat() / relaxTotal.toFloat() else 0f,
            tween(if (LocalAppearance.current.reducedMotion) 0 else 320,
                easing = CubicBezierEasing(0.2f, 0.7f, 0.2f, 1f)),
            label = "Relax remaining"
        )
        Surface(modifier = Modifier.subtabMotion(focus), shape = RoundedCornerShape(26.dp), color = tone.copy(alpha = .09f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = if (!focus) BorderStroke(4.dp, tone) else null) {
        Box(Modifier.fillMaxWidth()) {
        if (!focus && relaxTotal > 0L) Box(Modifier.matchParentSize().padding(4.dp).drawBehind {
            drawRect(color = tone.copy(alpha = .20f), size = Size(size.width * drain, size.height))
        })
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val time = duration(if (focus) state.sessionMs else state.balanceMs + 999)
        BoxWithConstraints(Modifier.fillMaxWidth().onGloballyPositioned { coordinates ->
            // Use the unscrolled center, not the current location of a partially scrolled card.
            timerCenterY = (coordinates.positionInWindow().y + scroll.value + coordinates.size.height / 2f).roundToInt()
        }, contentAlignment = Alignment.Center) {
            val digits = minOf(54f, maxWidth.value / (.63f * time.length) / LocalDensity.current.fontScale)
            Text(time, color = tone, fontFamily = FontFamily.Monospace, fontSize = digits.sp,
                lineHeight = (digits * 1.2f).sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
        if (state.completed) {
            Text("Relax complete")
        } else if (!state.running && state.sessionMs > 0) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Paused")
                if (focus) TextButton(onClick = { viewModel.action(BankAction.Bank) }) { Text("Bank") }
            }
        }
        Text(if (focus) "Relax available ${duration(state.balanceMs)}" else "Elapsed ${duration(state.sessionMs)}",
            style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                if (state.running) viewModel.action(BankAction.Pause) else viewModel.start()
            }, enabled = state.running || state.mode == BankMode.Focus || state.balanceMs > 0,
                modifier = Modifier.weight(1f).heightIn(min = 52.dp), contentPadding = PaddingValues(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = tone, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                Text(if (state.running) "Pause" else if (state.sessionMs > 0) "Resume" else "Start")
            }
            OutlinedButton(onClick = { viewModel.action(BankAction.Switch) },
                modifier = Modifier.weight(1f).heightIn(min = 52.dp), contentPadding = PaddingValues(8.dp)) { Text(if (focus) "To Relax" else "To Focus") }
        }
        }
        }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        storeError?.let { Text("Timer storage unavailable: ${it.message}", color = MaterialTheme.colorScheme.error) }
        PresetContent(targets, actions, active)
        HorizontalDivider()
        Text("Choose which apps are only allowed when in Relax", style = MaterialTheme.typography.bodyMedium)
        val pending = rules.ledger.pending.keys.count { it.startsWith("relax:") }
        if (pending > 0) Text("$pending restriction changes scheduled")
        feedback?.let { Text(it) }
        OutlinedButton(onClick = {
            draft = selected.toSet()
            actions.loadInventory()
            picking = true
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (selected.isEmpty()) "Choose apps" else "Edit apps · ${selected.size} selected")
        }
        HorizontalDivider()
        RecentActivity(history, yearFocusMs, range, focusColor, relaxColor) { viewModel.selectRange(it) }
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
                    if (changes.isNotEmpty()) actions.save(changes)
                    picking = false
                }, enabled = apps != null) { Text("Save") }
            }, dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } })
    }
}

@Composable
private fun RecentActivity(history: Map<LocalDate, BankDay>, yearFocusMs: Long, range: FocusRange,
                           focusColor: Color, relaxColor: Color, onRange: (FocusRange) -> Unit) {
    val days = history.toSortedMap().toList()
    val maxTotal = days.maxOfOrNull { it.second.focusMs + it.second.relaxMs } ?: 0L
    val yearMinutes = yearFocusMs / 60_000
    val yearLabel = if (yearMinutes >= 180) "${yearMinutes / 60}h ${yearMinutes % 60}m of focus this year"
        else "$yearMinutes minutes of focus this year"
    var menu by remember { mutableStateOf(false) }
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            Text("Recent Activity", style = MaterialTheme.typography.titleLarge)
            Text(yearLabel, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
        }
    ) { measurables, constraints ->
        val title = measurables[0].measure(constraints.copy(minWidth = 0))
        val stat = measurables[1].measure(constraints.copy(minWidth = 0))
        val gap = 8.dp.roundToPx()
        val inline = title.width + gap + stat.width <= constraints.maxWidth
        val height = if (inline) maxOf(title.height, stat.height) else title.height + stat.height
        layout(constraints.maxWidth, height) {
            title.placeRelative(0, if (inline) (height - title.height) / 2 else 0)
            val x = constraints.maxWidth - stat.width
            val y = if (inline) (height - stat.height) / 2 else title.height
            stat.placeRelative(x, y)
        }
    }
    val locale = Locale.getDefault()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f)) {
            TextButton(onClick = { menu = true }, contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.heightIn(min = 48.dp)) {
                Text("${range.label} ▾", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                FocusRange.entries.forEach { option ->
                    DropdownMenuItem(text = { Text(option.label) }, onClick = {
                        menu = false
                        onRange(option)
                    })
                }
            }
        }
        LegendDot(focusColor, "Focus")
        LegendDot(relaxColor, "Relax")
    }
    if (days.isEmpty() || maxTotal <= 0L) {
        Text("No recorded days in this range.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val gap = when {
        days.size <= 7 -> 4.dp
        days.size <= 30 -> 2.dp
        else -> 1.dp
    }
    val labelStep = (days.size + 5) / 6
    Row(Modifier.fillMaxWidth().height(132.dp), horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.Bottom) {
        days.forEachIndexed { index, (date, day) ->
            val short = date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, locale)
            val label = if (days.size <= 14) short else "${date.monthValue}/${date.dayOfMonth}"
            val showLabel = days.size <= 14 || index % labelStep == 0 || index == days.lastIndex
            val today = date == LocalDate.now()
            Column(Modifier.weight(1f).fillMaxHeight().clearAndSetSemantics {
                contentDescription = "$date: Focus ${formatDuration(day.focusMs)}, " +
                    "Relax ${formatDuration(day.relaxMs)}"
            }, horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom) {
                Column(Modifier.height(100.dp).widthIn(max = 20.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.Bottom) {
                    if (day.relaxMs > 0) Box(Modifier.fillMaxWidth()
                        .height((96f * day.relaxMs.toFloat() / maxTotal.toFloat()).coerceAtLeast(2f).dp)
                        .background(relaxColor, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)))
                    if (day.focusMs > 0) Box(Modifier.fillMaxWidth()
                        .height((96f * day.focusMs.toFloat() / maxTotal.toFloat()).coerceAtLeast(2f).dp)
                        .background(focusColor, RoundedCornerShape(
                            topStart = if (day.relaxMs > 0) 0.dp else 4.dp,
                            topEnd = if (day.relaxMs > 0) 0.dp else 4.dp,
                            bottomStart = 4.dp, bottomEnd = 4.dp)))
                }
                Spacer(Modifier.height(8.dp))
                Text(if (showLabel) label else " ", style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (today) FontWeight.Bold else FontWeight.Normal,
                    color = if (today) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(8.dp).background(color, RoundedCornerShape(2.dp)))
        Text(label, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
