package com.scaevo.blocking

import java.time.ZonedDateTime
import kotlin.math.abs

/** Main-thread evidence cache. Reconcile the latest foreground again after every read, even rejected reads. */
internal class BlockingUsage {
    data class Request(
        val cutoff: ZonedDateTime,
        val elapsedMs: Long,
        val pkg: String,
        val foregroundEpoch: Long,
        val accessEpoch: Long
    ) {
        val endMs = cutoff.toInstant().toEpochMilli()
        val startMs = cutoff.toLocalDate().atStartOfDay(cutoff.zone).toInstant().toEpochMilli()

        fun valid(now: ZonedDateTime, elapsed: Long): Boolean {
            val age = elapsed - elapsedMs
            val wallAge = now.toInstant().toEpochMilli() - endMs
            return now.zone == cutoff.zone && now.toLocalDate() == cutoff.toLocalDate() &&
                age >= 0 && wallAge >= 0 && abs(wallAge - age) <= CLOCK_SLOP_MS
        }
    }

    /** Null totals mean Checking unless unavailable. Refresh at zero, or arm a wake for a positive delay. */
    data class Evidence(
        val totals: Map<String, Long>? = null,
        val unavailable: Boolean = false,
        val refreshInMs: Long? = null
    )

    private data class Sample(val request: Request, val totals: Map<String, Long>)

    private var accessEpoch = 0L
    private var reading: Request? = null
    private var sample: Sample? = null
    private var failure: Request? = null
    private var retryAt = 0L
    private var retryDelay = INITIAL_RETRY_MS

    fun invalidate() {
        accessEpoch++
        sample = null
        failure = null
        retryDelay = INITIAL_RETRY_MS
    }

    /** Reserve one snapshot for the foreground app, never a speculative background scan. */
    fun begin(now: ZonedDateTime, elapsedMs: Long, pkg: String, foregroundEpoch: Long): Request? {
        if (reading != null) return null
        if (failure?.valid(now, elapsedMs) == true && elapsedMs < retryAt) return null
        return Request(now, elapsedMs, pkg, foregroundEpoch, accessEpoch).also { reading = it }
    }

    fun finish(
        request: Request,
        now: ZonedDateTime,
        elapsedMs: Long,
        totals: Map<String, Long>?,
        hasEvents: Boolean
    ): Boolean {
        if (reading !== request) return false
        reading = null
        if (request.accessEpoch != accessEpoch || !request.valid(now, elapsedMs)) return false
        if (totals == null || !hasEvents || totals.values.any { it < 0 }) {
            sample = null
            failure = request
            retryAt = elapsedMs + retryDelay
            retryDelay = minOf(REFRESH_MS, retryDelay * 2)
        } else {
            sample = Sample(request, totals.toMap())
            failure = null
            retryDelay = INITIAL_RETRY_MS
        }
        return true
    }

    /** Call only for an awake timed target. Test exhaustion against positive app and group budgets only. */
    fun evidence(
        now: ZonedDateTime,
        elapsedMs: Long,
        pkg: String,
        foregroundEpoch: Long,
        coveredMs: (String, Long, Long) -> Long = { _, _, _ -> 0L },
        exhausted: (Map<String, Long>) -> Boolean
    ): Evidence {
        if (failure?.valid(now, elapsedMs) == true) {
            return Evidence(unavailable = true, refreshInMs = refresh(retryAt - elapsedMs))
        }
        val pending = Evidence(refreshInMs = refresh(0L))
        val baseline = sample ?: return pending
        val request = baseline.request
        val age = elapsedMs - request.elapsedMs
        if (!request.valid(now, elapsedMs) || age >= REFRESH_MS) return pending
        val raw = baseline.totals
        val continuous = request.pkg == pkg && request.foregroundEpoch == foregroundEpoch
        if (!continuous) return if (exhausted(raw)) pending.copy(totals = raw) else pending
        // Start the next scan before expiry. Keep projecting during that scan, but
        // never cross an unconfirmed limit or extend evidence past its hard deadline.
        val next = if (reading != null) REFRESH_MS - age
            else (REFRESH_MS - PREFETCH_MS - age).coerceAtLeast(0L)
        if (age == 0L) return Evidence(raw, refreshInMs = next)
        val charge = age - coveredMs(pkg, request.endMs, request.endMs + age).coerceIn(0L, age)
        if (charge == 0L) return Evidence(raw, refreshInMs = next)
        val projected = raw + (pkg to ((raw[pkg] ?: 0L) + charge))
        if (exhausted(projected) && !exhausted(raw)) return pending
        return Evidence(projected, refreshInMs = next)
    }

    private fun refresh(delay: Long): Long? = if (reading == null) delay.coerceAtLeast(0L) else null

    private companion object {
        const val REFRESH_MS = 15_000L
        const val PREFETCH_MS = 1_000L
        const val INITIAL_RETRY_MS = 1_000L
        const val CLOCK_SLOP_MS = 1_000L
    }
}
