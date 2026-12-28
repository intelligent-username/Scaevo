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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ORIGINAL = "widget.original"
private const val DRAFT = "widget.draft"
private const val TARGET = "widget.target"

@AndroidEntryPoint
class WidgetConfigActivity : ComponentActivity() {
    @Inject lateinit var rules: RuleStore
    @Inject lateinit var usage: UsageRepository
    @Inject lateinit var settings: UserSettingsRepository
    private lateinit var original: Set<String>
    private var choices by mutableStateOf<List<TargetChoice>>(emptyList())
    private var loadError by mutableStateOf<Int?>(null)
    private var loading by mutableStateOf(false)
    private var selected by mutableStateOf<Set<String>>(emptySet())
    private var fromWidget by mutableStateOf(false)
    private var saving by mutableStateOf(false)
    private var saveError by mutableStateOf<Int?>(null)
    private var generation = 0L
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
        if (savedInstanceState?.getString(TARGET)?.let { it != type.name } == true) {
            finish()
            return
        }
        original = savedInstanceState?.getStringArray(ORIGINAL)?.toSet()
            ?: WidgetConfigStore(this).getSet(type, widgetId)
        selected = savedInstanceState?.getStringArray(DRAFT)?.toSet() ?: original
        setContent {
            val appearance by settings.appearance.collectAsState()
            AppTheme(appearance.mode.isDark(isSystemInDarkTheme()), appearance) { picker() }
        }
        reload(commit = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::original.isInitialized) {
            outState.putString(TARGET, type.name)
            outState.putStringArray(ORIGINAL, original.toTypedArray())
            outState.putStringArray(DRAFT, selected.toTypedArray())
        }
        super.onSaveInstanceState(outState)
    }

    private fun reload(commit: Boolean) {
        if (loading || saving || isFinishing || isDestroyed) return
        val request = SelectionRequest(++generation, original, selected.toSet(), type == WidgetTarget.Budget)
        loading = true
        saving = commit
        loadError = null
        saveError = null
        lifecycleScope.launch {
            try {
                loadChoices(request)
                if (commit && generation == request.generation && !isFinishing && !isDestroyed &&
                    !isChangingConfigurations && loadError == null && selected == request.draft) {
                    saveConfirmed(request)
                }
            } finally {
                if (generation == request.generation) {
                    loading = false
                    saving = false
                }
            }
        }
    }

    private suspend fun readChoices(draft: Set<String>): List<TargetChoice>? = withContext(Dispatchers.IO) {
        val options = if (type == WidgetTarget.Budget) {
            val policy = rules.refresh()
            policy.policy().limits.keys.mapNotNull { id ->
                val label = if (id.startsWith("@")) policy.names[id] else appLabel(id)
                label?.let { TargetChoice(id, it) }
            }
        } else {
            val day = usage.readDay() ?: return@withContext null
            val used = day.apps.filter { it.totalForegroundMs > 0 }.map { it.packageName }.toSet()
            openingChoices(used, original, draft, rules.state.value.policy().excluded, ::appLabel)
        }
        options.sortedWith(compareBy<TargetChoice> { !it.id.startsWith("@") }.thenBy { it.label.lowercase() })
    }

    private suspend fun loadChoices(request: SelectionRequest) {
        try {
            val options = readChoices(request.draft)
            if (request.generation != generation) return
            if (options == null) loadError = R.string.widget_config_access
            else choices = options
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            Log.w("WidgetConfig", "Unable to load widget choices", failure)
            if (request.generation == generation) loadError = R.string.widget_config_error
        }
    }

    private fun appLabel(id: String): String? = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(id, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) { null }

    private fun save() {
        if (loadError == null && validateSelection(selected, choices, type == WidgetTarget.Budget))
            reload(commit = true)
    }

    private fun saveConfirmed(request: SelectionRequest) {
        try {
            val store = WidgetConfigStore(this)
            val sameWidget = widgetTarget(this, widgetId) == type
            val stored = store.getSet(type, widgetId)
            val policy = rules.state.value.policy()
            val eligible = if (request.budget) policy.limits.keys.containsAll(request.draft)
                else request.draft.none { it in policy.excluded }
            if (!request.canCommit(generation, choices, sameWidget, stored, eligible)) {
                if (!sameWidget || stored != original) saveError = R.string.widget_changed
                else if (request.budget || validateSelection(request.draft, choices, false))
                    loadError = R.string.widget_config_error
                return
            }
            if (request.budget) store.put(type, widgetId, request.draft.single())
            else store.putSet(type, widgetId, request.draft)
        } catch (failure: Exception) {
            Log.w("WidgetConfig", "Unable to save widget choice", failure)
            saveError = R.string.widget_b_save_error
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
                pickerHeader()
                Spacer(Modifier.height(16.dp))
                pickerStatus()
                LazyColumn(Modifier.weight(1f)) {
                    items(choices, key = { it.id }) { choice -> choiceRow(choice) }
                }
                saveError?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { finish() }, enabled = !saving) { Text(stringResource(R.string.widget_config_cancel)) }
                    Button(onClick = ::save,
                        enabled = !saving && !loading && loadError == null && saveError != R.string.widget_changed &&
                            validateSelection(selected, choices, type == WidgetTarget.Budget)) {
                        Text(stringResource(R.string.widget_config_save))
                    }
                }
            }
        }
    }

    @Composable
    private fun pickerHeader() {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(if (type == WidgetTarget.Budget) R.string.widget_config_budget
                else R.string.widget_opening_title),
                modifier = Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            if (type == WidgetTarget.Opening && fromWidget) {
                IconButton(onClick = ::openHome, enabled = !saving) {
                    Icon(Icons.Outlined.Home, contentDescription = stringResource(R.string.widget_config_home))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(if (type == WidgetTarget.Budget) R.string.widget_b_config_budget_hint
            else R.string.widget_opening_hint), style = MaterialTheme.typography.bodyMedium)
    }

    @Composable
    private fun pickerStatus() {
        val error = loadError
        when {
            loading -> Text(stringResource(R.string.widget_config_loading))
            error != null -> {
                Text(stringResource(error))
                TextButton(onClick = { reload(commit = false) }) { Text(stringResource(R.string.widget_retry_choices)) }
            }
            choices.isEmpty() -> Text(stringResource(R.string.widget_config_empty))
            choices.any { it.removalOnly != null && it.id in selected } ->
                Text(stringResource(R.string.widget_remove_invalid), color = MaterialTheme.colorScheme.error)
        }
    }

    @Composable
    private fun choiceRow(choice: TargetChoice) {
        val checked = choice.id in selected
        val enabled = !saving && !loading && loadError == null && (checked || choice.removalOnly == null)
        val label = when (choice.removalOnly) {
            RemovalReason.Excluded -> stringResource(R.string.widget_choice_excluded, choice.id)
            RemovalReason.Unavailable -> stringResource(R.string.widget_choice_unavailable, choice.id)
            null -> choice.label
        }
        Surface(shape = RoundedCornerShape(12.dp),
            color = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled) {
                if (loading || saving || loadError != null) return@clickable
                selected = if (type == WidgetTarget.Budget) setOf(choice.id)
                else if (checked) selected - choice.id else selected + choice.id
            }, verticalAlignment = Alignment.CenterVertically) {
                if (type == WidgetTarget.Budget) RadioButton(checked, onClick = null, enabled = enabled)
                else Checkbox(checked, onCheckedChange = null, enabled = enabled)
                Text(label, Modifier.weight(1f).padding(vertical = 12.dp, horizontal = 8.dp))
            }
        }
    }
}
