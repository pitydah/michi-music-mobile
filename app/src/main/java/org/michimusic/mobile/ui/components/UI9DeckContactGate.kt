package org.michimusic.mobile.ui.components

/** Per hit path, main-thread. Never consume a down or a movement merely to
 * suppress activation. Only a disallowed release may be consumed. */
internal class UI9DeckContactGate {
    private var active = false
    private var revoked = false
    private var moved = false

    fun begin(blocked: Boolean, count: Int) {
        active = true
        revoked = blocked || count != 1
        moved = false
    }

    fun revoke() { if (active) revoked = true }

    fun observe(blocked: Boolean, count: Int, distance: Float, slop: Float) {
        if (!active) return
        if (blocked || count != 1 || !distance.isFinite() || !slop.isFinite() || slop <= 0f) revoke()
        if (distance >= slop) moved = true
    }

    fun suppressRelease(dragOwned: Boolean): Boolean =
        active && (revoked || (moved && !dragOwned))

    fun reset() { active = false; revoked = false; moved = false }
}
