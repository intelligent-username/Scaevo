package com.scaevo.widget

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

fun widgetSnapshotCurrent(zone: ZoneId, date: LocalDate, currentZone: ZoneId, now: Instant): Boolean =
    zone == currentZone && now.atZone(currentZone).toLocalDate() == date

const val WIDGET_STALE_AFTER_MS = 30 * 60 * 1000L

fun widgetIsStale(sourceMs: Long, nowMs: Long): Boolean =
    nowMs >= sourceMs && nowMs - sourceMs >= WIDGET_STALE_AFTER_MS
