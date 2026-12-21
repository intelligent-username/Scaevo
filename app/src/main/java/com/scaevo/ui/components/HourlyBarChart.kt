package com.scaevo.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.scaevo.data.db.entity.DailyUsageStat
import com.scaevo.ui.utils.formatDuration
import kotlin.math.roundToInt

@Composable
fun HourlyBarChart(hours: LongArray, last: Int = 23) {
    val colors = MaterialTheme.colorScheme
    val peak = (0..last).maxBy { hours[it] }
    var hour by remember(hours, last) { mutableIntStateOf(peak) }
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(320)) }
    val label = "%02d:00 · %s".format(hour, formatDuration(hours[hour]))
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
                stateDescription = label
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
                drawRoundRect(ink, Offset(x, size.height - h), Size(step * .72f, h), radius)
                if (i == hour) drawCircle(colors.onSurface, 2.dp.toPx(), Offset(x + step * .36f, -4.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("00", "06", "12", "18", "24").forEach {
                Text(it, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun RankedApp(app: DailyUsageStat, total: Long, extra: String? = null, open: () -> Unit) {
    val share = (app.totalForegroundMs.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
    val progress by animateFloatAsState(share, tween(260), label = "Time share")
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Show usage", onClick = open).padding(vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(app.appLabel, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleMedium)
            Text(formatDuration(app.totalForegroundMs), style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
        }
        val percent = if (share in 0f..0.00499f && share > 0) "<1%" else "${(share * 100).roundToInt()}%"
        Text(listOfNotNull(percent, "${app.launchCount} opens", extra).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            .clearAndSetSemantics {}, trackColor = colors.surfaceVariant)
    }
}
