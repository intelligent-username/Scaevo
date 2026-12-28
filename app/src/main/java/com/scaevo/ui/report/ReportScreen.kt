package com.scaevo.ui.report

import android.app.DatePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.scaevo.ui.components.UsageGraph
import com.scaevo.ui.components.SegmentBar
import com.scaevo.ui.components.subtabMotion
import com.scaevo.ui.theme.LocalAppearance
import com.scaevo.ui.theme.seriesColor
import com.scaevo.data.settings.weekStart
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scaevo.ui.components.RankedApp
import com.scaevo.ui.components.CategoryIcon
import com.scaevo.ui.components.InstalledIcon
import com.scaevo.ui.components.UsageMeter
import com.scaevo.ui.utils.formatDuration
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

@Composable
private fun ReportClockEffect(clock: ZonedDateTime, refresh: () -> Unit) {
    val context = LocalContext.current
    val invalidate by rememberUpdatedState(refresh)
    LifecycleResumeEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = invalidate()
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        invalidate()
        onPauseOrDispose { context.unregisterReceiver(receiver) }
    }
    LaunchedEffect(clock) {
        val midnight = clock.toLocalDate().plusDays(1).atStartOfDay(clock.zone).toInstant()
        kotlinx.coroutines.delay((midnight.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(1))
        invalidate()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportScreen(
    viewModel: ReportViewModel, initial: ReportRange, pkg: String?,
    back: () -> Unit, drill: (ReportRange, String?) -> Unit, nested: Boolean = pkg != null,
    showRootTitle: Boolean = true
) {
    val context = LocalContext.current
    val weekStart = LocalAppearance.current.weekStart
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var revision by remember { mutableIntStateOf(0) }
    val clock = remember(revision) { ZonedDateTime.now() }
    ReportClockEffect(clock) { revision++ }
    val today = clock.toLocalDate()
    var followToday by rememberSaveable {
        mutableStateOf(!nested && initial.period != Period.Custom && today in initial.start..initial.end)
    }
    var period by rememberSaveable { mutableStateOf(initial.period) }
    var start by rememberSaveable { mutableStateOf(initial.start.toEpochDay()) }
    var finish by rememberSaveable { mutableStateOf(initial.end.toEpochDay()) }
    val range = if (followToday) ReportRange.calendar(period, today, weekStart)
        else ReportRange(period, LocalDate.ofEpochDay(start), LocalDate.ofEpochDay(finish))
    val dateFormat = remember { DateTimeFormatter.ofPattern("d MMM yyyy") }
    fun select(value: ReportRange) {
        followToday = value.period != Period.Custom && today in value.start..value.end
        period = value.period
        start = value.start.toEpochDay()
        finish = value.end.toEpochDay()
    }
    val picker = remember(context, revision) { mutableStateOf<DatePickerDialog?>(null) }
    DisposableEffect(picker) { onDispose { picker.value?.dismiss() } }
    fun pick(date: LocalDate, minimum: LocalDate, done: (LocalDate) -> Unit) {
        val selected = date.coerceIn(minimum, today)
        picker.value = DatePickerDialog(context, { _, year, month, day -> done(LocalDate.of(year, month + 1, day)) },
            selected.year, selected.monthValue - 1, selected.dayOfMonth).apply {
            datePicker.minDate = minimum.atStartOfDay(clock.zone).toInstant().toEpochMilli()
            datePicker.maxDate = clock.toInstant().toEpochMilli()
            show()
        }
    }
    fun choose(type: Period) {
        pick(range.start, LocalDate.of(1970, 1, 1)) { from ->
            if (type == Period.Custom) pick(maxOf(from, minOf(today, range.end)), from) { to ->
                select(ReportRange(type, from, to))
            } else select(ReportRange.calendar(type, from, weekStart))
        }
    }
    var report by remember(range, revision, pkg, settings.revision) { mutableStateOf<Report?>(null) }
    var failed by remember(range, revision, pkg, settings.revision) { mutableStateOf(false) }
    LaunchedEffect(range, revision, pkg, settings.revision) {
        val captured = ZonedDateTime.now()
        if (captured.zone != clock.zone || captured.toLocalDate() != today) {
            revision++
            return@LaunchedEffect
        }
        try {
            report = viewModel.load(range, pkg, captured)
            if (report == null) revision++
        }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
    }
    val colors = MaterialTheme.colorScheme
    Scaffold(topBar = {
        if (nested || showRootTitle) TopAppBar(title = { Text(report?.apps?.firstOrNull()?.appLabel?.takeIf { pkg != null }
            ?: pkg ?: "Reports", maxLines = 1) }, navigationIcon = {
            if (nested) IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        })
    }) { inset ->
        val content = Modifier.fillMaxSize().padding(inset).subtabMotion(period, report != null)
        androidx.compose.runtime.key(range) {
            LazyColumn(content, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                item {
                    SegmentBar(Period.entries.map { it.name }, period.ordinal) { index ->
                        val type = Period.entries[index]
                        if (type == Period.Custom) choose(type)
                        else select(ReportRange.calendar(type, minOf(today, range.end), weekStart))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { select(range.shift(-1)) }, enabled = range.shift(-1).start.toEpochDay() >= 0) {
                            Icon(Icons.Default.ChevronLeft, "Earlier period")
                        }
                        TextButton(onClick = { choose(period) }, modifier = Modifier.weight(1f)) {
                            AnimatedContent(range, label = "Date range") {
                                Text(if (it.count == 1L) it.start.format(dateFormat)
                                    else "${it.start.format(dateFormat)} – ${minOf(it.end, today).format(dateFormat)}")
                            }
                        }
                        IconButton(onClick = { select(range.shift(1)) }, enabled = range.shift(1).start <= today) {
                            Icon(Icons.Default.ChevronRight, "Later period")
                        }
                    }
                }
                val data = report
                if (failed) item { TextButton(onClick = { revision++ }) { Text("Couldn’t load usage · Retry") } }
                else if (data == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                else {
                    val known = data.days.size - data.missing
                    item {
                        Text("Total usage", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                        Text(if (known == 0 && data.apps.isEmpty()) "No records" else formatDuration(data.total),
                            style = MaterialTheme.typography.displayMedium)
                        Text("$known of ${data.days.size} days recorded" +
                            if (data.missing > 0) " · Partial total" else if (data.days.any { it.live }) " · Through now" else "",
                            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        if (known > 0) {
                            val opens = data.apps.sumOf { it.launchCount.toLong() }
                            Text(if (pkg == null) "$opens opens · ${data.days.sumOf { it.unlocks?.toLong() ?: 0L }} unlocks"
                                else "$opens opens", Modifier.padding(top = 12.dp),
                                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            val blocks = data.days.mapNotNull { it.blocks }.sum()
                            if (pkg == null && blocks > 0) Text("$blocks recorded blocks")
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    val single = data.days.singleOrNull()
                    val matched = (data.insights?.comparedDays ?: 0) > 0
                    val showTimeline = data.days.size in 1..7 && known > 0
                    if (matched) item { ComparisonChart(data, range) }
                    else if (showTimeline) item {
                        UsageGraph(data, period == Period.Week || data.days.size > 1)
                    }
                    item { InsightPanel(data, pkg) }
                    if (matched && showTimeline) item {
                        Text("Usage over time", style = MaterialTheme.typography.titleLarge)
                        UsageGraph(data, period == Period.Week || data.days.size > 1)
                    }
                    if (pkg == null && data.apps.isNotEmpty()) {
                        val live = single?.live == true
                        val periodLabel = if (live) "today" else "period"
                        if (data.groups.isNotEmpty()) {
                            item { Text("Categories", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.titleLarge) }
                            val measured = data.apps.associate { it.packageName to it.totalForegroundMs }
                            items(data.groups.entries.toList(), key = { "group:${it.key}" }) { (id, members) ->
                                var expanded by rememberSaveable(id) { mutableStateOf(false) }
                                val color = seriesColor(id)
                                val limit = data.policy.limits[id]?.takeIf { live }
                                val used = if (limit != null && limit > 0) data.policy.consumed(id, measured)
                                    else members.sumOf { it.totalForegroundMs }
                                val actual = members.sumOf { it.totalForegroundMs }
                                UsageMeter(data.settings.names[id] ?: "Other", actual, members.sumOf { it.launchCount },
                                    data.total, limit, color, periodLabel, if (used != actual) "Includes former members in budget" else null,
                                    expanded = expanded, consumed = used, symbol = data.settings.icons[id]) { expanded = !expanded }
                                androidx.compose.animation.AnimatedVisibility(expanded) {
                                    Column(Modifier.padding(start = 20.dp)) {
                                        members.forEach { app ->
                                            RankedApp(app, data.total, limit = data.policy.limits[app.packageName]?.takeIf { live },
                                                color = color, period = periodLabel) { drill(range, app.packageName) }
                                        }
                                    }
                                }
                            }
                        } else {
                        item { Text("Most used", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.titleLarge) }
                        items(data.apps, key = { it.packageName }) { app ->
                            RankedApp(app, data.total, limit = data.policy.limits[app.packageName]?.takeIf { live },
                                period = periodLabel) { drill(range, app.packageName) }
                        }
                        }
                    }
                    if (pkg != null) item { Text(pkg, Modifier.padding(vertical = 16.dp), color = colors.onSurfaceVariant) }
                    if (data.days.size > 1) {
                        item { Text("Days", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.titleLarge) }
                        val max = data.days.maxOf { it.total }.coerceAtLeast(1)
                        items(data.days, key = { it.date.toEpochDay() }) { day ->
                            Column(Modifier.fillMaxWidth().clickable { drill(ReportRange.calendar(Period.Day, day.date), pkg) }
                                .heightIn(min = 56.dp).padding(vertical = 12.dp)) {
                                Row {
                                    Text(day.date.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy")), Modifier.weight(1f))
                                    Text(if (day.unlocks == null) "Missing" else formatDuration(day.total))
                                }
                                if (day.unlocks != null) LinearProgressIndicator(progress = { day.total.toFloat() / max },
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp), trackColor = colors.surfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InsightPanel(data: Report, pkg: String?) {
    val insights = data.insights ?: return
    val colors = MaterialTheme.colorScheme
    val days = insights.comparedDays
    val names = data.settings.names
    val grouped = remember(data) {
        if (names.isEmpty()) emptyMap()
        else insights.deltas.entries.groupBy { entry ->
            data.policy.categories[entry.key]?.takeIf { it in names }.orEmpty()
        }
            .mapValues { (_, records) -> records.sumOf { it.value } }
    }
    fun delta(ms: Long) = when {
        ms == 0L -> "No change"
        else -> "${formatDuration(abs(ms))} ${if (ms > 0) "more" else "less"}"
    }
    Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = RoundedCornerShape(20.dp), color = colors.surfaceVariant) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("What changed", style = MaterialTheme.typography.titleLarge)
            if (days == 0) Text("No matching dates yet. Comparisons need records for both periods.",
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            else {
                Text(delta(insights.deltas.values.sum()), color = colors.primary,
                    style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"))
                if (days < data.days.size || insights.matchedCutoff != null)
                    Text("Only matching dates and completed hours count toward this change.",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            }
        }
        if (days > 0 && pkg == null) {
            InsightSection("Biggest changes", "Categories and apps") {
                    val groups = grouped.entries.filter { it.value != 0L }.sortedByDescending { abs(it.value) }.take(3)
                    if (groups.isNotEmpty()) InsightHeading("By current category")
                    groups.forEach {
                        InsightRow(names[it.key] ?: "Other", delta(it.value)) {
                            CategoryIcon(data.settings.icons[it.key], Modifier.size(24.dp), seriesColor(it.key))
                        }
                    }
                    val apps = insights.deltas.entries.filter { it.value != 0L }.sortedByDescending { abs(it.value) }.take(3)
                    if (apps.isNotEmpty()) InsightHeading("Biggest app changes")
                    apps.forEach {
                        InsightRow(data.appLabels[it.key] ?: it.key, delta(it.value), app = true) {
                            InstalledIcon(it.key, 28.dp)
                        }
                    }
            }
        }
        val mostOpened = remember(data, pkg) {
            data.apps.maxByOrNull { it.launchCount }?.takeIf { pkg == null && it.launchCount > 0 }
        }
        if (insights.peak != null || insights.weekdayMeans.size > 1 || mostOpened != null) {
            InsightSection("Usage patterns", "Peak hours and activity") {
            insights.peak?.let { hour ->
                InsightRow("Peak hour", "%02d:00–%02d:00".format(hour, (hour + 1) % 24))
                InsightRow("22:00–06:00", formatDuration(insights.nightMs))
                Text(if (insights.hourlyDays == 1) "Based on one full day of hourly records."
                    else "Based on ${insights.hourlyDays} full days of hourly records.",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            insights.weekdayMeans.maxByOrNull { it.value }?.takeIf { insights.weekdayMeans.size > 1 }?.let {
                val name = java.time.DayOfWeek.of(it.key).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
                InsightRow("Highest average · $name", formatDuration(it.value.toLong()))
            }
                mostOpened?.let {
                    Text("Most opened", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    InsightRow(it.appLabel, "${it.launchCount} opens", app = true) { InstalledIcon(it.packageName, 28.dp) }
                }
            }
        }
        if (pkg == null) {
            InsightSection("Budget consistency", "Recorded limits over time") {
                val scored = data.outcomes.values.filter { it.isNotEmpty() }
                fun within(v: com.scaevo.blocking.BudgetOutcome) = v.consumedMs <= v.limitMinutes * 60_000L
                if (scored.isEmpty()) Text("No complete days with verified limits yet.",
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                else {
                    InsightRow("Within all limits", "${scored.count { it.all(::within) }} of ${scored.size} days")
                    scored.flatten().groupBy { it.target }.values.sortedByDescending { it.count { v -> !within(v) } }.take(3).forEach { records ->
                        val target = records.last().target
                        val app = !target.startsWith("@")
                        InsightRow(records.last().label, "${records.count(::within)} of ${records.size} days", app) {
                            if (app) InstalledIcon(target, 28.dp)
                            else CategoryIcon(data.settings.icons[target], Modifier.size(24.dp), seriesColor(target))
                        }
                    }
                }
            }
            if (data.bank.isNotEmpty()) {
                InsightSection("Focus and Relax", "${data.bank.size} recorded days") {
                    InsightRow("Focused", formatDuration(data.bank.values.sumOf { it.focusMs }))
                    InsightRow("Relax spent", formatDuration(data.bank.values.sumOf { it.relaxMs }))
                }
            }
        }
    }
}

@Composable
private fun InsightSection(title: String, subtitle: String, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(if (expanded) "−" else "+", style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.primary)
            }
            androidx.compose.animation.AnimatedVisibility(expanded) {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
            }
        }
    }
}

@Composable
private fun InsightHeading(title: String) {
    Text(title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun InsightRow(label: String, value: String, app: Boolean = false, icon: (@Composable () -> Unit)? = null) {
    val hidden = app && !LocalAppearance.current.showAppNames
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).semantics(mergeDescendants = true) {
        if (hidden) contentDescription = "$label, $value"
    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        icon?.invoke()
        if (hidden) Spacer(Modifier.weight(1f))
        else Text(label, Modifier.weight(1.2f), style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), textAlign = TextAlign.End,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium))
    }
}
