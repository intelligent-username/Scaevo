package com.scaevo.ui.dashboard

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scaevo.blocking.AppBlockingAccessibilityService
import com.scaevo.ui.components.HourlyBarChart
import com.scaevo.ui.components.RankedApp
import com.scaevo.ui.components.HourSeries
import com.scaevo.ui.components.UsageMeter
import com.scaevo.ui.components.categoryColor
import com.scaevo.ui.utils.formatDuration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel, onNavigateToReport: () -> Unit,
    onNavigateToBlocklist: () -> Unit, onNavigateToAppDetail: (String) -> Unit,
    onNavigateToSettings: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val connected by AppBlockingAccessibilityService.connected.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val day = state.day
    val groups = remember(state) {
        if (state.policy.categories.isEmpty()) emptyMap() else day?.apps.orEmpty().groupBy {
            state.policy.categories[it.packageName].orEmpty()
        }.entries.sortedByDescending { entry -> entry.value.sumOf { it.totalForegroundMs } }
            .associate { it.key to it.value }
    }
    val order = remember(state.categories) { state.categories.keys.sorted() }
    val series = groups.map { (id, members) ->
        val values = remember(day, members) {
            LongArray(24) { h -> members.sumOf { day?.snapshot?.byPackage?.get(it.packageName)?.get(h) ?: 0L } }
        }
        id to HourSeries(state.categories[id] ?: "Other", values, categoryColor(order.indexOf(id)))
    }.toMap()
    val colors = MaterialTheme.colorScheme
    Scaffold(topBar = {
        TopAppBar(title = { Text("Today") }, actions = {
            IconButton(onClick = viewModel::loadToday) { Icon(Icons.Outlined.Refresh, "Refresh usage") }
            IconButton(onClick = onNavigateToSettings) { Icon(Icons.Outlined.Settings, "Settings") }
        })
    }) { inset ->
        LazyColumn(Modifier.fillMaxSize().padding(inset), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
            item {
                AnimatedVisibility(!connected) {
                    OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                        Text("Blocking disconnected · Check access", color = colors.error)
                    }
                }
            }
            if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if (day == null) item {
                Text("Usage isn’t available right now.")
                TextButton(onClick = viewModel::loadToday) { Text("Try again") }
            } else {
                val total = day.apps.sumOf { it.totalForegroundMs }
                val asOf = Instant.ofEpochMilli(day.asOfMs).atZone(ZoneId.systemDefault())
                item {
                    Text(asOf.format(DateTimeFormatter.ofPattern("EEEE, d MMMM · HH:mm")),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    AnimatedContent(formatDuration(total), label = "Daily total") {
                        Text(it, Modifier.semantics { heading() }, style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium, letterSpacing = (-2).sp)
                    }
                    Text("${day.snapshot.unlocks} unlocks  ·  ${day.apps.sumOf { it.launchCount }} opens  ·  ${state.interventions} blocks",
                        color = colors.onSurfaceVariant)
                    Spacer(Modifier.height(24.dp))
                    HourlyBarChart(remember(day) { day.snapshot.hourly() }, asOf.hour, series.values.toList())
                    Spacer(Modifier.height(20.dp))
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(onClick = onNavigateToReport, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Reports") }
                    Button(onClick = onNavigateToBlocklist, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Budgets") }
                }
            }
            if (day != null) {
                val total = day.apps.sumOf { it.totalForegroundMs }
                val measured = day.apps.associate { it.packageName to it.totalForegroundMs }
                item {
                    Text(if (day.apps.isEmpty()) "No tracked activity yet" else if (groups.isEmpty()) "Most used" else "Categories",
                        Modifier.padding(top = 28.dp, bottom = 4.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                }
                items(groups.keys.toList(), key = { "group:$it" }) { id ->
                    val members = groups.getValue(id)
                    val group = series.getValue(id)
                    val limit = state.policy.limits[id]
                    val actual = group.values.sum()
                    val spent = if (limit != null && limit > 0) state.policy.consumed(id, measured) else actual
                    var expanded by rememberSaveable(id) { mutableStateOf(false) }
                    UsageMeter(group.label, spent, members.sumOf { it.launchCount }, total, limit, group.color, "today",
                        if (spent != actual) "Includes ${formatDuration(spent - actual)} used by former members" else null,
                        expanded = expanded) { expanded = !expanded }
                    AnimatedVisibility(expanded) {
                        Column(Modifier.padding(start = 20.dp)) {
                            members.forEach { app ->
                                val own = state.policy.limits[app.packageName]
                                val remaining = limit?.let { it * 60_000L - spent }
                                val detail = when {
                                    limit == 0 -> "Category blocked"
                                    remaining == null -> null
                                    remaining <= 0L -> "Shared limit reached"
                                    own == null || remaining < own * 60_000L - app.totalForegroundMs ->
                                        "${formatDuration(remaining)} left in ${group.label}"
                                    else -> null
                                }
                                RankedApp(app, total, detail, own, group.color, "today") { onNavigateToAppDetail(app.packageName) }
                            }
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                }
                if (groups.isEmpty()) items(day.apps, key = { it.packageName }) { app ->
                    val decision = state.policy.evaluate(app.packageName,
                        Instant.ofEpochMilli(day.asOfMs).atZone(ZoneId.systemDefault()), measured)
                    val detail = if (decision.blocked) decision.reason else decision.remainingMs?.let { "${formatDuration(it)} left" }
                    RankedApp(app, total, detail, state.policy.limits[app.packageName], period = "today") {
                        onNavigateToAppDetail(app.packageName)
                    }
                }
            }
        }
    }
}
