import com.scaevo.blocking.PendingEdit
import com.scaevo.blocking.RuleLedger
import com.scaevo.blocking.WindowRule
import com.scaevo.blocking.encode
import com.scaevo.ui.blocklist.*
import java.time.ZonedDateTime

private fun time(value: String) = ZonedDateTime.parse(value)
private fun millis(value: String) = time(value).toInstant().toEpochMilli()

fun main() {
    val now = time("2024-03-04T12:00:00-05:00[America/New_York]")
    val due = now.toInstant().toEpochMilli()
    val ledger = RuleLedger(mapOf("limit:a" to "30", "limit:b" to "60", "limit:c" to "20"),
        mapOf("limit:a" to PendingEdit("60", due), "limit:b" to PendingEdit("30", due),
            "limit:c" to PendingEdit(null, due), "limit:d" to PendingEdit("15", due)))
    val pending = upcomingChanges(ledger, now)
    check(pending.map { it.id } == listOf("pending:limit:a", "pending:limit:b", "pending:limit:c", "pending:limit:d"))
    check(pending.map { it.before to it.after } == listOf("30" to "60", "60" to "30", "20" to null, null to "15"))
    check(ledger.cancel("limit:a").pending == ledger.pending - "limit:a")
    check(ledger.cancel("limit:a").active == ledger.active)
    check(upcomingChanges(RuleLedger(), now).isEmpty())
    val monday = WindowRule("a", setOf(1), 13 * 60, 14 * 60)
    val daily = WindowRule("a", (1..7).toSet(), 0, 60)
    val schedules = RuleLedger(mapOf("window:a" to monday.encode(), "window:b" to monday.encode(),
        "window:daily" to daily.encode()))
    val entries = upcomingChanges(schedules, now)
    check(entries.size == 2 && entries.map { it.id }.distinct().size == 2)
    check(entries.first().eventMs == millis("2024-03-04T13:00:00-05:00[America/New_York]"))
    val nextWeek = upcomingChanges(schedules, now.withHour(15)).first()
    check(nextWeek.eventMs == millis("2024-03-11T13:00:00-04:00[America/New_York]"))
    val changedWindow = WindowRule("b", setOf(2), 600, 720)
    val windowEdit = RuleLedger(mapOf("window:x" to monday.encode()),
        mapOf("window:x" to PendingEdit(changedWindow.encode(), due)))
    val edit = upcomingChanges(windowEdit, now).first()
    check(edit.before == monday.encode() && edit.after == changedWindow.encode())
    val active = upcomingChanges(schedules, now.plusMinutes(90))
    check(active.first().interval?.active == true && active.first().eventMs == millis("2024-03-04T14:00:00-05:00[America/New_York]"))
    val overnight = WindowRule("a", setOf(1), 23 * 60, 60)
    val equal = WindowRule("a", setOf(1), 23 * 60, 23 * 60)
    val night = now.withHour(23).withMinute(30)
    check(upcomingChanges(RuleLedger(mapOf("window:x" to overnight.encode())), night).single().interval!!.active)
    check(upcomingChanges(RuleLedger(mapOf("window:x" to equal.encode())), night).single().interval!!.endMs ==
        night.toLocalDate().plusDays(1).atTime(23, 0).atZone(night.zone).toInstant().toEpochMilli())
    val dst = WindowRule("a", setOf(7), 90, 210)
    val spring = time("2024-03-10T01:00:00-05:00[America/New_York]")
    val occurrence = upcomingChanges(RuleLedger(mapOf("window:x" to dst.encode())), spring).single().interval!!
    check(occurrence.endMs - occurrence.startMs == 60 * 60_000L)
    val autumn = time("2024-11-03T00:00:00-04:00[America/New_York]")
    val fall = upcomingChanges(RuleLedger(mapOf("window:x" to dst.encode())), autumn).single().interval!!
    check(fall.endMs - fall.startMs == 3 * 60 * 60_000L)
    val boundary = now.plusDays(7).toInstant().toEpochMilli()
    check(upcomingChanges(RuleLedger(pending = mapOf("limit:a" to PendingEdit(null, boundary))), now).isEmpty())
    check(upcomingChanges(RuleLedger(pending = mapOf("limit:a" to PendingEdit(null, boundary - 1))), now).size == 1)
    check(upcomingChanges(RuleLedger(pending = mapOf("limit:a" to PendingEdit(null, due - 1))), now).isEmpty())
    val many = (0..21).map { UpcomingChange("$it", due + it * 86_400_000L, UpcomingKind.PENDING, "a", null, null) }
    check(visibleUpcomingCount(many.take(21), now) == 21)
    check(visibleUpcomingCount(many, now) == 21)
    check(visibleUpcomingCount(many.map { it.copy(eventMs = due) }, now) == 22)
}
