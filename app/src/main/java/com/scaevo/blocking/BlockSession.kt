package com.scaevo.blocking

import com.scaevo.blocking.BlockSession.Surface

internal data class Pane(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun intersect(other: Pane): Pane? = Pane(maxOf(left, other.left), maxOf(top, other.top),
        minOf(right, other.right), minOf(bottom, other.bottom)).takeIf {
        it.left < it.right && it.top < it.bottom
    }
}

internal enum class WindowKind { App, Own, Ime, System }

internal data class WindowIdentity(
    val id: Int, val kind: WindowKind, val owner: String? = null,
    val active: Boolean = false, val focused: Boolean = false,
    val pip: Boolean = false, val bounds: Pane? = null, val rectangular: Boolean = true
) {
    val foreground get() = active || focused
}

internal fun secondaryDisplay(displayId: Int) = displayId > 0

/** Focus belongs to the cover after attachment. Track the application window separately. */
internal class CoveredWindow {
    private var id: Int? = null
    private var owner: String? = null

    fun clear() {
        id = null
        owner = null
    }

    fun resolve(
        windows: List<WindowIdentity>, essential: Set<String>, area: Pane?,
        eventId: Int?, eventOwner: String?, covered: String?
    ): Surface {
        val apps = windows.filter { it.kind == WindowKind.App && !it.pip }
        val anchor = apps.firstOrNull { it.id == id && covered != null && covered == owner &&
            (it.owner == null || it.owner == covered) }
        // Never reuse a package for a replacement window, even during a focus gap.
        if (anchor == null) clear()
        val stable = if (anchor != null && apps.none { it !== anchor && it.foreground } &&
            apps.firstOrNull() === anchor) {
            windows.map { if (it === anchor) it.copy(owner = covered, active = true) else it }
        } else windows
        val result = resolveSurface(stable, essential, area, eventId, eventOwner, covered)
        if (result is Surface.App) {
            val target = apps.firstOrNull { it.owner == result.packageName && it.focused }
                ?: apps.firstOrNull { it.owner == result.packageName }
            if (target != null) {
                id = target.id.takeIf { it >= 0 }
                owner = result.packageName
            }
        }
        return result
    }
}

/** Keep a failed target gated even when a duplicate event arrives before its retry. */
internal class CoverRecovery {
    private var target: String? = null
    private var failures = 0
    var gated = false
        private set

    fun select(pkg: String?) {
        if (target == pkg) return
        target = pkg
        drawn()
    }

    fun drawn() {
        failures = 0
        gated = false
    }

    fun failed(): Long? {
        gated = true
        return when (++failures) {
            1 -> 100L
            2 -> 300L
            3 -> 1_000L
            else -> null
        }
    }

    fun resume() {
        if (failures <= 3) gated = false
    }
}

internal class CoverAttachment<T : Any> {
    var current: T? = null
        private set

    fun install(view: T) {
        check(current == null)
        current = view
    }

    fun release(view: T): Boolean {
        if (current !== view) return false
        current = null
        return true
    }
}

/**
 * Only disjoint, rectangular panes with a live focus owner can take a scoped cover.
 * Own accessibility overlays are neutral: they never name a surface, hide a cover or
 * block a pane. `keep` is the target already covered by our attached overlay.
 */
internal fun resolveSurface(
    windows: List<WindowIdentity>, essential: Set<String>, area: Pane?,
    eventId: Int? = null, eventOwner: String? = null, keep: String? = null
): Surface {
    val source = windows.singleOrNull { it.id == eventId }
    val apps = windows.filter {
        it.kind == WindowKind.App && !it.pip && !it.owner.isNullOrBlank()
    }
    if (windows.any { it.foreground && (it.kind == WindowKind.System ||
            it.kind == WindowKind.App && it.owner in essential) }) return Surface.Essential
    if (source?.kind == WindowKind.Own) return Surface.Overlay
    if (source?.kind == WindowKind.Ime ||
        source == null && windows.any { it.kind == WindowKind.Ime && it.foreground }) return Surface.Ime
    if (keep == null && eventOwner in essential) return Surface.Essential
    if (apps.isEmpty()) return Surface.Unknown
    val ownFocus = windows.any { it.kind == WindowKind.Own && it.foreground }
    val allOwners = apps.map { it.owner }.distinct()
    val foregroundOwners = apps.filter { it.foreground }.map { it.owner }.distinct()
    val owner = when {
        foregroundOwners.size == 1 -> foregroundOwners.single()
        foregroundOwners.size > 1 -> apps.filter { it.focused }.map { it.owner }.distinct()
            .singleOrNull() ?: keep?.takeIf { it in foregroundOwners }
        ownFocus -> allOwners.singleOrNull() ?: keep?.takeIf { it in allOwners }
        else -> null
    } ?: return Surface.Unknown
    if (owner in essential) return Surface.Essential
    val mismatch = eventId != null && (source?.kind != WindowKind.App || source.owner != owner) ||
        eventOwner != null && eventOwner != owner
    // A stale or self-caused event must never tear down a cover that is already attached.
    if (mismatch && keep == null) return Surface.Unknown
    return resolvePane(apps, owner, area, ownFocus)
}

private fun resolvePane(
    apps: List<WindowIdentity>, owner: String, area: Pane?, ownFocus: Boolean
): Surface {
    val owned = apps.filter { it.owner == owner }
    if (area == null) return if (owned.size == apps.size) Surface.App(owner) else Surface.Unknown
    val panes = owned.map { it.bounds?.intersect(area) ?: return Surface.Unknown }
    val pane = panes.firstOrNull { candidate -> panes.all { candidate.intersect(it) == it } }
        ?: return Surface.Unknown
    if (owned.none { it.rectangular && it.bounds?.intersect(area) == pane }) return Surface.Unknown
    val topOwned = apps.indexOfFirst { it.owner == owner }
    if (topOwned > 0 && apps.take(topOwned).any {
            it.bounds == null || it.bounds.intersect(pane) != null
        }) return Surface.Unknown
    if (pane == area) return Surface.App(owner)
    if (!ownFocus && owned.none { it.focused }) return Surface.Unknown
    return Surface.App(owner, pane)
}

/** Create a new session with a distinct connection number on each service bind. */
internal data class BlockSession(
    val connection: Long,
    val foregroundEpoch: Long = 0,
    val target: String? = null,
    val phase: Phase = Phase.Idle,
    val lastEventTime: Long = Long.MIN_VALUE,
    val connected: Boolean = true,
    /** The target was sent Home under the cover; launcher events must not reveal it. */
    val held: Boolean = false
) {
    enum class Phase { Idle, Tracking, Covered, Held, Leaving }

    sealed interface Signal {
        /** Null event time denotes a fresh window inspection, not a queued event. */
        data class Observe(val surface: Surface, val eventTime: Long? = null) : Signal
        object Lock : Signal
        object Disconnect : Signal
        object Cover : Signal
        object Hold : Signal
        object Allow : Signal
        object Exit : Signal
        object ExitFailed : Signal
        object Dismiss : Signal
    }

    sealed interface Surface {
        data class App(val packageName: String, val pane: Pane? = null) : Surface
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
            Signal.Hold -> transition(Phase.Covered, Phase.Held).let { if (it !== this) it.copy(held = true) else it }
            Signal.Allow -> when (phase) {
                Phase.Covered -> copy(phase = Phase.Tracking)
                Phase.Held -> switchTo(null)
                else -> this
            }
            Signal.Exit -> if (phase == Phase.Covered || phase == Phase.Held) copy(phase = Phase.Leaving) else this
            // A held cover returns to its pinned state if leaving fails; it never exposes the launcher.
            Signal.ExitFailed -> if (phase == Phase.Leaving) copy(phase = if (held) Phase.Held else Phase.Covered) else this
            Signal.Dismiss -> if (phase == Phase.Leaving) switchTo(null) else this
        }
    }

    private fun transition(from: Phase, to: Phase) = if (phase == from) copy(phase = to) else this

    private fun observe(signal: Signal.Observe): BlockSession {
        if (phase == Phase.Held) return this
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
            phase = if (packageName == null) Phase.Idle else Phase.Tracking,
            held = false
        )
    }
}
