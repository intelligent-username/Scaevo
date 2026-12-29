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
    check(ColorRules.decode(setOf("target:Red:101:bad")) == ColorRules())
    check(rules.first.filter == ColorFilter(Tint.White) && Tint.White.rgb == 0xFFFFFF)
    check(ColorFilter(Tint.White, 100).argb == 0xFFFFFFFF.toInt())
    for (opacity in listOf(9, 101)) {
        check(runCatching { ColorFilter(Tint.Gray, opacity) }.exceptionOrNull() is IllegalArgumentException)
    }
    for (opacity in 5..9) {
        val saved = ColorRules.decode(setOf("base:Soft:$opacity", "first:true:12:#123456:$opacity"))
        check(saved.base == ColorFilter(0x909090, 10))
        check(saved.first == ColorStage(12, ColorFilter(0x123456, 10)))
    }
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
    for (rgb in listOf(0, 1, 0x123456, 0xFFFFFF)) {
        for (opacity in 10..100) {
            val tint = ColorFilter(rgb, opacity)
            val saved = scoped.copy(base = tint, second = scoped.second.copy(filter = tint))
            val restored = ColorRules.decode(saved.encode())
            check(restored == saved)
            check(tint.argb and 0xFFFFFF == rgb && tint.argb ushr 24 == opacity * 255 / 100)
            check(restored.copy(enabled = false).resolve(app, category, minute) == null)
            check(restored.resolve(app, category, minute) == tint)
        }
    }
    val emptyScope = scoped.copy(second = scoped.second.copy(targets = emptySet()))
    check(ColorRules.decode(emptyScope.encode()) == emptyScope)
    check(emptyScope.resolve(app, category, minute) == rules.first.filter)
    check(scoped.resolve("other:id", null, minute) == green)
    check(scoped.resolve("other:id", null, 5 * minute) == green)
    check(scoped.resolve("other:id", null, 5 * minute + 1) == null)
    check(scoped.resolve(app, category, 0) == null)
    check(!rules.copy(first = rules.first.copy(minutes = 1441)).valid)
    check(!rules.copy(second = rules.second.copy(minutes = 0)).valid)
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
