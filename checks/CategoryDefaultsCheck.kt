package com.scaevo.blocking

fun main() {
    check(suggestedCategory("com.wealthsimple.trade") == "Finance")
    check(suggestedCategory("com.cibc.android.mobi") == "Finance")
    check(suggestedCategory("com.paypal.android.p2pmobile") == "Finance")
    check(suggestedCategory("com.transferwise.android") == "Finance")
    check(suggestedCategory("example.bank.app") == null)
    check(displayName("  finance  ") == "Finance")
    check(displayName("NASA tools") == "NASA tools")
    check(displayName("iOS") == "IOS")
    check(displayName("   ") == "")
}
