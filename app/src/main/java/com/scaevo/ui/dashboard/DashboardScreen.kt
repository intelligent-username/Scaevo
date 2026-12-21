package com.scaevo.ui.dashboard

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
                    HourlyBarChart(remember(day) { day.snapshot.hourly() }, asOf.hour)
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
                    Text(if (day.apps.isEmpty()) "No tracked activity yet" else "Most used",
                        Modifier.padding(top = 28.dp, bottom = 4.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                }
                items(day.apps, key = { it.packageName }) { app ->
                    val decision = state.policy.evaluate(app.packageName,
                        Instant.ofEpochMilli(day.asOfMs).atZone(ZoneId.systemDefault()), measured)
                    val detail = if (decision.blocked) decision.reason else decision.remainingMs?.let { "${formatDuration(it)} left" }
                    RankedApp(app, total, detail) { onNavigateToAppDetail(app.packageName) }
                }
            }
        }
    }
}
