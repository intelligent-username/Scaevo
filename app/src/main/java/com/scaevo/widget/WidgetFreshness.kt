package com.scaevo.widget

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

fun widgetSnapshotCurrent(zone: ZoneId, date: LocalDate, currentZone: ZoneId, now: Instant): Boolean =
    zone == currentZone && now.atZone(currentZone).toLocalDate() == date
