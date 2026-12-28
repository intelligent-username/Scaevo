package com.scaevo.blocking

import java.time.ZoneId
import java.time.ZonedDateTime

private val start = ZonedDateTime.parse("2026-12-27T12:00:00Z")
private fun at(ms: Long) = start.plusNanos(ms * 1_000_000L)

private fun BlockingUsage.read(ms: Long, pkg: String = "a", epoch: Long = 1L) =
    checkNotNull(begin(at(ms), ms, pkg, epoch))

private fun BlockingUsage.view(ms: Long, pkg: String = "a", epoch: Long = 1L) =
    evidence(at(ms), ms, pkg, epoch) { (it["a"] ?: 0L) + (it["b"] ?: 0L) >= 60_000L }

private fun projection() {
    val cache = BlockingUsage()
    val first = cache.read(0)
    repeat(100) {
        check(cache.view(10).refreshInMs == null)
        check(cache.begin(at(10), 10, "a", 1) == null)
    }
    check(cache.finish(first, at(300), 300, mapOf("a" to 58_000L, "b" to 1_000L), true))
    val covered = cache.evidence(at(5_000), 5_000, "a", 1, { pkg, from, to ->
        check(pkg == "a" && from == first.endMs && to - from == 5_000L)
        4_500L
    }) { it.values.sum() >= 60_000L }
    check(covered.totals?.get("a") == 58_500L && covered.refreshInMs == 9_000L)
    val paused = cache.evidence(at(6_000), 6_000, "a", 1, { _, from, to -> to - from }) { false }
    check(paused.totals?.get("a") == 58_000L)
    repeat(100) {
        val result = cache.view(999)
        check(result.totals == mapOf("a" to 58_999L, "b" to 1_000L))
        check(result.refreshInMs == 13_001L)
    }
    check(cache.view(1_000) == BlockingUsage.Evidence(refreshInMs = 0L))
    val confirmation = cache.read(1_000)
    check(cache.finish(confirmation, at(1_100), 1_100, mapOf("a" to 59_950L), true))
    check(cache.view(1_100).totals == null)
    val current = cache.read(1_100)
    check(cache.finish(current, at(1_200), 1_200, mapOf("a" to 60_100L), true))
    check(cache.view(1_200).totals?.get("a") == 60_200L)
    check(cache.view(1_200, "b", 2) == BlockingUsage.Evidence(mapOf("a" to 60_100L), refreshInMs = 0L))
    check(cache.view(16_100).totals == null)
}

private fun transitions() {
    val cache = BlockingUsage()
    val previous = cache.read(0, "b", 0)
    check(cache.finish(previous, at(20), 20, emptyMap(), true))
    check(cache.view(20).totals == null)
    val a = cache.read(20)
    check(cache.view(30, "b", 2).totals == null)
    check(cache.finish(a, at(40), 40, mapOf("a" to 20L), true))
    check(cache.view(40, "b", 2).refreshInMs == 0L)
    check(cache.view(40, "a", 3).totals == null)
    val b = cache.read(40, "b", 2)
    check(!cache.finish(a, at(50), 50, null, false))
    check(cache.finish(b, at(60), 60, mapOf("a" to 30L), true))
    check(!cache.finish(previous, at(70), 70, emptyMap(), true))
    check(cache.view(70, "b", 2).totals == mapOf("a" to 30L, "b" to 30L))
    check(cache.view(70, "b", 3).totals == null)
    val late = cache.read(80)
    check(cache.finish(late, at(15_080), 15_080, emptyMap(), true))
    check(cache.view(15_080) == BlockingUsage.Evidence(refreshInMs = 0L))
}

private fun unavailable() {
    val cache = BlockingUsage()
    var ms = 0L
    for (delay in listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 15_000L)) {
        val totals = if (ms == 0L) emptyMap<String, Long>() else null
        check(cache.finish(cache.read(ms), at(ms), ms, totals, false))
        check(cache.view(ms) == BlockingUsage.Evidence(unavailable = true, refreshInMs = delay))
        ms += delay
        check(cache.begin(at(ms - 1), ms - 1, "a", 1) == null)
    }
    val denied = cache.read(ms)
    cache.invalidate()
    check(!cache.finish(denied, at(ms), ms, null, false))
    check(cache.view(ms) == BlockingUsage.Evidence(refreshInMs = 0L))
    val restored = cache.read(ms)
    check(cache.finish(restored, at(ms), ms, emptyMap(), true))
    check(cache.view(ms).totals == emptyMap<String, Long>())
    cache.invalidate()
    check(cache.view(ms).totals == null)
}

private fun clocks() {
    val cache = BlockingUsage()
    val midnight = start.plusHours(12)
    val before = midnight.minusNanos(1_000_000L)
    val request = checkNotNull(cache.begin(before, 0, "a", 1))
    check(!cache.finish(request, midnight, 1, emptyMap(), true))
    val zone = start.withZoneSameInstant(ZoneId.of("Europe/Paris"))
    check(!cache.finish(cache.read(10), zone, 10, emptyMap(), true))
    check(!cache.finish(cache.read(20), at(10_000), 30, emptyMap(), true))
    check(cache.finish(cache.read(40), at(50), 50, emptyMap(), true))
    check(cache.evidence(midnight, 60, "a", 1) { false }.totals == null)
    check(cache.evidence(zone, 60, "a", 1) { false }.totals == null)
    check(cache.view(39).totals == null)
}

private fun prefetch() {
    val cache = BlockingUsage()
    check(cache.finish(cache.read(0), at(1), 1, mapOf("a" to 5L), true))
    check(cache.view(13_999).refreshInMs == 1L)
    check(cache.view(14_000).refreshInMs == 0L)
    val next = cache.read(14_000)
    repeat(1000) { check(cache.begin(at(14_500), 14_500, "a", 1) == null) }
    check(cache.view(14_500).totals?.get("a") == 14_505L)
    check(cache.view(14_500).refreshInMs == 500L)
    check(cache.view(15_000).totals == null)
    check(cache.finish(next, at(15_001), 15_001, mapOf("a" to 14_005L), true))
    check(cache.view(15_001).totals?.get("a") == 15_006L)
}

fun main() {
    prefetch()
    projection()
    transitions()
    unavailable()
    clocks()
}
