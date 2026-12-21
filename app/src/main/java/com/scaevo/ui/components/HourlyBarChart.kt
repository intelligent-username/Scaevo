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
import androidx.compose.ui.graphics.luminance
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
fun categoryColor(index: Int): Color {
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val colors = if (dark) listOf(0xFFB7A0FF, 0xFF56D6B0, 0xFFFFB879, 0xFF81C7FF, 0xFFF49DB1)
        else listOf(0xFF7141BE, 0xFF00745C, 0xFFA04A0B, 0xFF1865A3, 0xFFB33960)
    return if (index < 0) MaterialTheme.colorScheme.onSurfaceVariant else Color(colors[index % colors.size])
}

@Composable
fun HourlyBarChart(hours: LongArray, last: Int = 23, series: List<HourSeries> = emptyList()) {
    val colors = MaterialTheme.colorScheme
    val peak = (0..last).maxBy { hours[it] }
    var hour by remember(hours, last) { mutableIntStateOf(peak) }
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(320)) }
    val label = "%02d:00 · %s".format(hour, formatDuration(hours[hour]))
    val breakdown = series.filter { it.values[hour] > 0 }.joinToString(", ") {
        "${it.label} ${formatDuration(it.values[hour])}"
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (hour == peak && hours[peak] > 0) "Peak hour" else "Hourly usage",
                    style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                AnimatedContent(label, label = "Selected hour") { Text(it, style = MaterialTheme.typography.titleMedium) }
            }
            IconButton(onClick = { hour = (hour - 1).coerceAtLeast(0) }, enabled = hour > 0) {
                Icon(Icons.Default.ChevronLeft, "Previous hour")
            }
            IconButton(onClick = { hour = (hour + 1).coerceAtMost(last) }, enabled = hour < last) {
                Icon(Icons.Default.ChevronRight, "Next hour")
            }
        }
        Canvas(Modifier.fillMaxWidth().height(112.dp).padding(vertical = 8.dp)
            .semantics {
                contentDescription = "Hourly usage"
                stateDescription = "$label $breakdown"
                progressBarRangeInfo = ProgressBarRangeInfo(hour.toFloat(), 0f..last.toFloat(), (last - 1).coerceAtLeast(0))
                setProgress { hour = it.roundToInt().coerceIn(0, last); true }
            }
            .pointerInput(last) { detectTapGestures { hour = (it.x * 24 / size.width).toInt().coerceIn(0, last) } }
            .pointerInput(last) {
                detectHorizontalDragGestures { change, _ ->
                    hour = (change.position.x * 24 / size.width).toInt().coerceIn(0, last)
                }
            }) {
            val step = size.width / 24
            drawLine(colors.outlineVariant, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
            val scale = hours[peak].coerceAtLeast(3_600_000L)
            for (i in 0..23) {
                val x = step * (i + .14f)
                val h = (size.height * hours[i] / scale * reveal.value).coerceAtLeast(2.dp.toPx())
                val radius = CornerRadius(step * .18f)
                if (i == hour) drawRoundRect(colors.primaryContainer, Offset(x, 0f), Size(step * .72f, size.height), radius)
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
                        if (height > 0f) drawRect(group.color, Offset(x, bottom), Size(step * .72f, height))
                    }
                }
                if (i == hour) drawCircle(colors.onSurface, 2.dp.toPx(), Offset(x + step * .36f, -4.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("00", "06", "12", "18", "24").forEach {
                Text(it, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
        if (series.isNotEmpty()) Text(breakdown.ifEmpty { "No tracked usage" },
            Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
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
    extra: String?, pkg: String? = null, expanded: Boolean = false, open: () -> Unit) {
    val cap = limit?.takeIf { it > 0 }?.times(60_000L)
    val ratio = used.toFloat() / (cap ?: total).coerceAtLeast(1)
    val share = ratio.coerceIn(0f, 1f)
    val progress by animateFloatAsState(share, tween(260), label = "Time share")
    val colors = MaterialTheme.colorScheme
    val action = if (pkg != null) "Show usage" else if (expanded) "Hide apps" else "Show apps"
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = action, onClick = open).padding(vertical = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (pkg != null) InstalledIcon(pkg)
            else Box(Modifier.size(12.dp).background(color, RoundedCornerShape(4.dp)))
            Spacer(Modifier.width(8.dp))
            Text(name, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleMedium)
            if (pkg == null) Text(if (expanded) "Hide apps" else "Apps", Modifier.padding(end = 12.dp),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            Text(formatDuration(used), style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
        }
        val percent = if (ratio in 0f..0.00499f && ratio > 0) "<1%" else "${(ratio * 100).roundToInt()}%"
        val basis = if (limit == 0) "Always blocked" else "$percent of ${cap?.let(::formatDuration) ?: period}"
        Text("$basis · $opens opens", Modifier.fillMaxWidth().padding(top = 4.dp), textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        if (limit != 0) LinearProgressIndicator(progress = { progress }, color = color,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(6.dp).clearAndSetSemantics {},
            trackColor = colors.surfaceVariant)
        if (extra != null && limit != 0) Text(extra, Modifier.padding(top = 8.dp),
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

private val iconCache = LruCache<String, ImageBitmap>(96)

@Composable
fun InstalledIcon(pkg: String) {
    val context = LocalContext.current.applicationContext
    val size = with(LocalDensity.current) { MaterialTheme.typography.titleMedium.fontSize.toDp() }
    val pixels = with(LocalDensity.current) { size.roundToPx().coerceIn(1, 160) }
    val key = "$pkg:$pixels"
    val icon by produceState<ImageBitmap?>(iconCache.get(key), key) {
        value = iconCache.get(key) ?: withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(pixels, pixels).asImageBitmap() }
                .getOrNull()?.also { iconCache.put(key, it) }
        }
    }
    Box(Modifier.size(size)) { icon?.let { Image(it, null, Modifier.fillMaxSize()) } }
}
