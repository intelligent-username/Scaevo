package com.scaevo.ui.report

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.scaevo.ui.components.CategoryIcon
import com.scaevo.ui.components.ChartTouchArea
import com.scaevo.ui.components.InstalledIcon
import com.scaevo.ui.theme.LocalAppearance
import com.scaevo.ui.theme.seriesColor
import com.scaevo.ui.utils.formatDuration
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private data class Band(val part: ComparisonPart, val label: String, val color: Color)

@Composable
internal fun ComparisonChart(data: Report, range: ReportRange) {
    val insights = data.insights ?: return
    if (insights.comparedDays == 0) return
    val parts = remember(data) {
        insights.composition(data.policy.categories, data.settings.names.keys)
    }
    val colors = MaterialTheme.colorScheme
    val before = insights.before.values.sum()
    val after = insights.after.values.sum()
    val peak = maxOf(before, after)
    val repetitions = mutableMapOf<Color, Int>()
    val bands = parts.map { part ->
        val base = seriesColor(part.id)
        // Vary repeated app colors, never the category colors used elsewhere.
        val color = if (part.id.isEmpty() || part.id.startsWith("@")) base else {
            val repeat = repetitions[base] ?: 0
            repetitions[base] = repeat + 1
            val toward = if (repeat % 2 == 1) colors.onSurface else colors.surface
            lerp(base, toward, ((repeat + 1) / 2 * .22f).coerceAtMost(.66f))
        }
        Band(part, data.settings.names[part.id] ?: data.appLabels[part.id] ?: "Other", color)
    }
    val prior = range.shift(-1)
    val date = remember { DateTimeFormatter.ofPattern("d MMM yyyy") }
    val previousLabel = if (prior.count == 1L) prior.start.format(date)
        else "${prior.start.format(date)} – ${prior.end.format(date)}"
    val count = insights.comparedDays
    val coverage = if (count == 1) "1 matched day" else "$count matched days"
    val cutoff = insights.matchedCutoff?.let { " · Today up to %02d:00".format(it) }.orEmpty()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Compared with $previousLabel", style = MaterialTheme.typography.titleMedium)
        Text(coverage + cutoff, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (peak == 0L) {
            Text("No tracked time in either matched period.")
            return@Column
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            StackTotal("Before", before, Modifier.weight(1f))
            Spacer(Modifier.width(48.dp))
            StackTotal("After", after, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                UsageStack(bands, before, peak, true)
            }
            val tilt = ((before - after).toFloat() / peak * 45f) * if (rtl) -1f else 1f
            Icon(Icons.AutoMirrored.Filled.ArrowForward, null,
                Modifier.size(48.dp).padding(6.dp).rotate(tilt), tint = colors.primary)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                UsageStack(bands, after, peak, false)
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
        var expanded by rememberSaveable { mutableStateOf(false) }
        val showNames = LocalAppearance.current.showAppNames
        for (band in if (expanded) bands else bands.take(4)) {
            val id = band.part.id
            val app = id.isNotEmpty() && !id.startsWith("@")
            Row(Modifier.fillMaxWidth().heightIn(min = 32.dp).semantics(mergeDescendants = true) {
                if (app && !showNames) contentDescription = band.label
            }, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (app) {
                    Box(Modifier.size(10.dp).background(band.color, CircleShape))
                    InstalledIcon(id, 24.dp)
                } else CategoryIcon(data.settings.icons[id], Modifier.size(24.dp), band.color)
                if (app && !showNames) Spacer(Modifier.weight(1f))
                else Text(band.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text("${formatDuration(band.part.before)} → ${formatDuration(band.part.after)}",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
            }
        }
        if (bands.size > 4) TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "Show fewer" else "Show all ${bands.size}")
        }
    }
}

@Composable
private fun StackTotal(label: String, total: Long, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(formatDuration(total), style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
            textAlign = TextAlign.Center)
    }
}

@Composable
private fun UsageStack(bands: List<Band>, total: Long, peak: Long, before: Boolean) {
    fun amount(band: Band) = if (before) band.part.before else band.part.after
    fun detail(band: Band): String {
        val ms = amount(band)
        val share = (100.0 * ms / total.coerceAtLeast(1)).roundToInt()
        return "${band.label}: ${formatDuration(ms)} · $share%"
    }
    val label = if (before) "Before" else "After"
    val separator = MaterialTheme.colorScheme.background
    ChartTouchArea(bands, Modifier.width(80.dp).height(208.dp), hit = { point, size ->
        val position = (1.0 - point.y / size.height) * peak
        var cumulative = 0L
        if (point.x !in 0f..size.width || position < 0 || position >= total) null
        else bands.firstOrNull {
            cumulative += amount(it)
            cumulative > position
        }?.let { "$label\n${detail(it)}" }
    }) { touch ->
        Canvas(touch.semantics {
            contentDescription = "$label: ${formatDuration(total)}. " +
                bands.filter { amount(it) > 0 }.joinToString(". ") { detail(it) }
        }) {
            var bottom = size.height
            var cumulative = 0L
            for (band in bands) {
                val duration = amount(band)
                if (duration == 0L) continue
                cumulative += duration
                val top = size.height * (1f - cumulative.toFloat() / peak)
                drawRect(band.color, Offset(0f, top), Size(size.width, bottom - top))
                if (bottom < size.height && bottom - top > 2.dp.toPx()) {
                    drawLine(separator, Offset(0f, bottom), Offset(size.width, bottom), 1.dp.toPx())
                }
                bottom = top
            }
        }
    }
}
