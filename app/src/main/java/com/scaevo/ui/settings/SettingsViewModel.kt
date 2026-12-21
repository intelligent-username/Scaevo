package com.scaevo.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scaevo.blocking.RuleStore
import com.scaevo.data.settings.LocalFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import com.scaevo.data.settings.UserSettingsRepository
import com.scaevo.data.settings.Appearance
import com.scaevo.data.settings.parseWarnings
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: UserSettingsRepository,
    private val rules: RuleStore,
    private val files: LocalFiles
) : ViewModel() {
    val darkModeEnabled = settingsRepository.darkModeEnabled
    val appearance = settingsRepository.appearance
    val warningMinutes = settingsRepository.warningMinutes
    val settings = rules.state
    val undo = rules.undo
    val message = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)

    fun setDarkModeEnabled(enabled: Boolean) {
        settingsRepository.setDarkModeEnabled(enabled)
    }

    fun setAppearance(value: Appearance) = settingsRepository.setAppearance(value)
    fun setWarnings(value: String): Boolean {
        val parsed = parseWarnings(value) ?: return false
        settingsRepository.setWarningMinutes(parsed)
        return true
    }

    fun edit(key: String, value: String) = perform {
        val saved = rules.editProtection(key, value)
        if (key in saved.ledger.pending) "Change scheduled" else "Saved"
    }

    fun cancel(key: String) = perform { rules.cancel(key); "Change cancelled" }
    fun undo(id: Long) = perform { if (rules.undoProtection(id)) "Protection restored" else "Undo expired" }
    fun export(uri: Uri) = perform { files.export(uri) }
    fun restore(uri: Uri) = perform { files.restore(uri) }

    private fun perform(action: suspend () -> String) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                message.value = action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                message.value = error.message?.take(140) ?: "Could not complete this action"
            } finally {
                busy.value = false
            }
        }
    }
}
