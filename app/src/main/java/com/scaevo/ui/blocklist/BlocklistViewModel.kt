package com.scaevo.ui.blocklist

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scaevo.blocking.AppBlockingAccessibilityService
import com.scaevo.blocking.RuleStore
import com.scaevo.blocking.suggestedCategory
import com.scaevo.data.usage.UsageStatsHelper
import com.scaevo.ui.utils.requireBlockingAccess
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

@HiltViewModel
class BlocklistViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val rules: RuleStore,
    private val usage: UsageStatsHelper
) : ViewModel() {
    val settings = rules.state
    val apps = MutableStateFlow<Map<String, String>?>(null)
    val today = MutableStateFlow<Map<String, Long>?>(null)
    val suggestions = MutableStateFlow<Map<String, String>>(emptyMap())
    val feedback = MutableStateFlow<String?>(null)
    val activeLabels = MutableStateFlow<Map<String, String>>(emptyMap())
    private var inventory: Job? = null

    private fun runAction(action: suspend () -> Unit): Job =
        viewModelScope.launch(Dispatchers.IO) {
            try {
                action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                feedback.value = error.message ?: "Could not update budgets. Try again."
            }
        }
    fun refresh() {
        runAction {
            val policy = rules.refresh().policy()
            activeLabels.value = policy.limits.keys.filterNot { it.startsWith("@") }.associateWith(usage::getAppLabel)
            val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            today.value = usage.snapshot(start, System.currentTimeMillis())?.byPackage?.mapValues { it.value.sum() }
        }
    }

    fun loadInventory(force: Boolean = false) {
        if (inventory?.isActive == true || (!force && apps.value != null)) return
        inventory = runAction { readInventory() }
    }

    private fun readInventory() {
        val keyboard = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.let { ComponentName.unflattenFromString(it)?.packageName }
        val phone = context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        val safe = AppBlockingAccessibilityService.systemPackages + listOfNotNull(keyboard, phone)
        val installed = usage.getInstalledUserApps().filterNot { (pkg, _) ->
            pkg in safe
        }
        apps.value = installed.associate { it.pkg to it.label }
        suggestions.value = installed.mapNotNull { (pkg, _, category) ->
            // Scaevo is seeded once. Never undo a manual unassignment via suggestions.
            if (pkg == context.packageName) return@mapNotNull null
            val title = suggestedCategory(pkg) ?: when (category) {
                ApplicationInfo.CATEGORY_GAME -> "Games"
                ApplicationInfo.CATEGORY_SOCIAL -> "Social"
                ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_AUDIO -> "Entertainment"
                ApplicationInfo.CATEGORY_PRODUCTIVITY -> "Productivity"
                else -> null
            }
            title?.let { pkg to it }
        }.toMap()
    }

    fun suggest() {
        runAction {
            val before = settings.value
            val saved = rules.applySuggestions(suggestions.value)
            feedback.value = if (saved.ledger == before.ledger) "No new suggestions" else "Saved"
        }
    }

    fun save(changes: Map<String, String?>) {
        if (changes.values.any { it != null } && !hasAccess()) return
        runAction {
            val saved = rules.editAll(changes)
            feedback.value = if (changes.keys.any { it in saved.ledger.pending }) "Change scheduled" else "Saved"
        }
    }

    fun cancel(key: String) = runAction { rules.cancel(key) }
    private fun hasAccess() = requireBlockingAccess(context) { feedback.value = it }

    fun start(id: String) {
        if (hasAccess()) runAction { rules.startFocus(id) }
    }
}
