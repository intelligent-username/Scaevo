package com.scaevo.blocking

internal val starterCategories = listOf("Productivity", "Social", "Entertainment", "Games", "Finance")

internal fun starterRules(self: String): Map<String, String> =
    starterCategories.associateBy { "name:@auto$it" } + ("category:$self" to "@autoProductivity")

// Stable keys, not enum ordinals or resource IDs, also travel in JSON backups.
internal val categorySymbols = listOf(
    "Work", "People", "Play", "Games", "Wallet", "Music", "Reading", "Photos",
    "Travel", "Learning", "Health", "Shopping", "Tools", "Star", "Folder"
)

internal fun defaultSymbol(id: String, name: String): String {
    val label = if (id.startsWith("@auto")) id.removePrefix("@auto").trimEnd { it.isDigit() } else name
    return when (label.lowercase()) {
        "productivity", "work" -> "Work"
        "social" -> "People"
        "video", "entertainment" -> "Play"
        "games" -> "Games"
        "finance" -> "Wallet"
        "music", "audio" -> "Music"
        "news", "reading", "web" -> "Reading"
        "photos" -> "Photos"
        "maps", "travel" -> "Travel"
        else -> "Folder"
    }
}

private val financePackages = setOf(
    "com.wealthsimple.trade", "com.cibc.android.mobi", "com.rbc.mobile.android",
    "com.td", "com.bmo.mobile", "com.scotiabank.banking", "com.tangerine.clients.banking.app",
    "com.nbc.mobile", "com.desjardins.mobile", "com.koho", "com.eqbank.mobile",
    "com.paypal.android.p2pmobile", "com.transferwise.android", "com.revolut.revolut",
    "com.squareup.cash", "com.google.android.apps.walletnfcrel", "com.samsung.android.spay",
    "com.coinbase.android", "com.robinhood.android", "com.fidelity.android",
    "com.chase.sig.android", "com.infonow.bofa", "com.wf.wellsfargomobile",
    "com.barclays.android.barclaysmobilebanking", "com.monzo.android",
    "com.youneedabudget.evergreen.app", "com.mint", "com.pocketguard.android"
)

fun suggestedCategory(pkg: String): String? = if (pkg in financePackages) "Finance" else null

fun displayName(raw: String): String {
    val value = raw.trim()
    return value.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
}
