package com.scaevo.blocking

import com.scaevo.blocking.BlockSession.Phase
import com.scaevo.blocking.BlockSession.Signal
import com.scaevo.blocking.BlockSession.Surface

private fun BlockSession.app(name: String, time: Long? = null) =
    reduce(Signal.Observe(Surface.App(name), time))

private fun eventOrder(first: BlockSession) {
    val old = checkNotNull(first.token(2, 3))
    var current = first
    repeat(100) { current = current.app("A", 100 + it.toLong()) }
    check(current.phase == Phase.Covered && current.token(2, 3) == old)
    check(current.app("late", 198) == current)
    val allowed = current.app("allowed", 199)
    check(allowed.phase == Phase.Tracking)
    val back = allowed.app("A", 199)
    check(back.foregroundEpoch == first.foregroundEpoch + 2)
    check(!back.accepts(old, 2, 3, true, true))
    check(first.accepts(old, 2, 3, true, true))
    check(!first.accepts(old, 4, 3, true, true))
    check(!first.accepts(old, 2, 4, true, true))
    check(!first.accepts(old, 2, 3, false, true))
    check(!first.accepts(old, 2, 3, true, false))
}

private fun windowChanges(first: BlockSession) {
    var attached = false
    var adds = 0
    var updates = 0
    var removes = 0
    fun render(session: BlockSession) {
        val visible = session.phase == Phase.Covered || session.phase == Phase.Leaving
        if (visible && attached) updates++
        if (visible && !attached) adds++
        if (!visible && attached) removes++
        attached = visible
    }
    render(first)
    val second = first.app("B", 101).reduce(Signal.Cover)
    check(second.target == "B" && second.foregroundEpoch != first.foregroundEpoch)
    render(second)
    val safetyCheck = second.app("allowed")
    check(safetyCheck.phase == Phase.Tracking)
    render(safetyCheck)
    check(adds == 1 && updates == 1 && removes == 1)
}

private fun exits(first: BlockSession) {
    val leaving = first.reduce(Signal.Exit)
    check(leaving.phase == Phase.Leaving)
    check(leaving.reduce(Signal.Exit) == leaving)
    check(leaving.reduce(Signal.Cover).reduce(Signal.Allow) == leaving)
    check(leaving.reduce(Signal.Observe(Surface.Overlay)) == leaving)
    check(leaving.reduce(Signal.Observe(Surface.Ime)) == leaving)
    check(leaving.app("A").reduce(Signal.ExitFailed) == first)
    val focus = leaving.reduce(Signal.Observe(Surface.Essential))
    check(focus.phase == Phase.Idle && focus.target == null)
    check(focus.reduce(Signal.ExitFailed).reduce(Signal.Cover) == focus)
    check(first.reduce(Signal.Allow).phase == Phase.Tracking)
}

private fun invalidations(first: BlockSession) {
    val old = checkNotNull(first.token(1, 1))
    val shade = first.reduce(Signal.Observe(Surface.Essential, 101))
    val recents = shade.reduce(Signal.Observe(Surface.Essential, 102))
    check(shade.target == null && recents.app("A", 101) == recents)
    check(!recents.app("A").accepts(old, 1, 1, true, true))
    val missing = first.reduce(Signal.Observe(Surface.Unknown))
    check(missing.phase == Phase.Idle && missing.token(1, 1) == null)
    check(first.app(" ") == missing)
    val locked = first.reduce(Signal.Lock)
    check(locked.target == null && locked.reduce(Signal.Cover) == locked)
    check(locked.app("B").target == "B")
    val closed = first.reduce(Signal.Disconnect)
    check(!closed.connected && closed.target == null && closed.app("A", 101) == closed)
    val rebound = BlockSession(2).app("A", 1)
    check(rebound.target == "A" && !rebound.accepts(old, 1, 1, true, true))
}

fun main() {
    val first = BlockSession(1).app("A", 100).reduce(Signal.Cover)
    eventOrder(first)
    windowChanges(first)
    exits(first)
    invalidations(first)
}
