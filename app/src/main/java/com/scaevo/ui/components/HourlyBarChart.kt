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
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import com.scaevo.ui.theme.LocalAppearance
import com.scaevo.ui.theme.rememberChartColors
import com.scaevo.data.settings.DensityMode
import com.scaevo.data.settings.MainGraph
import com.scaevo.ui.report.Report
import com.scaevo.ui.report.ReportDay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.graphics.drawable.toBitmap
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.scaevo.data.db.entity.DailyUsageStat
import com.scaevo.ui.utils.formatDuration
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class HourSeries(val label: String, val values: LongArray, val color: Color, val symbol: String? = null)

private class RingCallout(
    val index: Int,
    val midDeg: Float,
    val midRad: Double,
    val nameLayout: TextLayoutResult,
    val shareLayout: TextLayoutResult,
    val labelWidth: Int,
    val labelHeight: Int,
    var labelX: Float,
    var labelY: Float
)

private class RingLabelPlan(
    val cx: Float,
    val cy: Float,
    val canvasHeightPx: Float,
    val outerR: Float,
    val midR: Float,
    val innerR: Float,
    val stroke: Float,
    val selectedExtra: Float,
    val connectorGap: Float,
    val insideLabels: Map<Int, Float>,
    val callouts: List<RingCallout>,
    val hitRects: Map<Int, Rect>
)

private fun ringHit(point: Offset, plan: RingLabelPlan, slices: List<HourSeries>, total: Long): Int? {
    for ((index, rect) in plan.hitRects) {
        if (rect.contains(point)) return index
    }
    val dx = point.x - plan.cx
    val dy = point.y - plan.cy
    val radius = sqrt(dx * dx + dy * dy)
    if (radius !in plan.innerR..(plan.outerR + plan.selectedExtra / 2f) || total <= 0) return null
    val angle = (Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat() + 450f) % 360f
    var start = 0f
    for ((index, slice) in slices.withIndex()) {
        val sweep = 360f * slice.values[0] / total
        start += sweep
        if (angle < start) return index
    }
    return null
}

// The entire time slot is selectable, including gaps and very short bars.
private fun chartHit(point: Offset, size: Size, first: Int, last: Int): Int? {
    if (point.x < 0 || point.x >= size.width || point.y < 0 || point.y >= size.height) return null
    return first + (point.x / size.width * (last - first + 1)).toInt().coerceIn(0, last - first)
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
fun UsageGraph(
    data: Report, weekly: Boolean, weekStart: DayOfWeek = DayOfWeek.SUNDAY,
    inlineHourToggle: Boolean = false
) {
    val appearance = LocalAppearance.current
    val colors = MaterialTheme.colorScheme
    val day = data.days.singleOrNull()
    val groups = remember(data) {
        if (data.settings.names.isNotEmpty()) {
            data.apps.groupBy { app ->
                data.policy.categories[app.packageName]?.takeIf { it in data.settings.names }.orEmpty()
            }.entries.sortedByDescending { entry -> entry.value.sumOf { it.totalForegroundMs } }
                .associate { it.key to it.value }
        } else {
            data.apps.withIndex().groupBy({ if (it.index < 5) it.value.packageName else "" }, { it.value })
        }
    }
    val names = remember(data) { data.settings.names.ifEmpty { data.apps.associate { it.packageName to it.appLabel } } }
    val groupColors = rememberChartColors(groups.keys.toList())
    if (data.total == 0L) {
        Text(if (data.missing == data.days.size) "No recorded usage data" else "No tracked time", color = colors.onSurfaceVariant)
        return
    }
    val weekBuckets = remember(data, weekly, weekStart) {
        if (!weekly) emptyMap()
        else data.days.groupBy { it.date.with(TemporalAdjusters.previousOrSame(weekStart)) }.toSortedMap()
    }
    val weekKeys = weekBuckets.keys.toList()
    val weekDays = weekBuckets.values.toList()
    val weekLabels = remember(weekKeys) {
        val format = DateTimeFormatter.ofPattern("d MMM")
        weekKeys.map { format.format(it) }
    }
    val weeklyValues = remember(weekBuckets, groups, data) {
        val result = groups.keys.associateWith { LongArray(weekKeys.size) }
        weekDays.forEachIndexed { i, days ->
            days.forEach { record ->
                for (app in record.apps) {
                    val category = if (data.settings.names.isEmpty()) app.packageName.takeIf { it in result }
                        else data.policy.categories[app.packageName]?.takeIf { it in result }
                    val bucket = result[category.orEmpty()] ?: continue
                    bucket[i] += app.totalForegroundMs
                }
            }
        }
        result
    }
    val weekTotals = remember(weeklyValues, weekKeys) {
        LongArray(weekKeys.size) { i -> weeklyValues.values.sumOf { it[i] } }
    }
    val currentWeekStart = LocalDate.now().with(TemporalAdjusters.previousOrSame(weekStart))
    val weekMissing = remember(weekDays, weekTotals, currentWeekStart) {
        weekDays.indices.filter { i ->
            weekKeys[i] != currentWeekStart && weekTotals[i] == 0L &&
                weekDays[i].isNotEmpty() && weekDays[i].all { it.unlocks == null }
        }.toSet()
    }
    val weekRingColors = rememberChartColors(if (weekly) weekKeys.map { "week:$it" } else emptyList())
    val weekNames = remember(weekKeys, currentWeekStart) {
        val format = DateTimeFormatter.ofPattern("d MMM")
        weekKeys.associateWith { start ->
            when (start) {
                currentWeekStart -> "This week"
                currentWeekStart.minusWeeks(1) -> "Last week"
                else -> format.format(start)
            }
        }
    }
    if (appearance.graph == MainGraph.Ring) {
        val slices = remember(weekly, groups, names, groupColors, data.settings.icons, weekKeys, weekTotals, weekRingColors, weekNames, weekLabels) {
            if (weekly) weekKeys.mapIndexed { index, start ->
                HourSeries(weekNames[start] ?: weekLabels[index], longArrayOf(weekTotals[index]),
                    weekRingColors["week:$start"] ?: colors.primary)
            }.filter { it.values[0] > 0L } else groups.map { (id, apps) ->
                HourSeries(names[id] ?: "Other", longArrayOf(apps.sumOf { it.totalForegroundMs }),
                    groupColors[id] ?: colors.primary, data.settings.icons[id])
            }.filter { it.values[0] > 0L }.sortedByDescending { it.values[0] }
        }
        var sliceIndex by remember(data, weekly) {
            mutableIntStateOf(if (weekly) (slices.size - 1).coerceAtLeast(0) else 0)
        }
        if (sliceIndex !in slices.indices) sliceIndex = 0
        val ringTotal = slices.sumOf { it.values[0] }.coerceAtLeast(1L)
        fun share(group: HourSeries): String {
            val percent = 100.0 * group.values[0] / ringTotal
            return when {
                percent < 1 -> "<1%"
                percent > 99 && slices.size > 1 -> ">99%"
                else -> "${percent.roundToInt()}%"
            }
        }
        val current = slices[sliceIndex]
        val density = LocalDensity.current
        val textMeasurer = rememberTextMeasurer()
        val insidePaint = remember(density.density, density.fontScale) {
            AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                textSize = with(density) { 9.5.sp.toPx() }
                textAlign = AndroidPaint.Align.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
        }
        val calloutNameStyle = MaterialTheme.typography.labelSmall.copy(
            fontSize = 9.5.sp, lineHeight = 10.5.sp, fontWeight = FontWeight.Medium
        )
        val calloutShareStyle = MaterialTheme.typography.labelSmall.copy(
            fontSize = 8.5.sp, lineHeight = 9.5.sp
        )
        BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            val widthPx = with(density) { maxWidth.toPx() }
            val plan = remember(slices, ringTotal, widthPx, density.density, density.fontScale, calloutNameStyle, calloutShareStyle) {
                val outerDiameter = minOf(widthPx * 0.50f, with(density) { 184.dp.toPx() })
                val stroke = (outerDiameter * 0.20f).coerceIn(with(density) { 26.dp.toPx() }, with(density) { 38.dp.toPx() })
                val selectedExtra = with(density) { 5.dp.toPx() }
                val outerR = outerDiameter / 2f
                val midR = outerR - stroke / 2f
                val innerR = (outerR - stroke - selectedExtra / 2f).coerceAtLeast(with(density) { 36.dp.toPx() })
                val connectorGap = with(density) { 8.dp.toPx() }
                val sideSpace = (widthPx - outerDiameter) / 2f
                val labelMaxW = (sideSpace - connectorGap).coerceAtLeast(with(density) { 40.dp.toPx() }).roundToInt()
                val textHeight = insidePaint.fontMetrics.descent - insidePaint.fontMetrics.ascent
                val insideFitsHeight = textHeight + with(density) { 5.dp.toPx() } <= stroke
                val insidePadX = with(density) { 10.dp.toPx() }
                val labelGapX = with(density) { 5.dp.toPx() }
                val labelGapY = with(density) { 3.dp.toPx() }
                val insideLabels = LinkedHashMap<Int, Float>()
                val callouts = mutableListOf<RingCallout>()
                var start = -90f
                slices.forEachIndexed { index, slice ->
                    val angle = 360f * slice.values[0] / ringTotal
                    val gap = if (slices.size == 1) 0f else minOf(1.8f, angle * .1f)
                    val usableSweep = (angle - gap).coerceAtLeast(0f)
                    val midDeg = if (angle >= 359.5f) 270f else ((start + usableSweep / 2f) % 360f + 360f) % 360f
                    val insideText = "${slice.label} · ${share(slice)}"
                    val arcLength = midR * Math.toRadians(minOf(usableSweep, 170f).toDouble()).toFloat()
                    if (insideFitsHeight && usableSweep >= 22f && insidePaint.measureText(insideText) + insidePadX <= arcLength) {
                        insideLabels[index] = midDeg
                    } else {
                        val midRad = Math.toRadians(midDeg.toDouble())
                        val align = if (cos(midRad) >= 0.0) TextAlign.Start else TextAlign.End
                        val nameLayout = textMeasurer.measure(
                            slice.label,
                            style = calloutNameStyle.copy(textAlign = align),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            constraints = Constraints(maxWidth = labelMaxW)
                        )
                        val shareLayout = textMeasurer.measure(
                            share(slice),
                            style = calloutShareStyle.copy(textAlign = align),
                            maxLines = 1,
                            constraints = Constraints(maxWidth = labelMaxW)
                        )
                        val w = maxOf(nameLayout.size.width, shareLayout.size.width)
                        val h = nameLayout.size.height + shareLayout.size.height
                        val cosA = cos(midRad).toFloat()
                        val sinA = sin(midRad).toFloat()
                        val support = abs(cosA) * w / 2f + abs(sinA) * h / 2f
                        val radial = outerR + selectedExtra / 2f + connectorGap + support
                        callouts += RingCallout(index, midDeg, midRad, nameLayout, shareLayout, w, h,
                            cosA * radial, sinA * radial)
                    }
                    start += angle
                }
                val minOutside = outerR + selectedExtra / 2f + connectorGap
                val edgePad = with(density) { 2.dp.toPx() }
                val halfWidth = widthPx / 2f - edgePad
                // Labels start right next to their slice and settle outward around the ring,
                // so clusters distribute around the perimeter instead of stacking on one side.
                var iteration = 0
                while (iteration < 140) {
                    var moved = false
                    for (i in callouts.indices) {
                        val a = callouts[i]
                        for (j in i + 1 until callouts.size) {
                            val b = callouts[j]
                            val dx = a.labelX - b.labelX
                            val dy = a.labelY - b.labelY
                            val overlapX = (a.labelWidth + b.labelWidth) / 2f + labelGapX - abs(dx)
                            val overlapY = (a.labelHeight + b.labelHeight) / 2f + labelGapY - abs(dy)
                            if (overlapX > 0.5f && overlapY > 0.5f) {
                                if (overlapX < overlapY) {
                                    val push = overlapX / 2f + 0.25f
                                    val dir = when {
                                        dx > 0.01f -> 1f
                                        dx < -0.01f -> -1f
                                        (a.index + b.index) % 2 == 0 -> 1f
                                        else -> -1f
                                    }
                                    a.labelX += dir * push
                                    b.labelX -= dir * push
                                } else {
                                    val push = overlapY / 2f + 0.25f
                                    val dir = when {
                                        dy > 0.01f -> 1f
                                        dy < -0.01f -> -1f
                                        (a.index + b.index) % 2 == 0 -> 1f
                                        else -> -1f
                                    }
                                    a.labelY += dir * push
                                    b.labelY -= dir * push
                                }
                                moved = true
                            }
                        }
                    }
                    for (item in callouts) {
                        val halfW = item.labelWidth / 2f
                        val halfH = item.labelHeight / 2f
                        val left = item.labelX - halfW
                        val right = item.labelX + halfW
                        val top = item.labelY - halfH
                        val bottom = item.labelY + halfH
                        val nx = 0f.coerceIn(left, right)
                        val ny = 0f.coerceIn(top, bottom)
                        val distance = sqrt(nx * nx + ny * ny)
                        if (distance < minOutside - 0.5f) {
                            var ux = 0f
                            var uy = 0f
                            if (distance > 0.5f) {
                                ux = nx / distance
                                uy = ny / distance
                            } else {
                                val center = sqrt(item.labelX * item.labelX + item.labelY * item.labelY)
                                if (center > 0.5f) {
                                    ux = item.labelX / center
                                    uy = item.labelY / center
                                }
                            }
                            val push = minOutside - distance
                            item.labelX += ux * push
                            item.labelY += uy * push
                            moved = true
                        }
                        if (left < -halfWidth) {
                            item.labelX = -halfWidth + halfW
                            moved = true
                        } else if (right > halfWidth) {
                            item.labelX = halfWidth - halfW
                            moved = true
                        }
                    }
                    if (!moved) break
                    iteration++
                }
                val padY = with(density) { 10.dp.toPx() }
                val ringExtent = outerR + selectedExtra / 2f + padY
                val minExtent = minOf(-ringExtent, callouts.minOfOrNull { it.labelY - it.labelHeight / 2f - padY } ?: -ringExtent)
                val maxExtent = maxOf(ringExtent, callouts.maxOfOrNull { it.labelY + it.labelHeight / 2f + padY } ?: ringExtent)
                val cx = widthPx / 2f
                val cy = -minExtent
                val hitPad = with(density) { 4.dp.toPx() }
                val hitRects = LinkedHashMap<Int, Rect>(callouts.size)
                for (item in callouts) {
                    val left = cx + item.labelX - item.labelWidth / 2f - hitPad
                    val top = cy + item.labelY - item.labelHeight / 2f - hitPad
                    hitRects[item.index] = Rect(left, top, left + item.labelWidth + 2 * hitPad, top + item.labelHeight + 2 * hitPad)
                }
                RingLabelPlan(cx, cy, maxExtent - minExtent, outerR, midR, innerR, stroke, selectedExtra, connectorGap, insideLabels, callouts, hitRects)
            }
            val canvasHeight = with(density) { plan.canvasHeightPx.toDp() }
            val innerDiameter = (with(density) { (plan.innerR * 2f).toDp() } - 12.dp).coerceAtLeast(0.dp)
            val centerTop = (with(density) { (plan.cy - plan.innerR).toDp() } + 6.dp).coerceAtLeast(0.dp)
            val linePad = with(density) { 2.dp.toPx() }
            val dotRadius = with(density) { 2.dp.toPx() }
            val lineStroke = with(density) { 1.1.dp.toPx() }
            val bendGap = with(density) { 4.dp.toPx() }
            val baselineOffset = -(insidePaint.fontMetrics.ascent + insidePaint.fontMetrics.descent) / 2f
            ChartTouchArea(data, Modifier.fillMaxWidth().height(canvasHeight), hit = { point, _ ->
                ringHit(point, plan, slices, ringTotal)?.let { index ->
                    sliceIndex = index
                    val slice = slices[index]
                    "${slice.label}\n${formatDuration(slice.values[0])} · ${share(slice)}"
                }
            }) { touch ->
                Box(touch) {
                    Canvas(Modifier.fillMaxSize().semantics {
                        contentDescription = "${current.label}, ${share(current)}, ${formatDuration(current.values[0])}"
                    }) {
                    val inset = Offset(plan.cx - plan.midR, plan.cy - plan.midR)
                    val bounds = Size(plan.midR * 2f, plan.midR * 2f)
                    val oval = RectF(inset.x, inset.y, inset.x + bounds.width, inset.y + bounds.height)
                    var start = -90f
                    for ((index, slice) in slices.withIndex()) {
                        val angle = 360f * slice.values[0] / ringTotal
                        val gap = if (slices.size == 1) 0f else minOf(1.8f, angle * .1f)
                        val stroke = plan.stroke + if (index == sliceIndex) plan.selectedExtra else 0f
                        drawArc(slice.color, start, angle - gap, false, inset, bounds, style = Stroke(stroke))
                        plan.insideLabels[index]?.let { midDeg ->
                            val usableSweep = (angle - gap).coerceAtLeast(0f).coerceAtMost(170f)
                            val textStart = midDeg - usableSweep / 2f
                            val arcPath = AndroidPath().apply {
                                if (midDeg > 0f && midDeg < 180f) {
                                    addArc(oval, textStart + usableSweep, -usableSweep)
                                } else {
                                    addArc(oval, textStart, usableSweep)
                                }
                            }
                            insidePaint.color = (if (slice.color.luminance() > 0.22f) Color(0xFF0C1820) else Color.White).toArgb()
                            drawContext.canvas.nativeCanvas.drawTextOnPath(
                                "${slice.label} · ${share(slice)}", arcPath, 0f, baselineOffset, insidePaint
                            )
                        }
                        start += angle
                    }
                    for (item in plan.callouts) {
                        val slice = slices[item.index]
                        val cosA = cos(item.midRad).toFloat()
                        val sinA = sin(item.midRad).toFloat()
                        val anchorR = plan.outerR + if (item.index == sliceIndex) plan.selectedExtra / 2f else 0f
                        val anchorX = plan.cx + cosA * anchorR
                        val anchorY = plan.cy + sinA * anchorR
                        val bendR = plan.outerR + plan.selectedExtra / 2f + bendGap
                        val bendX = plan.cx + cosA * bendR
                        val bendY = plan.cy + sinA * bendR
                        val boxLeft = plan.cx + item.labelX - item.labelWidth / 2f
                        val boxTop = plan.cy + item.labelY - item.labelHeight / 2f
                        val boxRight = boxLeft + item.labelWidth
                        val boxBottom = boxTop + item.labelHeight
                        var endX = bendX.coerceIn(boxLeft, boxRight)
                        var endY = bendY.coerceIn(boxTop, boxBottom)
                        val toElbowX = bendX - endX
                        val toElbowY = bendY - endY
                        val toElbow = sqrt(toElbowX * toElbowX + toElbowY * toElbowY)
                        if (toElbow > linePad) {
                            endX += toElbowX / toElbow * linePad
                            endY += toElbowY / toElbow * linePad
                        }
                        val leader = androidx.compose.ui.graphics.Path().apply {
                            moveTo(anchorX, anchorY)
                            lineTo(bendX, bendY)
                            lineTo(endX, endY)
                        }
                        drawCircle(slice.color, dotRadius, Offset(anchorX, anchorY))
                        drawPath(
                            leader,
                            slice.color.copy(alpha = 0.85f),
                            style = Stroke(lineStroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                        val alignRight = item.labelX < -item.labelWidth * 0.35f
                        val alignLeft = item.labelX > item.labelWidth * 0.35f
                        val nameX = when {
                            alignRight -> boxRight - item.nameLayout.size.width
                            alignLeft -> boxLeft
                            else -> boxLeft + (item.labelWidth - item.nameLayout.size.width) / 2f
                        }
                        val shareX = when {
                            alignRight -> boxRight - item.shareLayout.size.width
                            alignLeft -> boxLeft
                            else -> boxLeft + (item.labelWidth - item.shareLayout.size.width) / 2f
                        }
                        drawText(item.nameLayout, color = colors.onSurface, topLeft = Offset(nameX, boxTop))
                        drawText(
                            item.shareLayout,
                            color = colors.onSurfaceVariant,
                            topLeft = Offset(shareX, boxTop + item.nameLayout.size.height)
                        )
                    }
                }
                    Column(
                        Modifier.align(Alignment.TopCenter).padding(top = centerTop).size(innerDiameter).clearAndSetSemantics {},
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (density.fontScale <= 1.4f) {
                            Text(current.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
                        }
                        Text(share(current), maxLines = 1, style = if (density.fontScale > 1.4f)
                            MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge)
                        if (density.fontScale <= 1.4f)
                            Text(formatDuration(current.values[0]), maxLines = 1, style = MaterialTheme.typography.bodySmall)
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
    val dailyLabels = remember(data) { List(24) { "%02d".format(it) } }
    val labels = if (weekly) weekLabels else dailyLabels
    val dailyValues = remember(data, groups) {
        val result = groups.keys.associateWith { LongArray(24) }
        data.days.forEach { record ->
            for (app in record.apps) {
                val category = if (data.settings.names.isEmpty()) app.packageName.takeIf { it in result }
                    else data.policy.categories[app.packageName]?.takeIf { it in result }
                val bucket = result[category.orEmpty()] ?: continue
                record.bins?.get(app.packageName)?.let { hours ->
                    for (h in hours.indices) bucket[h] += hours[h]
                }
            }
        }
        result
    }
    val values = if (weekly) weeklyValues else dailyValues
    val series = values.map { (id, bins) ->
        HourSeries(names[id] ?: "Other", bins, groupColors[id] ?: colors.primary, data.settings.icons[id])
    }
    val dailyTotals = remember(dailyValues) { LongArray(24) { i -> dailyValues.values.sumOf { it[i] } } }
    val totals = if (weekly) weekTotals else dailyTotals
    val live = !weekly && day?.live == true
    val last = if (live) LocalTime.now().hour.coerceAtMost(labels.lastIndex) else labels.lastIndex
    var fullDay by remember(data, weekly) { mutableStateOf(false) }
    val window = if (weekly) 0..last else hourWindow(totals, last, fullDay)
    val showToggle = !weekly && (window.first > 0 || window.last < last || fullDay)
    val toggleLabel = if (fullDay) "Smart hours" else "Full day"
    val toggle = { fullDay = !fullDay }
    if (showToggle && !inlineHourToggle) {
        TextButton(onClick = toggle) { Text(toggleLabel) }
    }
    HourlyBarChart(totals, window.last, series, window.first, labels, weekly,
        if (weekly) weekMissing else emptySet(), toggleLabel.takeIf { showToggle && inlineHourToggle }, toggle)
}

@Composable
private fun HourlyBarChart(hours: LongArray, last: Int, series: List<HourSeries>, first: Int,
                           labels: List<String>, weekly: Boolean, missing: Set<Int>,
                           toggleLabel: String?, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val appearance = LocalAppearance.current
    val count = last - first + 1
    val peak = (first..last).filterNot { it in missing }.maxByOrNull { hours[it] } ?: first
    var hour by remember(hours, first, last) { mutableIntStateOf(peak) }
    fun inspect(point: Offset, size: Size, group: HourSeries?): String? {
        val index = chartHit(point, size, first, last) ?: return null
        hour = index
        if (index in missing) return "${labels[index]} · Missing"
        return chartDetails(index, labels, weekly, hours, series, group)
    }
    val reveal = remember(hours) { Animatable(if (appearance.reducedMotion) 1f else 0f) }
    LaunchedEffect(reveal) { reveal.animateTo(1f, tween(if (appearance.reducedMotion) 0 else 320)) }
    val unit = if (weekly) "week" else "hour"
    val label = labels[hour] + (if (weekly) "" else ":00") + " · " +
        if (hour in missing) "Missing" else formatDuration(hours[hour])
    val breakdown = if (hour in missing) "" else series.filter { it.values[hour] > 0 }.joinToString(", ") {
        "${it.label} ${formatDuration(it.values[hour])}"
    }
    Column {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Equal side columns center the switch while reserving two 48 dp arrow targets.
            val toggleWidth = (maxWidth - 192.dp).coerceAtLeast(48.dp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (hour == peak && hour !in missing && hours[peak] > 0) "Peak $unit" else "Selected $unit",
                        style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    Text(label, style = MaterialTheme.typography.bodySmall)
                }
                if (toggleLabel != null) {
                    TextButton(onClick = onToggle, modifier = Modifier.widthIn(max = toggleWidth),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)) {
                        Text(toggleLabel, textAlign = TextAlign.Center)
                    }
                }
                Row(if (toggleLabel != null) Modifier.weight(1f) else Modifier, horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = { hour = (hour - 1).coerceAtLeast(first) }, enabled = hour > first) {
                        Icon(Icons.Default.ChevronLeft, "Previous $unit")
                    }
                    IconButton(onClick = { hour = (hour + 1).coerceAtMost(last) }, enabled = hour < last) {
                        Icon(Icons.Default.ChevronRight, "Next $unit")
                    }
                }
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
            TimeTicks(first, last, labels)
            val scale = series.maxOfOrNull { group ->
                (first..last).maxOf { if (it in missing) 0L else group.values[it] }
            }?.coerceAtLeast(1L) ?: 1L
            for (group in series) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (group.symbol != null) CategoryIcon(group.symbol, Modifier.padding(end = 8.dp).size(20.dp), group.color)
                    else Box(Modifier.padding(end = 8.dp).size(10.dp).background(group.color, RoundedCornerShape(3.dp)))
                    Text(group.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Text(if (hour in missing) "Missing" else formatDuration(group.values[hour]), style = MaterialTheme.typography.labelLarge)
                }
                val ribbonStrip = Modifier.fillMaxWidth().semantics {
                    contentDescription = "${group.label} usage by $unit"
                    stateDescription = "$label, ${group.label} " +
                        if (hour in missing) "Missing" else formatDuration(group.values[hour])
                    progressBarRangeInfo = ProgressBarRangeInfo(hour.toFloat(), first.toFloat()..last.toFloat(), (count - 2).coerceAtLeast(0))
                    setProgress { hour = it.roundToInt().coerceIn(first, last); true }
                }
                ChartTouchArea(listOf(hours, group, first, last, missing), ribbonStrip.height(48.dp), hit = { point, size ->
                    inspect(point, size, group)
                }) { touch -> Canvas(touch.padding(vertical = 8.dp)) {
                    val step = size.width / count
                    for (i in first..last) {
                        val x = step * (i - first)
                        val gap = minOf(1.dp.toPx(), step / 8)
                        val width = step - 2 * gap
                        val corner = CornerRadius(minOf(4.dp.toPx(), width / 3))
                        val origin = Offset(x + gap, 0f)
                        val cell = Size(width, size.height)
                        if (i in missing) {
                            drawLine(colors.outline, Offset(x + gap, size.height), Offset(x + step - gap, 0f), 1.dp.toPx())
                        } else {
                            drawRoundRect(colors.surfaceVariant, origin, cell, corner)
                            if (group.values[i] > 0) {
                                val h = (size.height * group.values[i] / scale * reveal.value).coerceAtLeast(2.dp.toPx())
                                drawRoundRect(group.color, Offset(x + gap, size.height - h), Size(width, h), corner)
                            }
                        }
                        if (i == hour) drawRoundRect(colors.onSurface, origin, cell, corner, style = Stroke(1.5.dp.toPx()))
                    }
                } }
            }
        } else {
            ChartTouchArea(listOf(hours, first, last, missing), strip.height(216.dp), hit = { point, size ->
                inspect(point, size, null)
            }) { touch -> Canvas(touch.padding(vertical = 8.dp)) {
            val step = size.width / count
            drawLine(colors.outlineVariant, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
            val scale = hours[peak].coerceAtLeast(1L)
            for (i in first..last) {
                val width = minOf(step * .8f, 42.dp.toPx())
                val x = step * (i - first + .5f) - width / 2
                if (i == hour) drawCircle(colors.onSurface, 2.dp.toPx(), Offset(x + width / 2, -4.dp.toPx()))
                if (i in missing) {
                    drawLine(colors.outline, Offset(x, size.height), Offset(x + width, 0f), 1.dp.toPx())
                    continue
                }
                val h = (size.height * hours[i] / scale * reveal.value).coerceAtLeast(2.dp.toPx())
                val radius = CornerRadius(minOf(step * .18f, 6.dp.toPx()))
                if (i == hour) drawRoundRect(colors.primaryContainer, Offset(x, 0f), Size(width, size.height), radius)
                val ink = when {
                    hours[i] == 0L -> colors.outlineVariant
                    else -> colors.primary.copy(alpha = .82f)
                }
                if (series.isEmpty() || hours[i] == 0L) {
                    drawRoundRect(ink, Offset(x, size.height - h), Size(width, h), radius)
                } else {
                    var bottom = size.height
                    for (group in series) {
                        val height = h * group.values[i] / hours[i]
                        bottom -= height
                        if (height > 0f) drawRect(group.color, Offset(x, bottom), Size(width, height))
                    }
                }
                if (i == hour) drawRoundRect(colors.onSurface, Offset(x, 0f), Size(width, size.height), radius,
                    style = Stroke(1.dp.toPx()))
            }
            } }
        }
        TimeTicks(first, last, labels)
        if (missing.isNotEmpty()) Text("Diagonal marks indicate missing ${if (weekly) "weeks" else "days"}",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun TimeTicks(first: Int, last: Int, labels: List<String>) {
        val colors = MaterialTheme.colorScheme
        val count = last - first + 1
        val ticks = if (count <= 7) (first..last).toList() else List(5) { first + it * (count - 1) / 4 }
        Layout(modifier = Modifier.fillMaxWidth(), content = {
            ticks.forEach {
                Text(labels[it], maxLines = 1,
                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }) { measurables, constraints ->
            val width = constraints.maxWidth
            val marks = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
            fun left(i: Int): Int {
                val center = (ticks[i] - first + .5f) * width / count
                return (center - marks[i].width / 2f).roundToInt().coerceIn(0, width - marks[i].width)
            }
            val gap = 4.dp.roundToPx()
            val finalLeft = left(marks.lastIndex)
            layout(width, marks.maxOf { it.height }) {
                var right = -gap
                marks.forEachIndexed { i, mark ->
                    // Keep both endpoints when scaling text reduces the number of readable ticks.
                    val x = left(i)
                    if (x >= right + gap && (i == 0 || i == marks.lastIndex || x + mark.width + gap <= finalLeft)) {
                        mark.place(x, 0)
                        right = x + mark.width
                    }
                }
            }
        }
}

@Composable
fun RankedApp(app: DailyUsageStat, total: Long, extra: String? = null,
    limit: Int? = null, color: Color = MaterialTheme.colorScheme.primary, period: String = "period",
    compactMeter: Boolean = false, open: () -> Unit) {
    UsageMeter(app.appLabel, app.totalForegroundMs, app.launchCount, total, limit, color, period,
        extra, app.packageName, compactMeter = compactMeter, open = open)
}

@Composable
fun UsageMeter(name: String, used: Long, opens: Int, total: Long, limit: Int?, color: Color, period: String,
    extra: String?, pkg: String? = null, expanded: Boolean = false, consumed: Long = used,
    symbol: String? = null, compactMeter: Boolean = false, open: () -> Unit) {
    val cap = limit?.takeIf { it > 0 }?.times(60_000L)
    val appearance = LocalAppearance.current
    val ratio = consumed.toFloat() / (cap ?: total).coerceAtLeast(1)
    val share = ratio.coerceIn(0f, 1f)
    val progress by animateFloatAsState(share, tween(if (appearance.reducedMotion) 0 else 260), label = "Time share")
    val colors = MaterialTheme.colorScheme
    val titleStyle = if (compactMeter) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium
    val detailStyle = if (compactMeter) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium
    val action = if (pkg != null) "Show usage" else if (expanded) "Hide apps" else "Show apps"
    Column(Modifier.fillMaxWidth().then(if (pkg != null && !appearance.showAppNames) {
        Modifier.semantics { contentDescription = name }
    } else Modifier).clickable(onClickLabel = action, onClick = open)
        .padding(horizontal = if (compactMeter) 12.dp else 0.dp,
            vertical = if (appearance.density == DensityMode.Compact) 10.dp else 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (pkg != null) InstalledIcon(pkg, if (compactMeter) 44.dp else 48.dp)
            else CategoryIcon(symbol, Modifier.size(if (compactMeter) 32.dp else 36.dp), color)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth()) {
                    if (pkg == null || appearance.showAppNames) {
                        Text(name, Modifier.weight(1f).alignByBaseline().padding(end = 8.dp), style = titleStyle)
                    } else Spacer(Modifier.weight(1f))
                    if (pkg == null) Text(if (expanded) "Hide" else "Apps", Modifier.alignByBaseline().padding(end = 12.dp),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    Text(formatDuration(used), Modifier.alignByBaseline(), style = titleStyle.copy(fontFeatureSettings = "tnum"))
                }
                val percent = if (ratio in 0f..0.00499f && ratio > 0) "<1%" else "${(ratio * 100).roundToInt()}%"
                val basis = if (limit == 0) "Always blocked" else "$percent of ${cap?.let(::formatDuration) ?: period}"
                Text("$basis · $opens opens", Modifier.fillMaxWidth().padding(top = 4.dp), textAlign = TextAlign.End,
                    style = detailStyle, color = colors.onSurfaceVariant)
            }
        }
        if (limit != 0) LinearProgressIndicator(progress = { progress }, color = color,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp, start = if (compactMeter) 8.dp else 0.dp,
                end = if (compactMeter) 8.dp else 0.dp).height(if (compactMeter) 3.dp else 6.dp).clearAndSetSemantics {},
            trackColor = colors.surfaceVariant)
        if (extra != null && limit != 0) Text(extra, Modifier.padding(top = 8.dp),
            color = colors.onSurfaceVariant, style = detailStyle)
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
