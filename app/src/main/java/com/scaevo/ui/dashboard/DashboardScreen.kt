package com.scaevo.ui.dashboard

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scaevo.blocking.AppBlockingAccessibilityService
import com.scaevo.data.settings.DensityMode
import com.scaevo.data.settings.weekStart
import com.scaevo.ui.components.*
import com.scaevo.ui.report.Period
import com.scaevo.ui.report.Report
import com.scaevo.ui.report.ReportRange
import com.scaevo.ui.theme.LocalAppearance
import com.scaevo.ui.theme.rememberChartColors
import com.scaevo.ui.theme.seriesColor
import com.scaevo.ui.utils.formatDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val GRAPH_WEEKS = 8

@Composable
fun DashboardScreen(viewModel: DashboardViewModel, onNavigateToAppDetail: (ReportRange, String) -> Unit,
                    refreshRevision: Int = 0) {
    val appearance = LocalAppearance.current
    val connected by AppBlockingAccessibilityService.connected.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var lastDefault by rememberSaveable { mutableStateOf(appearance.weeklyLaunch) }
    var weekly by rememberSaveable { mutableStateOf(appearance.weeklyLaunch) }
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(appearance.weeklyLaunch) {
        if (lastDefault != appearance.weeklyLaunch) {
            lastDefault = appearance.weeklyLaunch
            weekly = lastDefault
            selected = null
        }
    }
    var search by rememberSaveable { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    val today = remember(revision, refreshRevision) { LocalDate.now() }
    val anchor = selected?.let { minOf(today, LocalDate.ofEpochDay(it)) } ?: today
    val range = ReportRange.calendar(if (weekly) Period.Week else Period.Day, anchor, appearance.weekStart)
    fun shift(n: Long) {
        val next = range.shift(n)
        if (next.start <= today && next.start.toEpochDay() >= 0)
            selected = if (next.end >= today) null else next.start.toEpochDay()
    }
    val graphRange = remember(range, weekly, today) {
        if (!weekly) range
        else ReportRange(Period.Week, range.start.minusWeeks((GRAPH_WEEKS - 1).toLong()), minOf(today, range.end))
    }
    var data by remember(range) { mutableStateOf<Report?>(null) }
    var graphData by remember(graphRange) { mutableStateOf<Report?>(null) }
    var failed by remember(range) { mutableStateOf(false) }
    LaunchedEffect(range, graphRange, revision, refreshRevision, settings.revision) {
        failed = false
        try {
            data = viewModel.load(range)
            graphData = if (weekly) viewModel.load(graphRange) else null
        }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true; data = null }
        val midnight = today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        delay((midnight - System.currentTimeMillis()).coerceAtLeast(1L))
        revision++
    }
    val colors = MaterialTheme.colorScheme
    val date = remember { DateTimeFormatter.ofPattern("EEE, d MMM yyyy") }
    val report = data
    val query = search.trim()
    val grouped = report != null && report.groups.isNotEmpty() && appearance.listCategories
    val matches = remember(query, report, grouped, settings.names) {
        report?.apps.orEmpty().filter {
            it.appLabel.contains(query, true) || it.packageName.contains(query, true) ||
                (grouped && (settings.names[report?.policy?.categories?.get(it.packageName).orEmpty()] ?: "Other")
                    .contains(query, true))
        }
    }
    val groups = remember(matches, report) {
        if (report == null || report.groups.isEmpty()) emptyMap()
        else matches.groupBy { report.policy.categories[it.packageName].orEmpty() }
    }
    val chartIds = remember(report) {
        if (report == null) emptyList()
        else if (report.groups.isEmpty()) report.apps.map { it.packageName }
        else report.groups.entries.sortedByDescending { entry -> entry.value.sumOf { it.totalForegroundMs } }
            .map { it.key }
    }
    val chartColors = rememberChartColors(chartIds)
    val live = !weekly && range.start == today
    val period = if (live) "today" else if (weekly) "week" else "day"
    val compact = appearance.density == DensityMode.Compact
    val sectionGap = if (compact) 20.dp else 28.dp
    val rowGap = if (compact) 4.dp else 8.dp
    LazyColumn(Modifier.fillMaxSize().subtabMotion(weekly, report != null && (!weekly || graphData != null)),
        verticalArrangement = Arrangement.spacedBy(rowGap),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
        item {
            if (!connected) TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                Text("Blocking disconnected · Check access", color = colors.error)
            }
            SegmentBar(listOf("Daily", "Weekly"), if (weekly) 1 else 0,
                Modifier.padding(top = 8.dp, bottom = if (compact) 8.dp else 12.dp)) {
                weekly = it == 1
            }
            Row(Modifier.fillMaxWidth().pointerInput(range, today) {
                var distance = 0f
                detectHorizontalDragGestures(onDragStart = { distance = 0f }, onDragEnd = {
                    if (kotlin.math.abs(distance) > 48.dp.toPx()) shift(if (distance < 0) -1 else 1)
                }) { _, delta -> distance += delta }
            }, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { shift(-1) }, enabled = range.shift(-1).start.toEpochDay() >= 0) {
                    Icon(Icons.Default.ChevronLeft, "Previous $period")
                }
                TextButton(onClick = { selected = null }, modifier = Modifier.weight(1f)) {
                    Text(if (!weekly) date.format(anchor) else "${date.format(range.start)} – ${date.format(minOf(today, range.end))}",
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                IconButton(onClick = { shift(1) }, enabled = range.end < today) {
                    Icon(Icons.Default.ChevronRight, "Next $period")
                }
            }
        }
        if (failed) item { TextButton(onClick = { revision++ }) { Text("Usage unavailable · Retry") } }
        else if (report == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if (report.days.size == report.missing && report.apps.isEmpty()) item {
            Text("No records for this $period", color = colors.onSurfaceVariant)
        } else {
            item {
                Text(formatDuration(report.total), style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"))
                Spacer(Modifier.height(rowGap))
                val blocks = report.days.mapNotNull { it.blocks }.sum()
                Text("${report.days.sumOf { it.unlocks ?: 0 }} unlocks   ·   ${report.apps.sumOf { it.launchCount }} opens   ·   $blocks blocks",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (report.missing > 0) Text("${report.missing} missing or partial days", color = colors.primary)
                Spacer(Modifier.height(sectionGap))
                if (weekly && graphData == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else UsageGraph((if (weekly) graphData else report) ?: report, weekly, appearance.weekStart,
                    inlineHourToggle = true)
                Spacer(Modifier.height(sectionGap))
                MostUsedHeader(if (grouped) "Search categories" else "Search apps", search) { search = it }
                Spacer(Modifier.height(8.dp))
            }
            if (matches.isEmpty()) item {
                Text(if (query.isBlank()) "No apps recorded" else if (grouped) "No matching apps or categories" else "No matching apps")
            }
            if (!grouped) items(matches, key = { it.packageName }) { app ->
                RankedApp(app, report.total, limit = report.policy.limits[app.packageName]?.takeIf { live },
                    color = chartColors[app.packageName] ?: seriesColor(app.packageName), period = period,
                    compactMeter = true) { onNavigateToAppDetail(range, app.packageName) }
            } else items(report.groups.keys.filter { it in groups }, key = { "group:$it" }) { id ->
                val members = report.groups.getValue(id)
                val label = settings.names[id] ?: "Other"
                val color = chartColors[id] ?: seriesColor(id)
                val limit = report.policy.limits[id]?.takeIf { live }
                val actual = members.sumOf { it.totalForegroundMs }
                val offset = if (limit != null && limit > 0) report.policy.spentFloors[id] ?: 0L else 0L
                var expanded by rememberSaveable(id) { mutableStateOf(false) }
                UsageMeter(label, actual, members.sumOf { it.launchCount }, report.total, limit, color, period,
                    if (offset > 0) "Budget includes ${formatDuration(offset)} from former members" else null,
                    expanded = expanded || query.isNotEmpty(), consumed = actual + offset, symbol = settings.icons[id],
                    compactMeter = true) {
                    if (query.isNotEmpty()) { search = ""; expanded = false } else expanded = !expanded
                }
                AnimatedVisibility(visible = expanded || query.isNotEmpty()) {
                    Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(rowGap)) {
                        groups[id].orEmpty().forEach { app ->
                            key(app.packageName) {
                                val own = report.policy.limits[app.packageName]?.takeIf { live }
                                val left = limit?.let { it * 60_000L - actual - offset }
                                val detail = when {
                                    limit == 0 -> "Category blocked"
                                    left == null -> null
                                    left <= 0 -> "Shared limit reached"
                                    own == null || left < own * 60_000L - app.totalForegroundMs -> "${formatDuration(left)} left in $label"
                                    else -> null
                                }
                                RankedApp(app, report.total, detail, own, color, period, compactMeter = true) {
                                    onNavigateToAppDetail(range, app.packageName)
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant)
            }
        }
    }
}

@Composable
private fun MostUsedHeader(searchLabel: String, search: String, onSearch: (String) -> Unit) {
    val title = "Most used"
    val titleStyle = MaterialTheme.typography.headlineSmall
    val fieldStyle = MaterialTheme.typography.bodyLarge
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val titleSize = measurer.measure(title, titleStyle).size
    // Placeholder, a little breathing room, and two extra letters on each side.
    val letter = measurer.measure("M", fieldStyle).size.width
    val fieldWidth = with(density) {
        (measurer.measure(searchLabel, fieldStyle).size.width + 4 * letter + 2 * 12.dp.roundToPx()).toDp()
    }
    val fieldHeight = with(density) { titleSize.height.toDp() }
    val titleWidth = with(density) { titleSize.width.toDp() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = titleWidth + 12.dp + fieldWidth > maxWidth
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (stack) Text(title, style = titleStyle)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically) {
                if (!stack) Text(title, Modifier.weight(1f), style = titleStyle)
                BasicTextField(
                    value = search, onValueChange = onSearch, singleLine = true,
                    modifier = Modifier.width(fieldWidth).height(fieldHeight)
                        .semantics { contentDescription = searchLabel },
                    textStyle = fieldStyle.copy(color = colors.onSurface, textAlign = TextAlign.Center),
                    cursorBrush = SolidColor(colors.primary),
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxSize().border(1.dp, colors.outline, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                            if (search.isEmpty()) {
                                Text(searchLabel, Modifier.fillMaxWidth(), style = fieldStyle,
                                    color = colors.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1)
                            }
                            inner()
                        }
                    })
            }
        }
    }
}
