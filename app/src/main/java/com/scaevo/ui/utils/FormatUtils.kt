package com.scaevo.ui.utils

fun formatDuration(ms: Long): String {
    if (ms in 1L..59_999L) return "<1m"
    val totalMinutes = ms / 60_000
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
}
