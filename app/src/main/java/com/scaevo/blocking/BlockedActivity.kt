package com.scaevo.blocking

import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.scaevo.MainActivity
import com.scaevo.data.settings.UserSettingsRepository
import com.scaevo.data.settings.isDark
import com.scaevo.data.usage.UsageStatsHelper
import com.scaevo.focus.BankMode
import com.scaevo.focus.BankStore
import com.scaevo.ui.theme.AppTheme
import dagger.hilt.android.AndroidEntryPoint
import java.time.ZonedDateTime
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Notice(
    val target: String, val label: String, val explanation: BlockExplanation, val names: Map<String, String>
)

@AndroidEntryPoint
class BlockedActivity : ComponentActivity() {
    @Inject lateinit var preferences: UserSettingsRepository
    @Inject lateinit var rules: RuleStore
    @Inject lateinit var bank: BankStore
    @Inject lateinit var usage: UsageStatsHelper
    private var notice by mutableStateOf<Notice?>(null)
    private var checking by mutableStateOf(true)
    private var refreshJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val appearance = preferences.appearance.collectAsStateWithLifecycle().value
            AppTheme(appearance.mode.isDark(isSystemInDarkTheme()), appearance) {
                BackHandler { home() }
                BlockNotice(notice, checking, ::home, ::focus)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onPause() {
        refreshJob?.cancel()
        super.onPause()
    }

    private fun refresh() {
        refreshJob?.cancel()
        notice = null
        checking = true
        val target = intent.getStringExtra("target")?.takeIf { it.isNotBlank() && it.length <= 300 }
        if (target == null) {
            checking = false
            return
        }
        val label = intent.getStringExtra("label")?.take(200)?.takeIf { it.isNotBlank() } ?: target
        refreshJob = lifecycleScope.launch {
            while (isActive) {
                notice = currentNotice(target, label)
                checking = false
                delay(1_000)
            }
        }
    }

    private suspend fun currentNotice(target: String, label: String): Notice? {
        val settings = rules.state.value
        val now = ZonedDateTime.now()
        val policy = settings.policy(now.toLocalDate())
        val preliminary = policy.evaluate(target, now, null)
        val measured = if (preliminary.reason == "Usage access unavailable") readUsage(now) else null
        val live = try {
            bank.projectedWhenReady()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("BlockedActivity", "Relax state unavailable", error)
            null
        }
        // Treat an unavailable bank as no active Relax credit so the notice still explains the block.
        val available = live?.let { it.running && it.mode == BankMode.Relax && it.balanceMs > 0 } == true
        val currentTime = ZonedDateTime.now()
        if (settings != rules.state.value || now.toLocalDate() != currentTime.toLocalDate()) return null
        return Notice(target, label, policy.explain(target, currentTime, measured, available), settings.names)
    }

    private suspend fun readUsage(now: ZonedDateTime): Map<String, Long>? = withContext(Dispatchers.IO) {
        try {
            val start = now.toLocalDate().atStartOfDay(now.zone).toInstant().toEpochMilli()
            usage.snapshot(start, now.toInstant().toEpochMilli(), zone = now.zone)
                ?.takeIf { it.hasEvents }?.byPackage?.mapValues { it.value.sum() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("BlockedActivity", "Usage unavailable", error)
            null
        }
    }

    private fun home() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        finish()
    }

    private fun focus() {
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("shortcut", "focus"))
        finish()
    }
}

private fun reasonName(reason: BlockReason, notice: Notice): String =
    listOf(reason.kind, reason.detail, reason.target?.let {
        notice.names[it] ?: if (it == notice.target) notice.label else it
    }.orEmpty())
        .filter { it.isNotBlank() }.joinToString(" · ")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BlockNotice(notice: Notice?, checking: Boolean, home: () -> Unit, focus: () -> Unit) {
    val context = LocalContext.current
    val primary = notice?.explanation?.primary
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(if (checking) "Checking restriction" else primary?.kind ?: "Restriction changed",
                style = MaterialTheme.typography.headlineMedium)
            notice?.let { Text(it.label, style = MaterialTheme.typography.bodyLarge) }
            if (primary != null && notice != null) {
                Text("Rule: ${reasonName(primary, notice)}", style = MaterialTheme.typography.titleLarge)
                primary.untilMs?.let { Text("Rule ends ${formatEnd(context, it)}") }
                notice.explanation.secondary.take(12).forEach { reason ->
                    val end = reason.untilMs?.let { " · ends ${formatEnd(context, it)}" }.orEmpty()
                    Text("${reasonName(reason, notice)} · ${reason.state.name.lowercase()}$end",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (!checking) {
                Text("The earlier explanation is unavailable or no longer applies.")
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = home, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close") }
                Button(onClick = home, modifier = Modifier.heightIn(min = 48.dp)) { Text("Home") }
                OutlinedButton(onClick = focus, modifier = Modifier.heightIn(min = 48.dp)) { Text("Focus") }
            }
        }
    }
}

private fun formatEnd(context: android.content.Context, end: Long): String {
    val date = Date(end)
    return "${DateFormat.getMediumDateFormat(context).format(date)} · ${DateFormat.getTimeFormat(context).format(date)}"
}
