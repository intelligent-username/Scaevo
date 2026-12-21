package com.scaevo.blocking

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
