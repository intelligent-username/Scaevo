package com.scaevo.focus

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.AtomicFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BankStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "focus-bank.json"))
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val processBoot = Int.MIN_VALUE
    // This process cannot survive a reboot. Never treat an unknown boot as durable.
    private val bootId = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1).takeIf { it >= 0 } ?: processBoot
    private val initialClock = clock()
    private val initialState = BankState(BankMode.Focus, false, 0, 0, initialClock, 0, false)
    private val mutable = MutableStateFlow(initialState)
    val state: StateFlow<BankState> = mutable.asStateFlow()
    private val mutableError = MutableStateFlow<Throwable?>(null)
    val error: StateFlow<Throwable?> = mutableError.asStateFlow()
    @Volatile private var ledger: BankLedger? = null
    private var used = false
    private var checkpointElapsed = 0L
    private val ready = scope.async { initialize() }

    private fun clock(): BankClock {
        return BankClock(SystemClock.elapsedRealtime(), System.currentTimeMillis(),
            bootId, ZoneId.systemDefault())
    }

    private suspend fun initialize() = mutex.withLock {
        try {
            val now = clock()
            val loaded = if (file.baseFile.exists()) {
                val raw = file.openRead().bufferedReader().use { it.readText() }
                used = JSONObject(raw).optBoolean("used", false)
                decode(raw)
            }
                else BankLedger(initialState.copy(anchor = now), date(now), emptyMap(), null)
            val settled = reduce(loaded, now, BankAction.Sync)
            save(settled)
            publish(settled)
        } catch (failure: Exception) {
            mutableError.value = failure
            throw failure
        }
    }

    fun projected(): BankState {
        val current = ledger ?: return initialState
        return current.state.project(clock())
    }

    suspend fun projectedWhenReady(): BankState {
        ready.await()
        return mutex.withLock { checkNotNull(ledger).state.project(clock()) }
    }

    suspend fun creditSnapshot(): BankCreditSnapshot = withContext(Dispatchers.IO) {
        ready.await()
        mutex.withLock {
            val settled = reduce(checkNotNull(ledger), clock(), BankAction.Sync)
            BankCreditSnapshot(settled.state, !bankWasUsed(settled, used))
        }
    }

    suspend fun mergeCreditIfUnchanged(
        importedMs: Long, rulesFresh: Boolean, expectedBalanceMs: Long
    ): CreditMergeResult = withContext(Dispatchers.IO) {
        ready.await()
        mutex.withLock {
            val settled = reduce(checkNotNull(ledger), clock(), BankAction.Sync)
            commitCreditMerge(settled, importedMs, rulesFresh, used, expectedBalanceMs,
                save = { save(it, markUsed = true) },
                publish = { used = true; publish(it) },
                reschedule = { BankAlerts.schedule(context, it) },
                refreshWidgets = { com.scaevo.worker.WidgetRefreshWorker.refresh(context) },
                onConsumerFailure = { failure ->
                    android.util.Log.w("FocusTimer", "Could not refresh credit consumers", failure)
                })
        }
    }

    suspend fun dispatch(action: BankAction, expectedRun: Long? = null): BankState =
        withContext(Dispatchers.IO) {
            ready.await()
            mutex.withLock {
                val original = checkNotNull(ledger)
                val now = clock()
                val settled = reduce(original, now, BankAction.Sync)
                if (expectedRun != null && expectedRun != settled.state.runId) {
                    commitIfNeeded(original, settled, now)
                    return@withLock settled.state
                }
                if (settled.state.completed && settled.claimedRun != settled.state.runId &&
                    action != BankAction.Sync && action != BankAction.Pause) {
                    commitIfNeeded(original, settled, now)
                    return@withLock settled.state
                }
                val updated = reduce(settled, now, action)
                commitIfNeeded(original, updated, now)
                updated.state
            }
        }

    suspend fun history(from: LocalDate, through: LocalDate): Map<LocalDate, BankDay> =
        withContext(Dispatchers.IO) {
            require(!through.isBefore(from))
            ready.await()
            mutex.withLock {
                val original = checkNotNull(ledger)
                val now = clock()
                val updated = reduce(original, now, BankAction.Sync)
                commitIfNeeded(original, updated, now)
                val result = mutableMapOf<LocalDate, BankDay>()
                var cursor = maxOf(from, updated.since)
                val end = minOf(through, date(now))
                while (!cursor.isAfter(end)) {
                    result[cursor] = updated.days[cursor] ?: BankDay(0, 0)
                    cursor = cursor.plusDays(1)
                }
                result
            }
        }

    suspend fun claimCompletion(): Long? = withContext(Dispatchers.IO) {
        ready.await()
        mutex.withLock {
            val original = checkNotNull(ledger)
            val now = clock()
            val settled = reduce(original, now, BankAction.Sync)
            val run = settled.state.runId
            val claim = settled.state.completed && settled.claimedRun != run
            val updated = if (claim) settled.copy(claimedRun = run) else settled
            commitIfNeeded(original, updated, now)
            if (claim) run else null
        }
    }

    private fun commitIfNeeded(original: BankLedger, updated: BankLedger, now: BankClock) {
        val stateChanged = original.state.running != updated.state.running ||
            original.state.mode != updated.state.mode || original.state.runId != updated.state.runId ||
            original.state.completed != updated.state.completed ||
            (!original.state.running && !updated.state.running &&
                original.state.sessionMs != updated.state.sessionMs)
        val claimChanged = original.claimedRun != updated.claimedRun
        if (stateChanged || claimChanged || updated.state.running && now.elapsedMs - checkpointElapsed >= 30_000L) {
            commitBankUpdate(
                stateChanged,
                save = { save(updated) },
                publish = { publish(updated) },
                refresh = { com.scaevo.worker.WidgetRefreshWorker.refresh(context) },
                onFailure = { failure ->
                    android.util.Log.w("FocusTimer", "Could not refresh widgets after timer update", failure)
                }
            )
        }
    }

    private fun publish(value: BankLedger) {
        ledger = value
        used = bankWasUsed(value, used)
        checkpointElapsed = value.state.anchor.elapsedMs
        mutable.value = value.state
    }

    private fun save(value: BankLedger, markUsed: Boolean = false) {
        val stream = try { file.startWrite() } catch (failure: Exception) {
            mutableError.value = failure
            throw failure
        }
        try {
            stream.write(encode(value, markUsed).toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
            mutableError.value = null
        } catch (failure: Exception) {
            file.failWrite(stream)
            mutableError.value = failure
            throw failure
        }
    }

    private fun date(clock: BankClock): LocalDate =
        Instant.ofEpochMilli(clock.wallMs).atZone(clock.zone).toLocalDate()

    private fun encode(value: BankLedger, markUsed: Boolean): String {
        val state = value.state
        val anchor = state.anchor
        val days = JSONArray()
        value.days.forEach { (date, day) ->
            days.put(JSONObject().put("date", date.toString()).put("focus", day.focusMs).put("relax", day.relaxMs))
        }
        return JSONObject().put("version", 1).put("used", bankWasUsed(value, used || markUsed))
            .put("since", value.since.toString())
            .put("mode", state.mode.name).put("running", state.running).put("balance", state.balanceMs)
            .put("session", state.sessionMs).put("elapsed", anchor.elapsedMs).put("wall", anchor.wallMs)
            .put("boot", if (anchor.boot == processBoot) JSONObject.NULL else anchor.boot)
            .put("zone", anchor.zone.id).put("run", state.runId).put("completed", state.completed)
            .put("claimed", value.claimedRun ?: JSONObject.NULL).put("days", days).toString()
    }

    private fun decode(raw: String): BankLedger {
        val json = JSONObject(raw)
        require(json.getInt("version") == 1)
        val anchor = BankClock(json.getLong("elapsed"), json.getLong("wall"),
            if (json.isNull("boot")) null else json.getInt("boot"), ZoneId.of(json.getString("zone")))
        val state = BankState(BankMode.valueOf(json.getString("mode")), json.getBoolean("running"),
            json.getLong("balance"), json.getLong("session"), anchor, json.getLong("run"),
            json.getBoolean("completed"))
        require(state.balanceMs >= 0 && state.sessionMs >= 0 && state.runId >= 0 && anchor.elapsedMs >= 0)
        val days = mutableMapOf<LocalDate, BankDay>()
        val array = json.getJSONArray("days")
        for (index in 0 until array.length()) {
            val item = array.getJSONObject(index)
            val day = BankDay(item.getLong("focus"), item.getLong("relax"))
            require(day.focusMs >= 0 && day.relaxMs >= 0)
            require(days.put(LocalDate.parse(item.getString("date")), day) == null)
        }
        val claimed = if (json.isNull("claimed")) null else json.getLong("claimed")
        require(claimed == null || claimed in 1..state.runId)
        return BankLedger(state, LocalDate.parse(json.getString("since")), days, claimed)
    }
}
