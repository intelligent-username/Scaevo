package com.scaevo.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scaevo.blocking.RuleStore
import com.scaevo.blocking.ColorRules
import com.scaevo.data.settings.LocalFiles
import com.scaevo.data.settings.ImportPreview
import com.scaevo.data.settings.PendingCreditConfirmation
import com.scaevo.focus.CreditMergeResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import com.scaevo.data.settings.UserSettingsRepository
import com.scaevo.data.settings.Appearance
import com.scaevo.data.settings.parseWarnings
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

data class ImportReview(val uri: Uri, val preview: ImportPreview)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: UserSettingsRepository,
    private val rules: RuleStore,
    private val files: LocalFiles
) : ViewModel() {
    val appearance = settingsRepository.appearance
    val warningMinutes = settingsRepository.warningMinutes
    internal val colors = settingsRepository.colors
    internal fun setColors(value: ColorRules) = settingsRepository.setColors(value)
    val settings = rules.state
    val undo = rules.undo
    val message = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val importReview = MutableStateFlow<ImportReview?>(null)
    val creditReview = MutableStateFlow<PendingCreditConfirmation?>(null)

    fun updateAppearance(transform: (Appearance) -> Appearance) = settingsRepository.updateAppearance(transform)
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
    fun previewImport(uri: Uri) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                importReview.value = ImportReview(uri, files.previewImport(uri))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                message.value = error.message?.take(140) ?: "Could not read this backup"
            } finally {
                busy.value = false
            }
        }
    }

    fun dismissImport() {
        if (!busy.value) importReview.value = null
    }

    fun confirmImport(importCredits: Boolean) {
        val review = importReview.value ?: return
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                val outcome = files.restore(
                    review.uri, importCredits && review.preview.hasCredit, review.preview.estimatedBalanceMs
                )
                importReview.value = null
                message.value = outcome.message
                creditReview.value = outcome.pendingCredit
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                message.value = error.message?.take(140) ?: "Could not complete this action"
            } finally {
                busy.value = false
            }
        }
    }

    fun confirmUpdatedCredit() {
        val pending = creditReview.value ?: return
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                when (val result = files.applyCredit(pending.importedMs, pending.rulesFresh, pending.estimatedBalanceMs)) {
                    is CreditMergeResult.Applied -> {
                        creditReview.value = null
                        message.value = "Credits restored."
                    }
                    is CreditMergeResult.Changed -> {
                        creditReview.value = pending.copy(
                            currentBalanceMs = result.current.balanceMs, estimatedBalanceMs = result.estimatedBalanceMs
                        )
                        message.value = "Credit balance changed again. Review the updated result."
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val detail = error.message?.take(140) ?: "Could not complete this action"
                message.value = "Import finished, but credits were not applied: $detail"
            } finally {
                busy.value = false
            }
        }
    }

    fun declineUpdatedCredit() {
        if (busy.value) return
        creditReview.value = null
        message.value = "Credits were not imported."
    }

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
