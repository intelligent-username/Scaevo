package com.scaevo.blocking

import java.time.ZonedDateTime

fun main() {
    val minute = 60_000L
    val app = "example.social"
    val category = "@social"
    val red = ColorFilter(Tint.Red, 17)
    val blue = ColorFilter(Tint.Blue)
    val off = ColorRules(always = setOf(app, category), base = red)
    check(off.thresholds.isEmpty() && off.resolve(app, category, minute) == null)
    val rules = off.copy(enabled = true)
    check(ColorRules.decode(rules.encode()) == rules)
    check(ColorRules.decode(setOf("target:Red:100:bad")) == ColorRules())
    check(rules.thresholds == listOf(15, 5))
    check(rules.resolve(app, category, null) == red)
    check(rules.resolve("other", category, null) == red)
    val legacy = ColorRules.decode(setOf("target:Red:17:$app", "target:Blue:18:$category", "target:Red:17:third"))
    check(legacy.always == setOf(app, category, "third") && legacy.base == red)
    val green = ColorFilter(0x008844, 50)
    check(green.hex == "008844" && green.argb == 0x7F008844)
    val scoped = rules.copy(first = rules.first.copy(targets = setOf(category)),
        second = ColorStage(5, green, targets = setOf(app, "other:id")))
    check(ColorRules.decode(scoped.encode()) == scoped)
    check(scoped.resolve(app, category, minute) == green)
    check(scoped.resolve("other", category, minute) == rules.first.filter)
    check(scoped.resolve("other", null, minute) == null)
    check(scoped.resolve(app, null, 8 * minute) == red)
    check(rules.resolve("other", null, null) == null)
    check(rules.resolve(app, category, 15 * minute + 1) == red)
    check(rules.resolve(app, category, 15 * minute) == rules.first.filter)
    check(rules.resolve(app, category, 5 * minute + 1) == rules.first.filter)
    check(rules.resolve(app, category, 5 * minute) == rules.second.filter)
    check(rules.resolve(app, category, 0) == null)
    val custom = rules.copy(second = ColorStage(1, blue))
    check(custom.resolve(app, null, minute) == blue)
    check(custom.resolve(app, null, minute + 1) == rules.first.filter)
    check(!rules.copy(second = rules.second.copy(minutes = 15)).valid)
    val onlyFirst = rules.copy(second = rules.second.copy(enabled = false))
    check(onlyFirst.resolve(app, null, minute) == rules.first.filter)
    check(ColorRules.decode(onlyFirst.encode()) == onlyFirst)
    val policy = BudgetPolicy(categories = mapOf(app to category, "other" to category),
        limits = mapOf(app to 30, category to 60))
    val decision = policy.evaluate(app, ZonedDateTime.now(), mapOf(app to 10 * minute, "other" to 47 * minute))
    check(decision.remainingMs == 3 * minute && rules.resolve(app, category, decision.remainingMs) == rules.second.filter)
}
