package com.scaevo.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.layout.Layout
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
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.scaevo.data.db.entity.DailyUsageStat
import com.scaevo.ui.utils.formatDuration
import kotlin.math.roundToInt
import kotlin.math.atan2
import kotlin.math.sqrt

data class HourSeries(val label: String, val values: LongArray, val color: Color, val symbol: String? = null)

private fun ringHit(point: Offset, size: Size, slices: List<HourSeries>, total: Long, reveal: Float): HourSeries? {
    val stroke = size.minDimension * .105f
    val dx = point.x - size.width / 2
    val dy = point.y - size.height / 2
    val radius = size.minDimension / 2 - stroke
    if (kotlin.math.abs(sqrt(dx * dx + dy * dy) - radius) > stroke / 2 || total <= 0) return null
    val angle = (Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat() + 450f) % 360f
    var start = 0f
    for (slice in slices) {
        val sweep = 360f * slice.values[0] / total
        val painted = (sweep - minOf(1.8f, sweep * .1f)) * reveal
        if (angle >= start && angle < start + painted) return slice
        start += sweep * reveal
    }
    return null
}

private fun chartHit(point: Offset, size: Size, first: Int, last: Int, missing: Set<Int>,
    inset: Float, ribbon: Boolean, hours: LongArray, peak: Long, reveal: Float): Int? {
    if (size.width <= 0f || point.x < 0 || point.x >= size.width || point.y < inset || point.y >= size.height - inset) return null
    val step = size.width / (last - first + 1)
    val slot = (point.x / step).toInt().coerceIn(0, last - first)
    val index = first + slot
    if (index in missing) return null
    val x = point.x - slot * step
    if (ribbon) return index.takeIf { x >= 1f && x < step - 1f }
    val right = if (hours[index] == 0L) .82f else .9f
    if (x < step * .1f || x >= step * right) return null
    val height = size.height - 2 * inset
    val bar = (height * hours[index] / peak.coerceAtLeast(1L) * reveal).coerceAtLeast(inset / 4)
    return index.takeIf { point.y >= inset + height - bar }
}

private fun chartDetails(index: Int, labels: List<String>, weekly: Boolean, hours: LongArray,
    series: List<HourSeries>, selected: HourSeries?): String {
    val title = labels[index] + if (weekly) "" else ":00"
    val groups = if (selected == null) series.filter { it.values[index] > 0 }
        .sortedByDescending { it.values[index] } else listOf(selected)
    val details = groups.take(3).map {
        "${formatDuration(it.values[index])} · ${it.label}"
    }.toMutableList()
    if (groups.size > 3) details += "${groups.size - 3} more: ${formatDuration(groups.drop(3).sumOf { it.values[index] })}"
    return (listOf("$title · ${formatDuration(hours[index])}") + details).joinToString("\n")
}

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
            HourSeries(names[id] ?: "Other", longArrayOf(apps.sumOf { it.totalForegroundMs }),
                seriesColor(id), data.settings.icons[id])
        }
        val reveal = remember(data) { Animatable(if (appearance.reducedMotion) 1f else 0f) }
        LaunchedEffect(reveal) { reveal.animateTo(1f, tween(if (appearance.reducedMotion) 0 else 360)) }
        Row(Modifier.fillMaxWidth().padding(vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            ChartTouchArea(data, Modifier.weight(1f).aspectRatio(1f), hit = { point, size ->
                ringHit(point, size, slices, data.total, reveal.value)?.let {
                    "${it.label}\n${formatDuration(it.values[0])} · ${(100.0 * it.values[0] / data.total).roundToInt()}%"
                }
            }) { touch -> Canvas(touch.semantics {
                contentDescription = "Usage by category. " + slices.joinToString(". ") {
                    "${it.label}: ${formatDuration(it.values[0])}, ${(100.0 * it.values[0] / data.total).roundToInt()}%"
                }
            }) {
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
            } }
            Column(Modifier.weight(1.25f)) {
                slices.forEach { group ->
                    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (group.symbol != null) CategoryIcon(group.symbol, Modifier.size(20.dp), group.color)
                        else Box(Modifier.size(10.dp).background(group.color, RoundedCornerShape(3.dp)))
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
        HourSeries(names[id] ?: "Other", bins, seriesColor(id), data.settings.icons[id])
    }
    val totals = remember(values) { LongArray(labels.size) { i -> values.values.sumOf { it[i] } } }
    val live = !weekly && day?.live == true
    val last = if (live) LocalTime.now().hour.coerceAtMost(labels.lastIndex) else labels.lastIndex
    var fullDay by remember(data, weekly) { mutableStateOf(false) }
    val window = if (weekly) 0..last else hourWindow(totals, last, fullDay)
    if (!weekly && (window.first > 0 || window.last < last || fullDay)) {
        TextButton(onClick = { fullDay = !fullDay }) {
            Text(if (fullDay) "Smart hours" else "Full day")
        }
    }
    HourlyBarChart(totals, window.last, series, window.first, labels, weekly,
        if (weekly) data.days.indices.filter { data.days[it].unlocks == null }.toSet() else emptySet())
}

@Composable
private fun HourlyBarChart(hours: LongArray, last: Int, series: List<HourSeries>, first: Int,
                           labels: List<String>, weekly: Boolean, missing: Set<Int>) {
    val colors = MaterialTheme.colorScheme
    val appearance = LocalAppearance.current
    val count = last - first + 1
    val peak = (first..last).maxBy { hours[it] }
    var hour by remember(hours, first, last) { mutableIntStateOf(peak) }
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
        if (appearance.graph == MainGraph.Ribbon) {
            for (group in series) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (group.symbol != null) CategoryIcon(group.symbol, Modifier.padding(end = 8.dp).size(20.dp), group.color)
                    Text(group.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Text(if (hour in missing) "Missing" else formatDuration(group.values[hour]), style = MaterialTheme.typography.labelLarge)
                }
                val inset = with(LocalDensity.current) { 8.dp.toPx() }
                val ribbonStrip = Modifier.fillMaxWidth().semantics {
                    contentDescription = "${group.label} usage by $unit"
                    stateDescription = "$label, ${group.label} " +
                        if (hour in missing) "Missing" else formatDuration(group.values[hour])
                    progressBarRangeInfo = ProgressBarRangeInfo(hour.toFloat(), first.toFloat()..last.toFloat(), (count - 2).coerceAtLeast(0))
                    setProgress { hour = it.roundToInt().coerceIn(first, last); true }
                }
                ChartTouchArea(listOf(hours, group, first, last, missing), ribbonStrip.height(48.dp), hit = { point, size ->
                    val index = chartHit(point, size, first, last, missing, inset, true, hours, hours[peak], reveal.value)
                    index?.let { chartDetails(it, labels, weekly, hours, series, group) }
                }) { touch -> Canvas(touch.padding(vertical = 8.dp)) {
                    val step = size.width / count
                    for (i in first..last) {
                        val x = step * (i - first)
                        val alpha = .1f + .9f * group.values[i] / hours[peak].coerceAtLeast(1)
                        if (i !in missing) drawRoundRect(group.color.copy(alpha = alpha.coerceIn(0f, 1f) * reveal.value),
                            Offset(x + 1, 0f), Size(step - 2, size.height), CornerRadius(4.dp.toPx()))
                        if (i == hour) drawRect(colors.onSurface, Offset(x, 0f), Size(step, size.height), style = Stroke(1.dp.toPx()))
                    }
                } }
            }
        } else {
            val inset = with(LocalDensity.current) { 8.dp.toPx() }
            ChartTouchArea(listOf(hours, first, last, missing), strip.height(216.dp), hit = { point, size ->
                val index = chartHit(point, size, first, last, missing, inset, false, hours, hours[peak], reveal.value)
                index?.let { chartDetails(it, labels, weekly, hours, series, null) }
            }) { touch -> Canvas(touch.padding(vertical = 8.dp)) {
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
            } }
        }
        val ticks = if (count <= 7) (first..last).toList() else List(5) { first + it * (count - 1) / 4 }
        Layout(modifier = Modifier.fillMaxWidth(), content = {
            ticks.forEach {
                Text(if (it in missing) "—" else labels[it], maxLines = 1,
                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }) { measurables, constraints ->
            val width = constraints.maxWidth
            val marks = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
            layout(width, marks.maxOf { it.height }) {
                var right = -1
                marks.forEachIndexed { i, mark ->
                    // Match the center of the original painted slot, including after cropping.
                    val center = (ticks[i] - first + .5f) * width / count
                    val x = (center - mark.width / 2f).roundToInt().coerceIn(0, width - mark.width)
                    if (x > right) {
                        mark.place(x, 0)
                        right = x + mark.width
                    }
                }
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
    extra: String?, pkg: String? = null, expanded: Boolean = false, consumed: Long = used,
    symbol: String? = null, open: () -> Unit) {
    val cap = limit?.takeIf { it > 0 }?.times(60_000L)
    val appearance = LocalAppearance.current
    val ratio = consumed.toFloat() / (cap ?: total).coerceAtLeast(1)
    val share = ratio.coerceIn(0f, 1f)
    val progress by animateFloatAsState(share, tween(if (appearance.reducedMotion) 0 else 260), label = "Time share")
    val colors = MaterialTheme.colorScheme
    val action = if (pkg != null) "Show usage" else if (expanded) "Hide apps" else "Show apps"
    Column(Modifier.fillMaxWidth().then(if (pkg != null && !appearance.showAppNames) {
        Modifier.semantics { contentDescription = name }
    } else Modifier).clickable(onClickLabel = action, onClick = open)
        .padding(vertical = if (appearance.density == DensityMode.Compact) 10.dp else 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (pkg != null) InstalledIcon(pkg)
            else CategoryIcon(symbol, Modifier.size(36.dp), color)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth()) {
            if (pkg == null || appearance.showAppNames) {
                Text(name, Modifier.weight(1f).alignByBaseline().padding(end = 8.dp), style = MaterialTheme.typography.titleMedium)
            } else Spacer(Modifier.weight(1f))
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
