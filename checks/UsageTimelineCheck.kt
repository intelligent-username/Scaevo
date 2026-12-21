package com.scaevo.data.usage

import java.time.ZoneOffset

fun main() {
    fun checkDay(expected: Long, block: UsageTimeline.() -> Unit): UsageSnapshot {
        val result = UsageTimeline(0, 3_610_000, ZoneOffset.UTC).apply(block).finish()
        check(result.hourly().sum() == expected) { result.hourly().contentToString() }
        check(result.byPackage.values.sumOf { it.sum() } == expected)
        return result
    }
    val navigation = checkDay(20_000) {
        resume(0, "app", "A")
        pause(10_000, "app", "A")
        resume(10_000, "app", "B")
        pause(11_000, "app", "A")
        pause(20_000, "app", "B")
    }
    check(navigation.openings["app"] == 1)
    val overnight = checkDay(3_610_000) { resume(-500, "app", "A") }
    check(overnight.openings.isEmpty())
    check(overnight.hourly()[0] == 3_600_000L && overnight.hourly()[1] == 10_000L)
    checkDay(0) { resume(0, "app", "A"); resume(0, null, null) }
    checkDay(0) { resume(-500, "app", "A"); resume(-20, null, null) }
    checkDay(0) { resume(-500, "app", "A"); reboot(50_000, true) }
    val lock = checkDay(15_000) {
        resume(0, "app", "A")
        screen(5_000, false)
        keyguard(5_000, true)
        screen(20_000, true)
        resume(21_000, "app", "A")
        keyguard(30_000, false)
        screen(40_000, false)
    }
    check(lock.unlocks == 1)
    val split = checkDay(30_000) {
        resume(0, "first", "A")
        resume(12_000, "second", "B")
        pause(15_000, "first", "A")
        pause(30_000, "second", "B")
    }
    check(split.byPackage.getValue("second").sum() == 18_000L)
    println("PASS: 7 timeline scenarios; hourly totals equal package totals")
}
