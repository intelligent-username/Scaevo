package com.scaevo.widget

internal enum class RemovalReason { Excluded, Unavailable }

internal data class TargetChoice(
    val id: String,
    val label: String,
    val removalOnly: RemovalReason? = null
)

/** A null lookup means unavailable. An installed app can have a blank label. */
internal fun openingChoices(
    usedToday: Set<String>,
    saved: Set<String>,
    draft: Set<String>,
    excluded: Set<String>,
    installedLabel: (String) -> String?
): List<TargetChoice> {
    val retained = saved + draft
    return (retained + (usedToday - excluded)).mapNotNull { id ->
        val label = installedLabel(id)
        val reason = when {
            id in excluded -> RemovalReason.Excluded
            label == null -> RemovalReason.Unavailable
            else -> null
        }
        if (reason != null && id !in retained) null
        else TargetChoice(id, label?.takeIf { it.isNotBlank() } ?: id, reason)
    }
}

internal fun validateSelection(
    draft: Set<String>,
    choices: List<TargetChoice>?,
    budget: Boolean
): Boolean {
    if (choices == null || draft.isEmpty() || (budget && draft.size != 1)) return false
    val eligible = choices.filter { it.removalOnly == null }.mapTo(mutableSetOf()) { it.id }
    return eligible.containsAll(draft)
}

internal data class SelectionRequest(
    val generation: Long,
    val original: Set<String>,
    val draft: Set<String>,
    val budget: Boolean
) {
    fun canCommit(
        latest: Long,
        choices: List<TargetChoice>?,
        sameWidget: Boolean,
        stored: Set<String>,
        stillEligible: Boolean
    ): Boolean = latest == generation && sameWidget && stored == original && stillEligible &&
        validateSelection(draft, choices, budget)
}
