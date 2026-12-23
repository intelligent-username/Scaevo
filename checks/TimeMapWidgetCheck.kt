import com.scaevo.widget.timeMapHours

fun main() {
    val empty = timeMapHours(emptyList(), 12)
    check(empty.size == 24)
    check(empty.all { it.intensity == 0f })
    check(empty[12].current && !empty[12].future)
    check(empty[13].future && !empty[13].current)
    val first = LongArray(24).also { it[1] = 10; it[2] = 20 }
    val second = LongArray(24).also { it[1] = 10 }
    val hours = timeMapHours(listOf(first, second), 2)
    check(hours[1].durationMs == 20L && hours[1].intensity == 1f)
    check(hours[2].intensity == 1f && hours[2].current)
    check(hours[0].intensity == 0f && !hours[0].future)
}
