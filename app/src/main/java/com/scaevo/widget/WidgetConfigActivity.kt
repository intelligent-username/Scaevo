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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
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
    private var selected by mutableStateOf<String?>(null)
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var type: WidgetTarget

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        type = widgetTarget(this, widgetId) ?: run { finish(); return }
        val data = intent.data
        if (data != null && (data.scheme != "scaevo" || data.host != "widget" ||
                data.pathSegments != listOf(type.name.lowercase(), widgetId.toString()))) {
            finish()
            return
        }
        selected = WidgetConfigStore(this).get(type, widgetId)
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
        lifecycleScope.launch {
            loadChoices()
            saveConfirmed()
        }
    }

    private fun saveConfirmed() {
        val value = selected ?: return
        if (widgetTarget(this, widgetId) != type || choices?.none { it.id == value } != false) return
        WidgetConfigStore(this).put(type, widgetId, value)
        setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        WidgetRefreshWorker.schedule(this)
        WidgetRefreshWorker.refresh(this)
        finish()
    }

    @Composable
    private fun picker() {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Text(stringResource(if (type == WidgetTarget.Budget) R.string.widget_config_budget
                    else R.string.widget_config_opening), style = MaterialTheme.typography.headlineSmall)
                val options = choices
                if (options.isNullOrEmpty()) Text(stringResource(message), Modifier.weight(1f))
                else LazyColumn(Modifier.weight(1f)) {
                    items(options, key = { it.id }) { choice ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { selected = choice.id }) {
                            RadioButton(selected == choice.id, onClick = { selected = choice.id })
                            Text(choice.label, Modifier.padding(top = 12.dp))
                        }
                    }
                }
                Row {
                    TextButton(onClick = { finish() }) { Text(stringResource(R.string.widget_config_cancel)) }
                    Button(onClick = ::save, enabled = options?.any { it.id == selected } == true) {
                        Text(stringResource(R.string.widget_config_save))
                    }
                }
            }
        }
    }
}
