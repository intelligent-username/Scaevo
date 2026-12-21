package com.scaevo.blocking

fun main() {
    val rules = starterRules("com.scaevo")
    check(rules["category:com.scaevo"] == "@autoProductivity")
    val names = rules.filterKeys { it.startsWith("name:") }
    check(names.values.toSet() == setOf("Productivity", "Social", "Entertainment", "Games", "Finance"))
    val icons = names.map { (key, value) -> defaultSymbol(key.substringAfter(':'), value) }
    check(icons.distinct().size == names.size && icons.all { it in categorySymbols && it != "Folder" })
    check(defaultSymbol("@autoProductivity2", "Renamed") == "Work")
    check(defaultSymbol("@autoMaps", "Maps") == "Travel")
    check(defaultSymbol("@autoVideo", "Video") == "Play")
    check(defaultSymbol("@manual", "Finance") == "Wallet")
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
