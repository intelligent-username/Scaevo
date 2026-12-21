package com.scaevo.blocking

import android.content.Context
import android.util.Log
import com.scaevo.data.usage.UsageStatsHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import android.app.AppOpsManager
import java.util.concurrent.atomic.AtomicLong
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

data class BudgetOutcome(val target: String, val label: String, val limitMinutes: Int, val consumedMs: Long)

internal data class EvidenceObservation(
    val settings: RuleSettings, val wall: Long, val elapsed: Long, val zone: ZoneId,
    val accessEpoch: Long = -1L
)

internal class BudgetEvidence(context: Context, private val usage: UsageStatsHelper) {
    private val prefs = context.getSharedPreferences("scaevo_budget_evidence", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val events = Channel<EvidenceObservation>(Channel.UNLIMITED)
    private var previous: EvidenceObservation? = null
    private var eligibleFrom: LocalDate? = null
    private val accessEpoch = AtomicLong()
    private val accessListener = AppOpsManager.OnOpChangedListener { _, _ -> accessEpoch.incrementAndGet() }
    private val monitoring = runCatching {
        context.getSystemService(AppOpsManager::class.java)!!.startWatchingMode(
            AppOpsManager.OPSTR_GET_USAGE_STATS, context.packageName, accessListener
        )
    }.isSuccess

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (event in events) {
                try {
                    observe(event)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    previous = null
                    eligibleFrom = null
                    Log.w("BudgetEvidence", "Could not record budget evidence", error)
                }
            }
        }
    }

    fun submit(event: EvidenceObservation) {
        val epoch = accessEpoch.get()
        val allowed = monitoring && runCatching { usage.hasUsagePermission() }.getOrDefault(false)
        if (events.trySend(event.copy(accessEpoch = if (allowed) epoch else -1)).isFailure)
            Log.w("BudgetEvidence", "Evidence queue unavailable")
    }

    private fun date(event: EvidenceObservation): LocalDate =
        Instant.ofEpochMilli(event.wall).atZone(event.zone).toLocalDate()

    private suspend fun observe(event: EvidenceObservation) {
        val old = previous
        val today = date(event)
        val oldDate = old?.let(::date)
        val stable = old != null && old.zone == event.zone &&
            old.accessEpoch == event.accessEpoch && event.accessEpoch == accessEpoch.get() &&
            old.settings.revision == event.settings.revision && event.elapsed >= old.elapsed &&
            abs((event.wall - old.wall) - (event.elapsed - old.elapsed)) <= 5_000L &&
            (today == oldDate || today == oldDate?.plusDays(1))
        if (!stable) eligibleFrom = today.plusDays(1)
        if (stable && oldDate != today &&
            eligibleFrom?.let { !oldDate.isBefore(it) } == true) {
            close(oldDate, old!!)
        }
        if (old == null || !stable || oldDate != today) {
            val checkpoint = JSONObject().put("date", today.toString()).put("zone", event.zone.id)
                .put("revision", event.settings.revision)
            lock.withLock {
                check(prefs.edit().putString("_checkpoint", checkpoint.toString()).commit())
            }
        }
        previous = event
    }

    private suspend fun close(day: LocalDate, observed: EvidenceObservation) {
        val start = day.atStartOfDay(observed.zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(observed.zone).toInstant().toEpochMilli()
        if (observed.settings.ledger.pending.values.any { it.dueMs in start until end }) return
        val snapshot = usage.snapshot(start, end, zone = observed.zone)?.takeIf { it.hasEvents } ?: return
        val policy = observed.settings.policy(day)
        val measured = snapshot.byPackage.mapValues { it.value.sum() }
        if (observed.accessEpoch != accessEpoch.get()) return
        val outcomes = policy.limits.filter { (id, limit) -> limit > 0 && id !in policy.excluded }.map { (target, limit) ->
            BudgetOutcome(target, observed.settings.names[target] ?: usage.getAppLabel(target),
                limit, policy.consumed(target, measured))
        }
        lock.withLock {
            if (prefs.contains(day.toString())) return@withLock
            val array = JSONArray()
            outcomes.forEach { outcome ->
                array.put(JSONObject().put("target", outcome.target).put("label", outcome.label)
                    .put("limit", outcome.limitMinutes).put("consumed", outcome.consumedMs))
            }
            check(prefs.edit().putString(day.toString(), array.toString()).commit())
        }
    }

    suspend fun history(from: LocalDate, through: LocalDate): Map<LocalDate, List<BudgetOutcome>> =
        withContext(Dispatchers.IO) {
            require(!through.isBefore(from))
            lock.withLock {
                val result = mutableMapOf<LocalDate, List<BudgetOutcome>>()
                for (epoch in from.toEpochDay()..through.toEpochDay()) {
                    val date = LocalDate.ofEpochDay(epoch)
                    val value = prefs.getString(date.toString(), null) ?: continue
                    val array = JSONArray(value)
                    result[date] = (0 until array.length()).map { index ->
                        val item = array.getJSONObject(index)
                        BudgetOutcome(item.getString("target"), item.getString("label"),
                            item.getInt("limit"), item.getLong("consumed"))
                    }
                }
                result
            }
        }
}
