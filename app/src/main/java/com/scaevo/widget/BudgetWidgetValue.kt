package com.scaevo.widget

import com.scaevo.blocking.BudgetPolicy

data class BudgetWidgetValue(val usedMs: Long, val limitMs: Long) {
    val differenceMs: Long get() = limitMs - usedMs
    val progress: Int get() = if (limitMs <= 0) 0
        else (usedMs.toDouble() / limitMs * 1000).toInt().coerceIn(0, 1000)
}

fun budgetWidgetValue(policy: BudgetPolicy, target: String, usage: Map<String, Long>): BudgetWidgetValue? =
    policy.limits[target]?.let { BudgetWidgetValue(policy.consumed(target, usage), it * 60_000L) }
