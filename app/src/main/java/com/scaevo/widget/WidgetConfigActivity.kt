package com.scaevo.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.scaevo.MainActivity
import com.scaevo.R
import com.scaevo.blocking.RuleStore
import com.scaevo.data.repository.UsageRepository
import com.scaevo.data.settings.UserSettingsRepository
import com.scaevo.data.settings.isDark
import com.scaevo.ui.theme.AppTheme
import com.scaevo.worker.WidgetRefreshWorker
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private data class TargetChoice(val id: String, val label: String)

@AndroidEntryPoint
class WidgetConfigActivity : ComponentActivity() {
    @Inject lateinit var rules: RuleStore
    @Inject lateinit var usage: UsageRepository
    @Inject lateinit var settings: UserSettingsRepository
    private var choices by mutableStateOf<List<TargetChoice>?>(null)
    private var message by mutableIntStateOf(R.string.widget_config_loading)
    private var selected by mutableStateOf<Set<String>>(emptySet())
    private var fromWidget by mutableStateOf(false)
    private var saving by mutableStateOf(false)
    private var saveError by mutableStateOf(false)
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var type: WidgetTarget

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        type = widgetTarget(this, widgetId) ?: run { finish(); return }
        fromWidget = intent.getBooleanExtra(EXTRA_FROM_WIDGET, false) ||
            intent.action != AppWidgetManager.ACTION_APPWIDGET_CONFIGURE
        val data = intent.data
        if (data != null && (data.scheme != "scaevo" || data.host != "widget" ||
                data.pathSegments != listOf(type.name.lowercase(), widgetId.toString()))) {
            finish()
            return
        }
        selected = if (type == WidgetTarget.Opening) WidgetConfigStore(this).getSet(type, widgetId)
            else WidgetConfigStore(this).get(type, widgetId)?.let { setOf(it) }.orEmpty()
        setContent {
            val appearance by settings.appearance.collectAsState()
            AppTheme(appearance.mode.isDark(isSystemInDarkTheme()), appearance) { picker() }
        }
        lifecycleScope.launch { loadChoices() }
    }

    private suspend fun loadChoices() {
        try {
            val policy = rules.refresh()
            val options = if (type == WidgetTarget.Budget) {
                policy.policy().limits.keys.mapNotNull { id ->
                    val label = if (id.startsWith("@")) policy.names[id] else appLabel(id)
                    label?.let { TargetChoice(id, it) }
                }
            } else {
                val day = usage.readDay()
                if (day == null) {
                    message = R.string.widget_config_access
                    choices = emptyList()
                    return
                }
                day.apps.filter { it.totalForegroundMs > 0 && it.packageName !in policy.policy().excluded }
                    .map { TargetChoice(it.packageName, it.appLabel) }
            }
            choices = options.sortedWith(compareBy<TargetChoice> { !it.id.startsWith("@") }
                .thenBy { it.label.lowercase() })
            message = R.string.widget_config_empty
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            Log.w("WidgetConfig", "Unable to load widget choices", failure)
            message = R.string.widget_config_error
            choices = emptyList()
        }
    }

    private fun appLabel(id: String): String? = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(id, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) { null }

    private fun save() {
        if (saving) return
        saving = true
        saveError = false
        lifecycleScope.launch {
            try {
                loadChoices()
                saveConfirmed()
            } finally {
                saving = false
            }
        }
    }

    private fun saveConfirmed() {
        val options = choices.orEmpty()
        val chosen = selected.filter { value -> options.any { it.id == value } }.toSet()
        if (chosen.isEmpty()) return
        if (type == WidgetTarget.Budget && chosen.size != 1) return
        if (widgetTarget(this, widgetId) != type) return
        try {
            val store = WidgetConfigStore(this)
            if (type == WidgetTarget.Budget) store.put(type, widgetId, chosen.first())
            else store.putSet(type, widgetId, chosen)
        } catch (failure: Exception) {
            Log.w("WidgetConfig", "Unable to save widget choice", failure)
            saveError = true
            return
        }
        setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        WidgetRefreshWorker.schedule(this)
        WidgetRefreshWorker.refresh(this)
        finish()
    }

    private fun openHome() {
        startActivity(Intent(this, MainActivity::class.java)
            .setAction("com.scaevo.widget.OPEN_HOME")
            .putExtra("shortcut", "dashboard")
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    @Composable
    private fun picker() {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (type == WidgetTarget.Budget) R.string.widget_config_budget
                        else R.string.widget_config_opening),
                        modifier = Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    if (type == WidgetTarget.Opening && fromWidget) {
                        IconButton(onClick = ::openHome) {
                            Icon(Icons.Outlined.Home, contentDescription = stringResource(R.string.widget_config_home))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(if (type == WidgetTarget.Budget) R.string.widget_b_config_budget_hint
                    else R.string.widget_b_config_opening_hint), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(16.dp))
                val options = choices
                if (options.isNullOrEmpty()) Text(stringResource(message), Modifier.weight(1f).padding(top = 12.dp))
                else LazyColumn(Modifier.weight(1f)) {
                    items(options, key = { it.id }) { choice ->
                        val checked = choice.id in selected
                        Surface(shape = RoundedCornerShape(12.dp),
                            color = if (checked) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surface) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .clickable(enabled = !saving) {
                                    selected = if (type == WidgetTarget.Budget) setOf(choice.id)
                                    else if (checked) selected - choice.id else selected + choice.id
                                },
                                verticalAlignment = Alignment.CenterVertically) {
                                if (type == WidgetTarget.Budget) RadioButton(checked, onClick = null)
                                else Checkbox(checked, onCheckedChange = null)
                                Text(choice.label, Modifier.weight(1f).padding(vertical = 12.dp, horizontal = 8.dp))
                            }
                        }
                    }
                }
                if (saveError) Text(stringResource(R.string.widget_b_save_error), color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { finish() }, enabled = !saving) { Text(stringResource(R.string.widget_config_cancel)) }
                    Button(onClick = ::save,
                        enabled = !saving && options?.any { it.id in selected } == true) {
                        Text(stringResource(R.string.widget_config_save))
                    }
                }
            }
        }
    }
}
