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
        val visible = session.phase == Phase.Covered || session.phase == Phase.Held || session.phase == Phase.Leaving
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

private fun heldCover(first: BlockSession) {
    val held = first.reduce(Signal.Hold)
    check(held.phase == Phase.Held && held.held)
    val token = checkNotNull(held.token(1, 1))
    val surfaces = listOf(Surface.Essential, Surface.Unknown, Surface.App("A"),
        Surface.App("B"), Surface.Overlay, Surface.Ime)
    surfaces.forEachIndexed { index, surface ->
        val next = held.reduce(Signal.Observe(surface, 200 + index.toLong()))
        check(next == held && next.phase == Phase.Held && next.token(1, 1) == token)
    }
    check(held.reduce(Signal.Cover) == held)
    check(held.reduce(Signal.Hold) == held)
    val tracking = first.reduce(Signal.Allow)
    check(tracking.phase == Phase.Tracking && tracking.reduce(Signal.Hold) == tracking)
    val leaving = held.reduce(Signal.Exit)
    check(leaving.phase == Phase.Leaving && leaving.held)
    val restored = leaving.app("A", 301).reduce(Signal.ExitFailed)
    check(restored.phase == Phase.Held && restored.held && restored.target == "A" && restored.token(1, 1) == token)
    val dismissed = leaving.reduce(Signal.Dismiss)
    check(dismissed.phase == Phase.Idle && dismissed.target == null && !dismissed.held)
    check(leaving.app("A", 302).reduce(Signal.Observe(Surface.Essential)).phase == Phase.Idle)
    val allowed = held.reduce(Signal.Allow)
    check(allowed.phase == Phase.Idle && allowed.target == null && !allowed.held)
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

private fun surfaceChecks() {
    val full = Pane(0, 0, 100, 200)
    val bars = setOf("com.android.systemui", "com.android.launcher3", "com.scaevo")
    val app = WindowIdentity(1, WindowKind.App, "com.app", bounds = full)
    val own = WindowIdentity(2, WindowKind.Own, active = false, focused = true, bounds = full)

    // Our own focused overlay keeps the app underneath as the surface.
    check(resolveSurface(listOf(own, app), bars, full) == Surface.App("com.app"))
    // System bars outside the safe area never poison a pane.
    val area = Pane(0, 20, 100, 180)
    val status = WindowIdentity(3, WindowKind.System, bounds = Pane(0, 0, 100, 20))
    val appFull = app.copy(focused = true)
    check(resolveSurface(listOf(status, appFull), bars, area) == Surface.App("com.app"))
    // System bars may not overlap the app pane even when the app window is full screen.
    check(resolveSurface(listOf(appFull), bars, area) == Surface.App("com.app"))
    // An unowned splash window is ignored while the owned app window is known.
    val splash = WindowIdentity(4, WindowKind.App, null, bounds = full)
    check(resolveSurface(listOf(splash, appFull), bars, full) == Surface.App("com.app"))
    check(resolveSurface(listOf(splash), bars, full) == Surface.Unknown)
    // Picture-in-picture windows do not block a full-screen cover.
    val pip = WindowIdentity(5, WindowKind.App, "com.other", pip = true, bounds = Pane(60, 100, 100, 180))
    check(resolveSurface(listOf(pip, appFull), bars, full) == Surface.App("com.app"))
    // Foreground system window and essential app events resolve essential.
    val shade = WindowIdentity(6, WindowKind.System, focused = true, bounds = full)
    check(resolveSurface(listOf(shade, appFull), bars, full) == Surface.Essential)
    check(resolveSurface(listOf(appFull), bars, full, null, "com.android.launcher3") == Surface.Essential)
    // Own and IME source events are inert.
    check(resolveSurface(listOf(own, app), bars, full, own.id, "com.scaevo") == Surface.Overlay)
    val ime = WindowIdentity(7, WindowKind.Ime, focused = true, bounds = Pane(0, 100, 100, 200))
    check(resolveSurface(listOf(ime, app), bars, full, ime.id) == Surface.Ime)
    // Own overlay focus with two app owners keeps the covered target when supplied.
    val appB = WindowIdentity(8, WindowKind.App, "com.b", bounds = Pane(0, 0, 50, 200))
    check(resolveSurface(listOf(own, app, appB), bars, full, keep = "com.app") == Surface.App("com.app"))
    check(resolveSurface(listOf(own, app, appB), bars, full) == Surface.Unknown)
    // Event hints must match the resolved owner before a cover exists...
    check(resolveSurface(listOf(appFull), bars, full, null, "com.other") == Surface.Unknown)
    check(resolveSurface(listOf(appFull), bars, full, 1, "com.app") == Surface.App("com.app"))
    // ...but stale hints never tear down an attached cover.
    check(resolveSurface(listOf(appFull), bars, full, null, "com.other", keep = "com.app") ==
        Surface.App("com.app"))
    check(resolveSurface(listOf(own, app), bars, full, 99, null, keep = "com.app") ==
        Surface.App("com.app"))
    // Split-screen keeps a scoped pane cover for the focused app.
    val left = Pane(0, 0, 50, 200)
    val right = Pane(50, 0, 100, 200)
    val appLeft = WindowIdentity(9, WindowKind.App, "com.app", focused = true, bounds = left)
    val appRight = WindowIdentity(10, WindowKind.App, "com.b", bounds = right)
    check(resolveSurface(listOf(appLeft, appRight), bars, full) == Surface.App("com.app", left))
}

private fun coverContinuity() {
    val tracker = CoveredWindow()
    val area = Pane(0, 0, 1080, 2400)
    val app = WindowIdentity(41, WindowKind.App, "blocked", focused = true, bounds = area)
    val own = WindowIdentity(42, WindowKind.Own, focused = true, bounds = area)
    val home = app.copy(id = 43, owner = "launcher")
    fun resolve(vararg windows: WindowIdentity, hint: String? = null, keep: String? = "blocked") =
        tracker.resolve(windows.toList(), setOf("launcher"), area, null, hint, keep)

    check(resolve(app, keep = null) == Surface.App("blocked"))
    val unfocused = app.copy(focused = false)
    val noRoot = unfocused.copy(owner = null)
    var session = BlockSession(1).app("blocked").reduce(Signal.Cover)
    val original = session.token(1, 1)
    repeat(100) {
        val surface = when (it % 4) {
            0 -> resolve(unfocused)
            1 -> resolve(own, noRoot)
            2 -> resolve(own, unfocused, hint = "launcher")
            else -> resolve(app)
        }
        session = session.reduce(Signal.Observe(surface))
        check(session.phase == Phase.Covered && session.token(1, 1) == original)
    }
    check(resolve(home, own, unfocused) == Surface.Essential)
    check(resolve(app.copy(owner = "allowed")) == Surface.App("allowed"))
    check(resolve(noRoot.copy(id = 99)) == Surface.Unknown)
    check(resolve(app, keep = null) == Surface.App("blocked"))
    check(resolve(own, noRoot.copy(id = 99)) == Surface.Unknown)
    check(resolve(own, noRoot) == Surface.Unknown)
    check(resolve(app, keep = null) == Surface.App("blocked"))
    tracker.clear()
    check(resolve(noRoot) == Surface.Unknown)
}

fun main() {
    val first = BlockSession(1).app("A", 100).reduce(Signal.Cover)
    eventOrder(first)
    windowChanges(first)
    exits(first)
    heldCover(first)
    invalidations(first)
    surfaceChecks()
    coverContinuity()
}
