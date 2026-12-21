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
import com.scaevo.ui.components.HourlyBarChart
import com.scaevo.ui.components.RankedApp
import com.scaevo.ui.components.UsageMeter
import com.scaevo.ui.components.categoryColor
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
    back: () -> Unit, drill: (ReportRange, String?) -> Unit
) {
    val context = LocalContext.current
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
            } else select(ReportRange.calendar(type, from))
        }
    }
    var report by remember(range, revision) { mutableStateOf<Report?>(null) }
    var failed by remember(range, revision) { mutableStateOf(false) }
    LaunchedEffect(range, revision) {
        try { report = viewModel.load(range, pkg) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
    }
    val colors = MaterialTheme.colorScheme
    Scaffold(topBar = {
        TopAppBar(title = { Text(report?.apps?.firstOrNull()?.appLabel?.takeIf { pkg != null }
            ?: pkg ?: "Reports", maxLines = 1) }, navigationIcon = {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        })
    }) { inset ->
        androidx.compose.runtime.key(range) {
            LazyColumn(Modifier.fillMaxSize().padding(inset), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Period.entries.forEach { type ->
                            FilterChip(type == period, {
                                if (type == Period.Custom) choose(type)
                                else select(ReportRange.calendar(type, if (today <= range.end) today else range.start))
                            }, { Text(type.name) })
                        }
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
                        val previous = data.previous
                        val comparison = when {
                            data.missing > 0 -> "$known of ${data.days.size} days recorded · Partial total"
                            data.days.any { it.live } -> "Through now · Today is in progress"
                            previous == null -> "Previous period incomplete"
                            previous == data.total -> "Same as the previous period"
                            else -> "${formatDuration(abs(data.total - previous))} ${if (data.total > previous) "more" else "less"} than the previous ${if (data.previousDays == 1L) "day" else "${data.previousDays} days"}"
                        }
                        Text(comparison, color = colors.onSurfaceVariant)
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
                    if (single != null && single.unlocks != null) item {
                        val bins = single.bins
                        if (bins == null) Text("Hourly data unavailable", color = colors.onSurfaceVariant)
                        else HourlyBarChart(remember(single) {
                            LongArray(24) { h -> single.apps.sumOf { bins.getValue(it.packageName)[h] } }
                        }, if (single.live) LocalTime.now().hour else 23)
                    }
                    if (data.days.size > 1) {
                        val max = data.days.maxOf { it.total }.coerceAtLeast(1)
                        items(data.days, key = { it.date.toEpochDay() }) { day ->
                            Column(Modifier.fillMaxWidth().clickable { drill(ReportRange.calendar(Period.Day, day.date), pkg) }
                                .heightIn(min = 56.dp).padding(vertical = 10.dp)) {
                                Row {
                                    Text(day.date.format(DateTimeFormatter.ofPattern("EEE, d MMM")), Modifier.weight(1f))
                                    Text(if (day.unlocks == null) "Missing" else formatDuration(day.total))
                                }
                                if (day.unlocks != null) LinearProgressIndicator(progress = { day.total.toFloat() / max },
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp), trackColor = colors.surfaceVariant)
                            }
                        }
                    }
                    if (pkg == null && data.apps.isNotEmpty()) {
                        val live = single?.live == true
                        val periodLabel = if (live) "today" else "period"
                        val order = data.settings.names.keys.sorted()
                        if (data.groups.isNotEmpty()) {
                            item { Text("Categories", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.titleLarge) }
                            val measured = data.apps.associate { it.packageName to it.totalForegroundMs }
                            items(data.groups.entries.toList(), key = { "group:${it.key}" }) { (id, members) ->
                                var expanded by rememberSaveable(id) { mutableStateOf(false) }
                                val color = categoryColor(order.indexOf(id))
                                val limit = data.policy.limits[id]?.takeIf { live }
                                val used = if (limit != null && limit > 0) data.policy.consumed(id, measured)
                                    else members.sumOf { it.totalForegroundMs }
                                UsageMeter(data.settings.names[id] ?: "Other", used, members.sumOf { it.launchCount },
                                    data.total, limit, color, periodLabel, null, expanded = expanded) { expanded = !expanded }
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
                }
            }
        }
    }
}
