package com.scaevo.ui.components

fun main() {
    val day = LongArray(24)
    day[0] = 3_600_000
    day[1] = 600_000
    day[7] = 30_000
    day[9] = 900_000
    day[10] = 1_200_000
    day[11] = 600_000
    day[12] = 30_000
    check(hourWindow(day, 23) == 9..11)
    check(hourWindow(day, 10, true) == 0..10)
    day[10] = 0
    check(hourWindow(day, 23) == 9..11)
    check(hourWindow(LongArray(24).also { it[8] = 600_000 }, 23) == 8..8)
    val oneLater = LongArray(24).also { it[1] = 3_600_000; it[9] = 300_000 }
    check(hourWindow(oneLater, 23) == 9..9)
    val noisy = LongArray(24).also { it[7] = 30_000; it[9] = 300_000; it[12] = 20_000 }
    check(hourWindow(noisy, 23) == 9..9)
    val allNoise = LongArray(24).also { it[7] = 30_000; it[9] = 20_000 }
    check(hourWindow(allNoise, 23) == 7..9)
    val twoAm = LongArray(24).also { it[1] = 600_000; it[2] = 600_000; it[9] = 600_000 }
    check(hourWindow(twoAm, 23) == 1..9)
    check(hourWindow(oneLater, 8) == 1..1)
    val late = LongArray(24).also { it[0] = 600_000; it[1] = 600_000; it[2] = 600_000 }
    check(hourWindow(late, 23) == 0..2)
    check(hourWindow(LongArray(24), 12) == 0..12)
    check(hourWindow(longArrayOf(), 23).isEmpty())
}
