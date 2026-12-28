package com.scaevo.data.usage

import java.time.ZoneOffset
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlin.system.measureNanoTime

private fun UsageSnapshot.hourly() = LongArray(24) { hour -> byPackage.values.sumOf { it[hour] } }

private fun dst(date: String, name: String, hour: Int, minutes: Int) {
    val zone = ZoneId.of(name)
    val day = LocalDate.parse(date)
    val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
    val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val result = UsageTimeline(start, end, zone).apply { resume(start, "app", "A") }.finish()
    check(result.hourly().sum() == end - start)
    check(result.hourly()[hour] == minutes * 60_000L)
}

private fun compareWithReference() {
    val random = Random(42)
    repeat(500) {
        val spans = List(30) {
            val left = random.nextLong(-30, 300)
            CoveredTime(if (random.nextBoolean()) "a" else "b", left, left + random.nextLong(1, 60))
        }
        val timeline = UsageTimeline(0, 300, ZoneOffset.UTC, Coverage(spans))
        val expected = mutableMapOf("a" to 0L, "b" to 0L)
        var pkg = "a"
        timeline.resume(0, pkg, "A")
        for (time in 0L until 300L) {
            if (random.nextInt(5) == 0) {
                pkg = if (random.nextBoolean()) "a" else "b"
                timeline.resume(time, pkg, "A")
            }
            if (spans.none { it.pkg == pkg && time >= it.start && time < it.end }) {
                expected[pkg] = expected.getValue(pkg) + 1
            }
        }
        val actual = timeline.finish()
        expected.forEach { (id, count) -> check((actual.byPackage[id]?.sum() ?: 0L) == count) }
    }
}

private fun stress() {
    val index = Coverage(List(10_000) { CoveredTime("a", it * 100L, it * 100L + 5L) })
    val timings = List(8) {
        measureNanoTime {
            val timeline = UsageTimeline(0, 1_000_000, ZoneOffset.UTC, index)
            repeat(100_000) { timeline.resume(it * 10L, if (it % 2 == 0) "a" else "b", null) }
            val result = timeline.finish()
            check(result.byPackage.getValue("a").sum() == 450_000L)
            check(result.byPackage.getValue("b").sum() == 500_000L)
        }
    }.drop(3).sorted()
    println("100k foreground events, 10k indexed covers: median ${timings[2] / 1_000_000.0} ms (5 JVM runs)")
}

fun main() {
    dst("2026-03-08", "America/New_York", 2, 0)
    dst("2026-11-01", "America/New_York", 1, 120)
    dst("2026-04-05", "Australia/Lord_Howe", 1, 90)
    dst("2026-10-04", "Australia/Lord_Howe", 2, 30)
    val active = Coverage(emptyList()).during(CoveredTime("a", 200, 200))
    check(active.overlap("a", 100, 600) == 400L && active.overlap("b", 100, 600) == 0L)
    val closed = active.finish(350)
    check(closed.overlap("a", 100, 600) == 150L)
    check(closed.since(350).records().isEmpty())
    check(Coverage(closed.records().mapNotNull(CoveredTime::decode)).overlap("a", 250, 600) == 100L)
    compareWithReference()
    stress()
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
        keyguard(30_100, false)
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
    val spans = listOf(CoveredTime("app", -500, 1_000), CoveredTime("app", 2_000, 6_000),
        CoveredTime("app", 4_000, 7_000), CoveredTime("app", 3_599_000, 3_602_000))
    val coverage = Coverage(spans.reversed().map { checkNotNull(CoveredTime.decode(it.encode())) })
    val blocked = UsageTimeline(0, 3_610_000, ZoneOffset.UTC, coverage).apply {
        resume(-2000, "app", "A")
        resume(3_000, "other", "B")
        resume(5_000, "app", "A")
    }.finish()
    check(blocked.byPackage.getValue("other").sum() == 2_000L)
    check(blocked.byPackage.getValue("app")[0] == 3_593_000L)
    check(blocked.byPackage.getValue("app")[1] == 8_000L)
    check(blocked.hourly().sum() == 3_603_000L)
    val fullyCovered = UsageTimeline(2_000, 7_000, ZoneOffset.UTC, coverage).apply {
        resume(2_000, "app", "A")
    }.finish()
    check(fullyCovered.hasEvents && fullyCovered.hourly().sum() == 0L)
    check(coverage.overlap("app", 7_000, 10_000) == 0L)
    println("PASS: foreground timeline, clipped block intervals and hourly totals")
}
