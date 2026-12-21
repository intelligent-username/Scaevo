package com.scaevo.ui.report

import android.app.DatePickerDialog
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.scaevo.ui.components.UsageGraph
import com.scaevo.ui.components.SegmentBar
import com.scaevo.ui.theme.LocalAppearance
import com.scaevo.ui.theme.seriesColor
import com.scaevo.data.settings.weekStart
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scaevo.ui.components.RankedApp
import com.scaevo.ui.components.UsageMeter
import com.scaevo.ui.utils.formatDuration
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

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
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    val today = remember(revision) { LocalDate.now() }
    var period by rememberSaveable { mutableStateOf(initial.period) }
    var start by rememberSaveable { mutableStateOf(initial.start.toEpochDay()) }
    var finish by rememberSaveable { mutableStateOf(initial.end.toEpochDay()) }
    val range = ReportRange(period, LocalDate.ofEpochDay(start), LocalDate.ofEpochDay(finish))
    val dateFormat = remember { DateTimeFormatter.ofPattern("d MMM yyyy") }
    fun select(value: ReportRange) {
        period = value.period
        start = value.start.toEpochDay()
        finish = value.end.toEpochDay()
    }
    fun pick(date: LocalDate, minimum: LocalDate, done: (LocalDate) -> Unit) {
        val zone = ZoneId.systemDefault()
        DatePickerDialog(context, { _, year, month, day -> done(LocalDate.of(year, month + 1, day)) },
            date.year, date.monthValue - 1, date.dayOfMonth).apply {
            datePicker.minDate = minimum.atStartOfDay(zone).toInstant().toEpochMilli()
            datePicker.maxDate = System.currentTimeMillis()
        }.show()
    }
    fun choose(type: Period) {
        pick(range.start, LocalDate.of(1970, 1, 1)) { from ->
            if (type == Period.Custom) pick(maxOf(from, minOf(today, range.end)), from) { to ->
                select(ReportRange(type, from, to))
            } else select(ReportRange.calendar(type, from, weekStart))
        }
    }
    var report by remember(range, revision) { mutableStateOf<Report?>(null) }
    var failed by remember(range, revision) { mutableStateOf(false) }
    LaunchedEffect(range, revision, settings.revision) {
        failed = false
        try { report = viewModel.load(range, pkg) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
        val midnight = today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        kotlinx.coroutines.delay((midnight - System.currentTimeMillis()).coerceAtLeast(1))
        revision++
    }
    val colors = MaterialTheme.colorScheme
    Scaffold(topBar = {
        if (nested || showRootTitle) TopAppBar(title = { Text(report?.apps?.firstOrNull()?.appLabel?.takeIf { pkg != null }
            ?: pkg ?: "Reports", maxLines = 1) }, navigationIcon = {
            if (nested) IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        })
    }) { inset ->
        androidx.compose.runtime.key(range) {
            LazyColumn(Modifier.fillMaxSize().padding(inset), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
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
                        Text(if (known == 0 && data.apps.isEmpty()) "No records" else formatDuration(data.total),
                            style = MaterialTheme.typography.displayMedium)
                        Text("$known of ${data.days.size} days recorded" +
                            if (data.missing > 0) " · Partial total" else if (data.days.any { it.live }) " · Through now" else "",
                            color = colors.onSurfaceVariant)
                        if (known > 0) {
                            val opens = data.apps.sumOf { it.launchCount.toLong() }
                            Text(if (pkg == null) "$opens opens · ${data.days.sumOf { it.unlocks?.toLong() ?: 0L }} unlocks"
                                else "$opens opens", Modifier.padding(vertical = 8.dp))
                            val blocks = data.days.mapNotNull { it.blocks }.sum()
                            if (pkg == null && blocks > 0) Text("$blocks recorded blocks")
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    val single = data.days.singleOrNull()
                    item { InsightPanel(data, range, pkg) }
                    if (data.days.size in 1..7 && known > 0) item {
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
                                    expanded = expanded, consumed = used) { expanded = !expanded }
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
private fun InsightPanel(data: Report, range: ReportRange, pkg: String?) {
    val insights = data.insights ?: return
    val colors = MaterialTheme.colorScheme
    val prior = range.shift(-1)
    val days = insights.comparedDays
    val names = remember(data) { data.settings.names }
    val grouped = remember(data) {
        insights.deltas.entries.groupBy { data.policy.categories[it.key].orEmpty() }
            .mapValues { (_, records) -> records.sumOf { it.value } }
    }
    fun delta(ms: Long) = when {
        ms == 0L -> "No change"
        else -> "${formatDuration(abs(ms))} ${if (ms > 0) "more" else "less"}"
    }
    Surface(Modifier.fillMaxWidth().padding(bottom = 16.dp),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), color = colors.surfaceVariant) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("What changed", style = MaterialTheme.typography.titleLarge)
            if (days == 0) Text("Not enough matching dates to compare", color = colors.onSurfaceVariant)
            else {
                Text(delta(insights.deltas.values.sum()), color = colors.primary, style = MaterialTheme.typography.headlineSmall)
                Text("$days matched dates vs ${prior.start} – ${prior.end}" +
                    if (data.days.any { it.live }) " · Today uses completed hours only" else "",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                if (pkg == null) {
                    if (names.isNotEmpty()) grouped.entries.filter { it.value != 0L }.sortedByDescending { abs(it.value) }.take(3).forEach {
                        Text("${names[it.key] ?: "Other"} · ${delta(it.value)}", color = seriesColor(it.key))
                    }
                    insights.deltas.entries.filter { it.value != 0L }.sortedByDescending { abs(it.value) }.take(3).forEach {
                        Text("${data.appLabels[it.key] ?: it.key} · ${delta(it.value)}")
                    }
                    if (names.isNotEmpty()) Text("Based on current categories", style = MaterialTheme.typography.bodySmall)
                }
            }
            insights.peak?.let {
                Text("Peak hour %02d:00".format(it), style = MaterialTheme.typography.titleMedium)
                Text("${formatDuration(insights.nightMs)} between 22:00 and 06:00 · ${insights.hourlyDays} complete days")
            }
            insights.weekdayMeans.maxByOrNull { it.value }?.takeIf { insights.weekdayMeans.size > 1 }?.let {
                val name = java.time.DayOfWeek.of(it.key).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
                Text("Highest daily average: $name · ${formatDuration(it.value.toLong())}")
            }
            if (pkg == null) {
                data.apps.maxByOrNull { it.launchCount }?.takeIf { it.launchCount > 0 }?.let {
                    Text("Most opened: ${it.appLabel} · ${it.launchCount} opens")
                }
                val scored = data.outcomes.values.filter { it.isNotEmpty() }
                fun within(v: com.scaevo.blocking.BudgetOutcome) = v.consumedMs <= v.limitMinutes * 60_000L
                Text("Budget consistency", style = MaterialTheme.typography.titleMedium)
                if (scored.isEmpty()) Text("No complete days with verified limits yet")
                else {
                    Text("${scored.count { it.all(::within) }} of ${scored.size} recorded days within all limits")
                    scored.flatten().groupBy { it.target }.values.sortedByDescending { it.count { v -> !within(v) } }.take(3).forEach {
                        Text("${it.last().label} · ${it.count(::within)}/${it.size} within limit")
                    }
                }
                if (data.bank.isNotEmpty()) {
                    Text("Focus and Relax · ${data.bank.size} recorded days", style = MaterialTheme.typography.titleMedium)
                    Text("${formatDuration(data.bank.values.sumOf { it.focusMs })} focused · ${formatDuration(data.bank.values.sumOf { it.relaxMs })} spent")
                }
            }
        }
    }
}
