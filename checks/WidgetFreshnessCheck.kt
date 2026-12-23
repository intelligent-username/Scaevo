package com.scaevo.widget

import java.time.Instant
import java.time.ZoneId

fun main() {
    val zone = ZoneId.of("America/New_York")
    val start = Instant.parse("2024-03-10T06:30:00Z")
    val date = start.atZone(zone).toLocalDate()
    check(widgetSnapshotCurrent(zone, date, zone, start.plusSeconds(3600)))
    check(!widgetSnapshotCurrent(zone, date, ZoneId.of("America/Toronto"), start))
    check(!widgetSnapshotCurrent(zone, date, zone, Instant.parse("2024-03-11T04:00:00Z")))
    check(widgetSnapshotCurrent(zone, date, zone, start))
}
