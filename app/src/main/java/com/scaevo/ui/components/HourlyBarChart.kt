package com.scaevo.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import com.scaevo.ui.theme.LocalAppearance
import com.scaevo.ui.theme.seriesColor
import com.scaevo.data.settings.DensityMode
import com.scaevo.data.settings.MainGraph
import com.scaevo.ui.report.Report
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.core.graphics.drawable.toBitmap
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.scaevo.data.db.entity.DailyUsageStat
import com.scaevo.ui.utils.formatDuration
import kotlin.math.roundToInt

data class HourSeries(val label: String, val values: LongArray, val color: Color)

@Composable
fun UsageGraph(data: Report, weekly: Boolean) {
    val appearance = LocalAppearance.current
    val colors = MaterialTheme.colorScheme
    val day = data.days.singleOrNull()
    val groups = remember(data) {
        data.groups.ifEmpty {
            data.apps.withIndex().groupBy({ if (it.index < 5) it.value.packageName else "" }, { it.value })
        }
    }
    val names = remember(data) { if (data.groups.isEmpty()) data.apps.associate { it.packageName to it.appLabel } else data.settings.names }
    if (data.total == 0L) {
        Text(if (data.missing == data.days.size) "No recorded usage data" else "No tracked time", color = colors.onSurfaceVariant)
        return
    }
    if (appearance.graph == MainGraph.Ring) {
        val slices = groups.map { (id, apps) ->
            HourSeries(names[id] ?: "Other", longArrayOf(apps.sumOf { it.totalForegroundMs }), seriesColor(id))
        }
        val reveal = remember(data) { Animatable(if (appearance.reducedMotion) 1f else 0f) }
        LaunchedEffect(reveal) { reveal.animateTo(1f, tween(if (appearance.reducedMotion) 0 else 360)) }
        Row(Modifier.fillMaxWidth().padding(vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.weight(1f).aspectRatio(1f)) {
                val stroke = size.minDimension * .105f
                val inset = Offset(stroke, stroke)
                val bounds = Size(size.width - 2 * stroke, size.height - 2 * stroke)
                var start = -90f
                for (slice in slices) {
                    val angle = 360f * slice.values[0] / data.total
                    drawArc(slice.color, start, (angle - minOf(1.8f, angle * .1f)) * reveal.value,
                        false, inset, bounds, style = Stroke(stroke))
                    start += angle * reveal.value
                }
            }
            Column(Modifier.weight(1.25f)) {
                slices.forEach { group ->
                    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(group.color, RoundedCornerShape(3.dp)))
                        Text(group.label, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium)
                        Text(formatDuration(group.values[0]), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        return
    }
    if (!weekly && day?.bins == null) {
        Text("Hourly data unavailable", color = colors.onSurfaceVariant)
        return
    }
    val labels = remember(data, weekly) {
        if (weekly) data.days.map { it.date.format(DateTimeFormatter.ofPattern("EEE")) }
        else List(24) { "%02d".format(it) }
    }
    val values = remember(data, weekly) {
        val result = groups.keys.associateWith { LongArray(labels.size) }
        data.days.forEachIndexed { i, record ->
            for (app in record.apps) {
                val category = if (data.groups.isEmpty()) app.packageName.takeIf { it in result }
                    else data.policy.categories[app.packageName]
                val bucket = result[category.orEmpty()] ?: continue
                if (weekly) bucket[i] += app.totalForegroundMs
                else record.bins?.get(app.packageName)?.let { hours ->
                    for (h in hours.indices) bucket[h] += hours[h]
                }
            }
        }
        result
    }
    val series = values.map { (id, bins) ->
        HourSeries(names[id] ?: "Other", bins, seriesColor(id))
    }
    val totals = remember(values) { LongArray(labels.size) { i -> values.values.sumOf { it[i] } } }
    val live = !weekly && day?.live == true
    val last = if (live) LocalTime.now().hour else labels.lastIndex
    val first = if (live) totals.indexOfFirst { it > 0 }.coerceIn(0, last) else 0
    HourlyBarChart(totals, last, series, first, labels, weekly,
        if (weekly) data.days.indices.filter { data.days[it].unlocks == null }.toSet() else emptySet())
}

@Composable
private fun HourlyBarChart(hours: LongArray, last: Int, series: List<HourSeries>, first: Int,
                           labels: List<String>, weekly: Boolean, missing: Set<Int>) {
    val colors = MaterialTheme.colorScheme
    val appearance = LocalAppearance.current
    val count = last - first + 1
    val peak = (first..last).maxBy { hours[it] }
    var hour by remember(hours, last) { mutableIntStateOf(peak) }
    val reveal = remember(hours) { Animatable(if (appearance.reducedMotion) 1f else 0f) }
    LaunchedEffect(reveal) { reveal.animateTo(1f, tween(if (appearance.reducedMotion) 0 else 320)) }
    val unit = if (weekly) "day" else "hour"
    val label = labels[hour] + (if (weekly) "" else ":00") + " · " +
        if (hour in missing) "Missing" else formatDuration(hours[hour])
    val breakdown = series.filter { it.values[hour] > 0 }.joinToString(", ") {
        "${it.label} ${formatDuration(it.values[hour])}"
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (hour == peak && hours[peak] > 0) "Peak $unit" else if (weekly) "Daily usage" else "Hourly usage",
                    style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                Text(label, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = { hour = (hour - 1).coerceAtLeast(first) }, enabled = hour > first) {
                Icon(Icons.Default.ChevronLeft, "Previous $unit")
            }
            IconButton(onClick = { hour = (hour + 1).coerceAtMost(last) }, enabled = hour < last) {
                Icon(Icons.Default.ChevronRight, "Next $unit")
            }
        }
        val strip = Modifier.fillMaxWidth()
            .semantics {
                contentDescription = "Usage by $unit"
                stateDescription = "$label $breakdown"
                progressBarRangeInfo = ProgressBarRangeInfo(hour.toFloat(), first.toFloat()..last.toFloat(), (count - 2).coerceAtLeast(0))
                setProgress { hour = it.roundToInt().coerceIn(first, last); true }
            }
            .pointerInput(hours, first, last) { detectTapGestures { hour = first + (it.x * count / size.width).toInt().coerceIn(0, count - 1) } }
            .pointerInput(hours, first, last) {
                detectHorizontalDragGestures { change, _ ->
                    hour = first + (change.position.x * count / size.width).toInt().coerceIn(0, count - 1)
                }
            }
        if (appearance.graph == MainGraph.Ribbon) {
            for (group in series) {
                Row {
                    Text(group.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Text(if (hour in missing) "Missing" else formatDuration(group.values[hour]), style = MaterialTheme.typography.labelLarge)
                }
                Canvas(strip.height(48.dp).padding(vertical = 8.dp)) {
                    val step = size.width / count
                    for (i in first..last) {
                        val x = step * (i - first)
                        val alpha = .1f + .9f * group.values[i] / hours[peak].coerceAtLeast(1)
                        if (i !in missing) drawRoundRect(group.color.copy(alpha = alpha.coerceIn(0f, 1f) * reveal.value),
                            Offset(x + 1, 0f), Size(step - 2, size.height), CornerRadius(4.dp.toPx()))
                        if (i == hour) drawRect(colors.onSurface, Offset(x, 0f), Size(step, size.height), style = Stroke(1.dp.toPx()))
                    }
                }
            }
        } else Canvas(strip.height(216.dp).padding(vertical = 8.dp)) {
            val step = size.width / count
            drawLine(colors.outlineVariant, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
            val scale = hours[peak].coerceAtLeast(1L)
            for (i in first..last) {
                val x = step * (i - first + .1f)
                if (i in missing) continue
                val h = (size.height * hours[i] / scale * reveal.value).coerceAtLeast(2.dp.toPx())
                val radius = CornerRadius(minOf(step * .18f, 6.dp.toPx()))
                if (i == hour) drawRoundRect(colors.primaryContainer, Offset(x, 0f), Size(step * .8f, size.height), radius)
                val ink = when {
                    i > last -> colors.surfaceVariant
                    i == hour -> colors.primary
                    hours[i] == 0L -> colors.outlineVariant
                    else -> colors.primary.copy(alpha = .82f)
                }
                if (series.isEmpty() || hours[i] == 0L) {
                    drawRoundRect(ink, Offset(x, size.height - h), Size(step * .72f, h), radius)
                } else {
                    var bottom = size.height
                    for (group in series) {
                        val height = h * group.values[i] / hours[i]
                        bottom -= height
                        if (height > 0f) drawRect(group.color, Offset(x, bottom), Size(step * .8f, height))
                    }
                }
                if (i == hour) drawCircle(colors.onSurface, 2.dp.toPx(), Offset(x + step * .4f, -4.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val ticks = if (count <= 7) (first..last).toList() else List(5) { first + it * (count - 1) / 4 }
            ticks.forEach {
                Text(if (it in missing) "—" else labels[it], style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun RankedApp(app: DailyUsageStat, total: Long, extra: String? = null,
    limit: Int? = null, color: Color = MaterialTheme.colorScheme.primary, period: String = "period",
    open: () -> Unit) {
    UsageMeter(app.appLabel, app.totalForegroundMs, app.launchCount, total, limit, color, period,
        extra, app.packageName, open = open)
}

@Composable
fun UsageMeter(name: String, used: Long, opens: Int, total: Long, limit: Int?, color: Color, period: String,
    extra: String?, pkg: String? = null, expanded: Boolean = false, consumed: Long = used, open: () -> Unit) {
    val cap = limit?.takeIf { it > 0 }?.times(60_000L)
    val appearance = LocalAppearance.current
    val ratio = consumed.toFloat() / (cap ?: total).coerceAtLeast(1)
    val share = ratio.coerceIn(0f, 1f)
    val progress by animateFloatAsState(share, tween(if (appearance.reducedMotion) 0 else 260), label = "Time share")
    val colors = MaterialTheme.colorScheme
    val action = if (pkg != null) "Show usage" else if (expanded) "Hide apps" else "Show apps"
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = action, onClick = open)
        .padding(vertical = if (appearance.density == DensityMode.Compact) 10.dp else 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (pkg != null) InstalledIcon(pkg)
            else Box(Modifier.size(12.dp).background(color, RoundedCornerShape(4.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth()) {
            Text(name, Modifier.weight(1f).alignByBaseline().padding(end = 8.dp), style = MaterialTheme.typography.titleMedium)
            if (pkg == null) Text(if (expanded) "Hide" else "Apps", Modifier.alignByBaseline().padding(end = 12.dp),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            Text(formatDuration(used), Modifier.alignByBaseline(), style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
        }
        val percent = if (ratio in 0f..0.00499f && ratio > 0) "<1%" else "${(ratio * 100).roundToInt()}%"
        val basis = if (limit == 0) "Always blocked" else "$percent of ${cap?.let(::formatDuration) ?: period}"
        Text("$basis · $opens opens", Modifier.fillMaxWidth().padding(top = 4.dp), textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
        if (limit != 0) LinearProgressIndicator(progress = { progress }, color = color,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(6.dp).clearAndSetSemantics {},
            trackColor = colors.surfaceVariant)
        if (extra != null && limit != 0) Text(extra, Modifier.padding(top = 8.dp),
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

private val iconCache = LruCache<String, ImageBitmap>(96)

@Composable
fun InstalledIcon(pkg: String, size: Dp = 48.dp) {
    val context = LocalContext.current.applicationContext
    val pixels = with(LocalDensity.current) { size.roundToPx().coerceIn(1, 160) }
    val key = "$pkg:$pixels"
    var icon by remember(key) { mutableStateOf<ImageBitmap?>(iconCache.get(key)) }
    LaunchedEffect(key) {
        if (icon == null) icon = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(pixels, pixels).asImageBitmap() }
                .getOrNull()?.also { iconCache.put(key, it) }
        }
    }
    Box(Modifier.size(size).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center) {
        icon?.let { Image(it, null, Modifier.fillMaxSize()) } ?: Text(pkg.substringAfterLast('.').take(1).uppercase())
    }
}
