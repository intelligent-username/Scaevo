package com.scaevo.widget

import com.scaevo.blocking.BudgetPolicy

fun main() {
    val policy = BudgetPolicy(categories = mapOf("app" to "@group", "excluded" to "@group"),
        excluded = setOf("excluded"), limits = mapOf("@group" to 10, "blocked" to 0),
        spentFloors = mapOf("@group" to 300_000L))
    val value = checkNotNull(budgetWidgetValue(policy, "@group",
        mapOf("app" to 420_000L, "excluded" to 900_000L)))
    check(value.usedMs == 720_000L)
    check(value.differenceMs == -120_000L && value.progress == 1000)
    check(budgetWidgetValue(policy, "missing", emptyMap()) == null)
    check(checkNotNull(budgetWidgetValue(policy, "blocked", emptyMap())).progress == 0)
}
