package com.scaevo.blocking

/** Create a new session with a distinct connection number on each service bind. */
internal data class BlockSession(
    val connection: Long,
    val foregroundEpoch: Long = 0,
    val target: String? = null,
    val phase: Phase = Phase.Idle,
    val lastEventTime: Long = Long.MIN_VALUE,
    val connected: Boolean = true
) {
    enum class Phase { Idle, Tracking, Covered, Leaving }

    sealed interface Signal {
        /** Null event time denotes a fresh window inspection, not a queued event. */
        data class Observe(val surface: Surface, val eventTime: Long? = null) : Signal
        object Lock : Signal
        object Disconnect : Signal
        object Cover : Signal
        object Allow : Signal
        object Exit : Signal
        object ExitFailed : Signal
    }

    sealed interface Surface {
        data class App(val packageName: String) : Surface
        object Overlay : Surface
        object Ime : Surface
        object Essential : Surface
        object Unknown : Surface
    }

    data class Token(
        val connection: Long,
        val foregroundEpoch: Long,
        val target: String,
        val ruleRevision: Long,
        val sampleSequence: Long
    )

    fun token(ruleRevision: Long, sampleSequence: Long): Token? = target?.let {
        Token(connection, foregroundEpoch, it, ruleRevision, sampleSequence)
    }

    /** Validate delayed work before resolving again with the live bank and clock. */
    fun accepts(
        token: Token,
        ruleRevision: Long,
        sampleSequence: Long,
        awake: Boolean,
        eligible: Boolean
    ): Boolean = connected && awake && eligible && token == this.token(ruleRevision, sampleSequence)

    /** Apply decisions synchronously. On a target switch reconcile before changing the window. */
    fun reduce(signal: Signal): BlockSession {
        if (!connected) return this
        return when (signal) {
            is Signal.Observe -> observe(signal)
            Signal.Lock -> switchTo(null)
            Signal.Disconnect -> switchTo(null).copy(connected = false)
            Signal.Cover -> transition(Phase.Tracking, Phase.Covered)
            Signal.Allow -> transition(Phase.Covered, Phase.Tracking)
            Signal.Exit -> transition(Phase.Covered, Phase.Leaving)
            Signal.ExitFailed -> transition(Phase.Leaving, Phase.Covered)
        }
    }

    private fun transition(from: Phase, to: Phase) = if (phase == from) copy(phase = to) else this

    private fun observe(signal: Signal.Observe): BlockSession {
        val time = signal.eventTime ?: lastEventTime
        if (time < lastEventTime) return this
        val next = when (val surface = signal.surface) {
            is Surface.App -> switchTo(surface.packageName.takeIf { it.isNotBlank() })
            Surface.Overlay, Surface.Ime -> this
            Surface.Essential, Surface.Unknown -> switchTo(null)
        }
        return if (time == lastEventTime) next else next.copy(lastEventTime = time)
    }

    private fun switchTo(packageName: String?): BlockSession {
        if (target == packageName) return this
        return copy(
            foregroundEpoch = foregroundEpoch + 1,
            target = packageName,
            phase = if (packageName == null) Phase.Idle else Phase.Tracking
        )
    }
}
