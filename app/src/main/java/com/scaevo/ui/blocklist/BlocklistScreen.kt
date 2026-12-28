package com.scaevo.ui.blocklist

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.scaevo.ui.theme.LocalAppearance
import com.scaevo.ui.theme.seriesColor
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scaevo.blocking.decodeWindow
import com.scaevo.blocking.section
import com.scaevo.ui.components.AppLimitProgressBar
import com.scaevo.ui.components.CategoryIcon
import com.scaevo.ui.components.InstalledIcon
import com.scaevo.ui.components.SelectionMotionMillis
import java.text.DateFormat
import java.time.ZonedDateTime
import java.time.Instant
import java.util.Date
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlocklistScreen(viewModel: BlocklistViewModel, showRootTitle: Boolean = true) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val installed by viewModel.apps.collectAsStateWithLifecycle()
    val activeLabels by viewModel.activeLabels.collectAsStateWithLifecycle()
    val today by viewModel.today.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val feedback by viewModel.feedback.collectAsStateWithLifecycle()
    val host = remember { SnackbarHostState() }
    var appMode by rememberSaveable { mutableStateOf(false) }
    var activeOnly by rememberSaveable { mutableStateOf(true) }
    var search by rememberSaveable { mutableStateOf("") }
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    var timelineNow by remember { mutableStateOf(ZonedDateTime.now()) }
    var timelineExpanded by rememberSaveable { mutableStateOf(false) }
    val timeline = remember(settings.ledger, timelineNow) { upcomingChanges(settings.ledger, timelineNow) }
    val policy = remember(settings) { settings.policy() }
    val counts = remember(policy) { policy.categories.values.groupingBy { it }.eachCount() }
    val duration = if (LocalAppearance.current.reducedMotion) 0 else SelectionMotionMillis
    val showAppNames = LocalAppearance.current.showAppNames
    val apps = installed.orEmpty()
    val self = androidx.compose.ui.platform.LocalContext.current.packageName
    val labels = remember(settings, activeLabels, apps) { settings.names + activeLabels + apps }
    val presets = remember(settings) { settings.presets }
    val limitedCount = if (appMode) apps.keys.count { it in policy.limits }
        else settings.names.keys.count { it in policy.limits }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        timelineNow = ZonedDateTime.now()
        viewModel.refresh()
        if (installed != null) viewModel.loadInventory(force = true)
    }
    LaunchedEffect(settings.ledger, timelineNow) {
        val nowMs = timelineNow.toInstant().toEpochMilli()
        val boundaries = timeline.map { it.eventMs + 1 } + settings.ledger.pending.values.map {
            Instant.ofEpochMilli(it.dueMs).atZone(timelineNow.zone).minusDays(7).toInstant().toEpochMilli() + 1
        }
        val next = boundaries.filter { it > nowMs }.minOrNull() ?: nowMs + 60_000L
        delay((next - System.currentTimeMillis()).coerceAtLeast(1L).coerceAtMost(60_000L))
        timelineNow = ZonedDateTime.now()
    }
    LaunchedEffect(Unit) { viewModel.loadInventory() }
    LaunchedEffect(feedback) {
        feedback?.let { host.showSnackbar(it); viewModel.feedback.value = null }
    }
    Scaffold(
        snackbarHost = { SnackbarHost(host) },
        topBar = {
            if (showRootTitle) TopAppBar(title = { Text("Budgets") })
        }
    ) { padding ->
        Column(Modifier.padding(padding)) {
            AnimatedContent(targetState = appMode, transitionSpec = {
                val direction = if (targetState) 1 else -1
                (slideInHorizontally(tween(duration)) { it * direction / 3 } + fadeIn(tween(duration)) +
                    scaleIn(tween(duration), initialScale = .94f)) togetherWith
                    (slideOutHorizontally(tween(duration)) { -it * direction / 3 } + fadeOut(tween(duration)) +
                        scaleOut(tween(duration), targetScale = .94f))
            }, label = "Budget mode") { appsMode ->
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (appsMode) {
                                    FilledTonalButton(onClick = { search = ""; appMode = false }) { Text("Category limit") }
                                    Button(onClick = { search = ""; appMode = true }) { Text("App limit") }
                                } else {
                                    Button(onClick = { search = ""; appMode = false }) { Text("Category limit") }
                                    FilledTonalButton(onClick = { search = ""; appMode = true }) { Text("App limit") }
                                }
                            }
                            ActiveOnlyFilter(activeOnly, limitedCount,
                                onToggle = { activeOnly = !activeOnly })
                        }
                    }
                    settings.focus?.let { session ->
                        item {
                            Text("${session.name} until ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(session.untilMs))}",
                                color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    items(settings.ledger.pending.entries.toList()) { (key, change) ->
                        val target = key.substringAfter(':')
                        val window = if (key.startsWith("window:")) settings.ledger.active[key]?.let(::decodeWindow) else null
                        val name = if (window != null) labels[window.target] ?: window.target
                            else labels[target] ?: presets[target]?.name ?: key.substringBefore(':')
                        val description = when {
                            window == null -> "${key.substringBefore(':')} change"
                            change.value == null -> "Schedule removal"
                            else -> "Schedule change"
                        }
                        val due = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(change.dueMs))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            settings.icons[target]?.let { CategoryIcon(it, Modifier.padding(end = 8.dp), seriesColor(target)) }
                            Text("$name · $description\n$due", Modifier.weight(1f))
                            TextButton(onClick = { viewModel.cancel(key) }) { Text("Cancel") }
                        }
                    }
                        if (appsMode) {
                            item { OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(),
                                singleLine = true, label = { Text("Search apps") }) }
                            if (installed == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        } else {
                            item { OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(),
                                singleLine = true, label = { Text("Search categories") }) }
                            item {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Categories", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                                    TextButton(onClick = { editor = "name:" }, modifier = Modifier.heightIn(min = 48.dp)) {
                                        Text("+", style = MaterialTheme.typography.headlineSmall,
                                            modifier = Modifier.semantics { contentDescription = "New category" })
                                    }
                                }
                            }
                            if (installed == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                            val showFinance = settings.names.values.none { it.equals("Finance", true) }
                            if (showFinance || suggestions.isNotEmpty()) item {
                                Column {
                                    if (showFinance) {
                                        val finance = suggestions.filterValues { it == "Finance" }.keys
                                            .filter { it !in policy.categories && "category:$it" !in settings.ledger.pending }
                                        TextButton(enabled = installed != null, onClick = {
                                            val id = if ("@autoFinance" in settings.names) "@${java.util.UUID.randomUUID()}" else "@autoFinance"
                                            editor = "finance:$id"
                                        }) {
                                            CategoryIcon("Wallet", Modifier.padding(end = 8.dp).size(22.dp), seriesColor("@autoFinance"))
                                            Text("Add Finance · ${finance.size} suggested apps")
                                        }
                                    }
                                    if (suggestions.isNotEmpty()) {
                                        TextButton(onClick = { confirm = "suggest" }) { Text("Use suggested groups") }
                                    }
                                }
                            }
                        }
                        val targets = if (appsMode) {
                            apps.keys.filter {
                                (it.contains(search, true) || apps.getValue(it).contains(search, true)) &&
                                    (!activeOnly || it in policy.limits)
                            }.sortedWith(compareByDescending<String> { it in policy.limits }.thenBy { apps[it] ?: it })
                        } else {
                            settings.names.keys.filter {
                                (it.contains(search, true) || labels[it]?.contains(search, true) == true) &&
                                    (!activeOnly || it in policy.limits)
                            }.sortedBy { labels[it] ?: it }
                        }
                        if (targets.isEmpty() && (!appsMode || installed != null)) item {
                            Text(when {
                                appsMode -> "No matching apps"
                                activeOnly -> "No active category limits"
                                else -> "No categories yet. Tap + to create one."
                            }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        items(targets, key = { it }) { id ->
                            val limit = policy.limits[id]
                            val group = policy.categories[id]
                            val status = when {
                                id == self -> if (id in policy.excluded) "Excluded" else "Tracked"
                                limit == 0 -> "Always blocked"
                                id in policy.excluded -> "Excluded"
                                limit != null -> "$limit min/day"
                                else -> if (appsMode) "Set limit" else "No limit"
                            }
                            val tint = seriesColor(group ?: id)
                            Column(Modifier.fillMaxWidth().semantics {
                                if (!id.startsWith("@") && !showAppNames) contentDescription = labels[id] ?: id
                            }.clip(RoundedCornerShape(20.dp))
                                .background(if (appsMode) MaterialTheme.colorScheme.surface else tint.copy(alpha = .09f)).clickable {
                                if (id.startsWith("@")) viewModel.loadInventory()
                                editor = if (id.startsWith("@")) "members:$id" else "limit:$id"
                            }.padding(top = 16.dp, bottom = if (appsMode) 16.dp else 0.dp)) {
                                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (!id.startsWith("@")) {
                                        InstalledIcon(id)
                                        Spacer(Modifier.width(8.dp))
                                    } else CategoryIcon(settings.icons[id], Modifier.padding(end = 12.dp).size(36.dp), tint)
                                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                        if (id.startsWith("@") || showAppNames)
                                            Text(labels[id] ?: id, style = MaterialTheme.typography.titleMedium)
                                        val info = if (id.startsWith("@")) "${counts[id] ?: 0} apps"
                                            else group?.let { settings.names[it] }
                                        if (info != null) Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (group != null) CategoryIcon(settings.icons[group], Modifier.padding(end = 4.dp).size(16.dp), tint)
                                            Text(info, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Text(status, color = MaterialTheme.colorScheme.primary)
                                }
                                if (limit != null && limit > 0 && id !in policy.excluded) {
                                    today?.let { AppLimitProgressBar(policy.consumed(id, it), limit, Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) }
                                        ?: Text("Usage unavailable", Modifier.padding(horizontal = 12.dp))
                                }
                                if (!appsMode && id.startsWith("@")) TextButton(onClick = { confirm = "name:$id" },
                                    modifier = Modifier.align(Alignment.End), contentPadding = PaddingValues(horizontal = 12.dp)) {
                                    Text("Remove")
                                }
                            }
                            if (appsMode) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        if (!appsMode && timeline.isNotEmpty()) {
                            item(key = "upcoming-heading") {
                                Text("Upcoming changes", Modifier.padding(top = 20.dp),
                                    style = MaterialTheme.typography.titleLarge)
                            }
                            val count = if (timelineExpanded) timeline.size else visibleUpcomingCount(timeline, timelineNow)
                            items(timeline.take(count), key = { "upcoming:${it.id}" }) { change ->
                                UpcomingRow(change, labels, presets.mapValues { it.value.name }) { viewModel.cancel(it) }
                            }
                            if (count < timeline.size) item(key = "upcoming-more") {
                                TextButton(onClick = { timelineExpanded = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("Show more")
                                }
                            }
                        }
                    if (appsMode) return@LazyColumn
                    item(key = "heading:window") {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Schedule", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                            TextButton(onClick = { editor = "window:" }) {
                                Text("New schedule")
                            }
                        }
                    }
                    val entries = settings.ledger.active.section("window")
                    if (entries.isEmpty()) item {
                        Text("Block an app or category on a repeating schedule. Times are local to this phone.")
                    }
                    items(entries.entries.toList(), key = { "window:${it.key}" }) { (id, encoded) ->
                        val key = "window:$id"
                        val window = remember(encoded) { decodeWindow(encoded) }
                        val target = window.target
                        val now by produceState(ZonedDateTime.now()) {
                            while (true) {
                                delay(60_000L - System.currentTimeMillis() % 60_000L)
                                value = ZonedDateTime.now()
                            }
                        }
                        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (target.startsWith("@")) CategoryIcon(settings.icons[target], Modifier.size(24.dp), seriesColor(target))
                                    else InstalledIcon(target, 28.dp)
                                    Text(labels[target] ?: target, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                }
                                Text("${scheduleTime(window.startMinute)} to ${scheduleTime(window.endMinute)}",
                                    style = MaterialTheme.typography.titleLarge)
                                Text(scheduleDays(window.weekdays))
                                Text(scheduleLength(window.startMinute, window.endMinute), style = MaterialTheme.typography.bodySmall)
                                if (window.activeUntil(now) != null) Text("Active now", color = MaterialTheme.colorScheme.primary)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    TextButton(onClick = { editor = key }) { Text("Edit") }
                                    TextButton(onClick = { confirm = key }) { Text("Remove") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    editor?.let { key ->
        val finance = key.startsWith("finance:")
        if (installed == null && !key.startsWith("limit:")) {
            LaunchedEffect(key) { viewModel.loadInventory() }
            AlertDialog(onDismissRequest = { editor = null }, title = { Text("Loading apps…") },
                text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
                confirmButton = { TextButton(onClick = { editor = null }) { Text("Cancel") } })
        } else {
            RuleEditor(key, settings, activeLabels + apps,
                { editor = null }, viewModel::save,
                if (finance) suggestions.filterValues { it == "Finance" }.keys.filter {
                    it !in policy.categories && "category:$it" !in settings.ledger.pending
                } else emptyList())
        }
    }
    confirm?.let { action ->
        val window = if (action.startsWith("window:")) settings.ledger.active[action]?.let(::decodeWindow) else null
        val message = when {
            window != null -> "Remove schedule for ${labels[window.target] ?: window.target}?"
            action == "suggest" -> "Group unassigned apps using Android categories and Finance suggestions for banking, investing and wallets? Existing assignments stay unchanged."
            else -> "Remove this rule? Protected changes will wait for the configured delay."
        }
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(message) },
            text = if (window == null) null else ({
                val wait = if (settings.ledger.active["protect:focus"] == "1") settings.ledger.delayDays else 0
                Text("${scheduleDays(window.weekdays)}\n${scheduleTime(window.startMinute)} to ${scheduleTime(window.endMinute)}" +
                    "\n${scheduleLength(window.startMinute, window.endMinute)}" +
                    if (wait > 0) "\nThe schedule stays in effect for ${wait * 24} hours." else "")
            }),
            confirmButton = { TextButton(onClick = {
                when {
                    action == "suggest" -> viewModel.suggest()
                    else -> viewModel.save(mapOf(action to null))
                }
                confirm = null
            }) { Text(if (window != null) "Remove" else "Confirm") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}

private class FilterTipPosition(private val density: Density) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
                                   layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val margin = with(density) { 8.dp.roundToPx() }
        val gap = with(density) { 8.dp.roundToPx() }
        val maxX = (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin)
        val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(margin, maxX)
        val above = anchorBounds.top - popupContentSize.height - gap
        val y = if (above >= margin) above
            else (anchorBounds.bottom + gap)
                .coerceAtMost((windowSize.height - popupContentSize.height - margin).coerceAtLeast(margin))
        return IntOffset(x, y)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActiveOnlyFilter(checked: Boolean, count: Int, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var tip by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val ink by animateColorAsState(
        if (checked) colors.primary else colors.onSurfaceVariant, label = "Filter ink")
    Box(Modifier.size(48.dp)
        .combinedClickable(
            onClick = { tip = false; onToggle() },
            onLongClick = { tip = true },
            onClickLabel = if (checked) "Show all" else "Show active limits only",
            onLongClickLabel = "What does this do?"
        )
        .semantics {
            contentDescription = "Active only filter"
            stateDescription = if (checked) "On" else "Off"
            customActions = listOf(CustomAccessibilityAction("What does this do?") { tip = true; true })
        }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(24.dp)) {
            val w = size.width
            val h = size.height
            fun tier(top: Float, bottom: Float, topLeft: Float, topRight: Float,
                     bottomLeft: Float, bottomRight: Float) = Path().apply {
                moveTo(w * topLeft, h * top)
                lineTo(w * topRight, h * top)
                lineTo(w * bottomRight, h * bottom)
                lineTo(w * bottomLeft, h * bottom)
                close()
            }
            val tiers = listOf(
                tier(.12f, .30f, .08f, .92f, .26f, .74f),
                tier(.40f, .54f, .30f, .70f, .38f, .62f),
                tier(.64f, .78f, .41f, .59f, .43f, .57f)
            )
            val stroke = Stroke(width = 1.5.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round)
            if (checked) {
                tiers.forEach { drawPath(it, ink) }
                val drop = Path().apply {
                    moveTo(w * .5f, h * .84f)
                    cubicTo(w * .56f, h * .89f, w * .55f, h * .94f, w * .5f, h * .94f)
                    cubicTo(w * .45f, h * .94f, w * .44f, h * .89f, w * .5f, h * .84f)
                    close()
                }
                drawPath(drop, ink)
            } else {
                tiers.forEach { drawPath(it, ink, style = stroke) }
            }
        }
        Text(count.toString(), Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"), color = ink)
        if (tip) Popup(
            popupPositionProvider = remember(density) { FilterTipPosition(density) },
            onDismissRequest = { tip = false },
            properties = PopupProperties(focusable = true, dismissOnClickOutside = true, dismissOnBackPress = true)
        ) {
            Surface(shape = RoundedCornerShape(8.dp), color = colors.inverseSurface,
                contentColor = colors.inverseOnSurface, shadowElevation = 6.dp) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 240.dp)) {
                    Text(if (checked) "Active only is on" else "Showing all limits",
                        style = MaterialTheme.typography.labelLarge)
                    Text("The number counts limits that are set. Tap the funnel to " +
                        if (checked) "show every limit." else "show only limits that are set.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
fun PresetContent(viewModel: BlocklistViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val installed by viewModel.apps.collectAsStateWithLifecycle()
    val activeLabels by viewModel.activeLabels.collectAsStateWithLifecycle()
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    val labels = settings.names + activeLabels + installed.orEmpty()
    val presets = settings.presets
    LaunchedEffect(Unit) { viewModel.loadInventory() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Focus presets", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = { editor = "preset:" }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("New preset")
        }
    }
    if (presets.isEmpty()) Text("Pause selected distractions for a set time.",
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    presets.forEach { (id, preset) ->
        PresetRow(preset.name, preset.minutes, preset.targets, settings.names, settings.icons, labels,
            settings.focus == null, { confirm = "start:$id" }, { editor = "preset:$id" },
            { confirm = "preset:$id" })
    }
    editor?.let { key ->
        if (installed == null) {
            AlertDialog(onDismissRequest = { editor = null }, title = { Text("Loading apps…") },
                text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
                confirmButton = { TextButton(onClick = { editor = null }) { Text("Cancel") } })
        } else {
            RuleEditor(key, settings, activeLabels + installed.orEmpty(), { editor = null }, viewModel::save)
        }
    }
    confirm?.let { action ->
        val preset = presets[action.substringAfter(':')]
        val message = if (action.startsWith("start:"))
            "Start ${preset?.name} for ${preset?.minutes} minutes? It cannot end early."
        else "Remove this rule? Protected changes will wait for the configured delay."
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(message) },
            confirmButton = { TextButton(onClick = {
                if (action.startsWith("start:")) viewModel.start(action.substringAfter(':'))
                else viewModel.save(mapOf(action to null))
                confirm = null
            }) { Text("Confirm") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}

@Composable
private fun PresetRow(name: String, minutes: Int, targets: Set<String>, names: Map<String, String>,
                      icons: Map<String, String>, labels: Map<String, String>, enabled: Boolean,
                      start: () -> Unit, edit: () -> Unit, remove: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("$name · $minutes min", style = MaterialTheme.typography.titleMedium)
        targets.filter { it in names }.forEach { target ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryIcon(icons[target], Modifier.padding(end = 8.dp).size(22.dp), seriesColor(target))
                Text(names.getValue(target))
            }
        }
        val packages = targets.filterNot { it in names }
        if (packages.isNotEmpty()) Text(packages.joinToString { labels[it] ?: it },
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            FilledTonalButton(onClick = start, enabled = enabled) { Text("Start") }
            TextButton(onClick = edit) { Text("Edit") }
            TextButton(onClick = remove) { Text("Remove") }
        }
        HorizontalDivider()
    }
}

@Composable
private fun upcomingValue(key: String, value: String?, labels: Map<String, String>): String {
    if (value == null) return "None"
    return when (key.substringBefore(':')) {
        "limit" -> value.toIntOrNull()?.takeIf { it in 0..1440 }
            ?.let { if (it == 0) "Always blocked" else "$it min/day" } ?: "Unknown"
        "window" -> {
            val rule = remember(value) { runCatching { decodeWindow(value) }.getOrNull() }
            if (rule == null) "Unknown schedule" else
                "${labels[rule.target] ?: rule.target}, ${scheduleDays(rule.weekdays)}, ${scheduleTime(rule.startMinute)} to ${scheduleTime(rule.endMinute)}"
        }
        "protect", "exclude", "relax" -> when (value) {
            "1" -> "On"
            "0" -> "Off"
            else -> "Unknown"
        }
        "delay" -> value.toIntOrNull()?.takeIf { it in 0..7 }?.let {
            "$it ${if (it == 1) "day" else "days"}"
        } ?: "Unknown"
        "category" -> (labels[value] ?: value).take(80).ifBlank { "Unknown" }
        else -> "Changed"
    }
}

@Composable
private fun upcomingDetail(key: String, before: String?, after: String?, labels: Map<String, String>): String {
    val kind = key.substringBefore(':')
    if (kind !in setOf("limit", "window", "protect", "exclude", "relax", "delay", "category")) {
        return when {
            after == null -> "Removed"
            before == null -> "Added"
            else -> "Updated"
        }
    }
    val old = if (before == null && kind in setOf("protect", "exclude", "relax")) "Off"
        else upcomingValue(key, before, labels)
    val new = if (after == null && kind in setOf("protect", "exclude", "relax")) "Off"
        else upcomingValue(key, after, labels)
    return "$old → $new"
}

@Composable
private fun UpcomingRow(change: UpcomingChange, labels: Map<String, String>, presets: Map<String, String>,
                        cancel: (String) -> Unit) {
    val key = change.pendingKey
    val title = labels[change.target] ?: presets[change.target] ?: change.target
    val formatter = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    val whenText = formatter.format(Date(change.eventMs))
    val detail = change.interval?.let {
        if (it.active) "Active until ${formatter.format(Date(it.endMs))}"
        else "${formatter.format(Date(it.startMs))} to ${formatter.format(Date(it.endMs))}"
    } ?: if (key != null) upcomingDetail(key, change.before, change.after, labels) else "Rule change"
    val description = "$whenText. $title. $detail"
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clearAndSetSemantics {
        contentDescription = description
        if (key != null) onClick(label = "Cancel change") { cancel(key); true }
    }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(whenText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        if (key != null) TextButton(onClick = { cancel(key) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Cancel")
        }
    }
}
