package org.michimusic.mobile.navigation

/** Identity of the actual entry, not its route pattern or argument equality. */
internal fun ui9NavigationAdmission(expected: Any?, current: Any?, resumed: Boolean): Boolean =
    expected != null && expected === current && resumed

/** A bounded handoff must not clear an unrelated request published after it. */
internal class UI9HandoffDeparture<T : Any> {
    private var presented: T? = null

    fun destinationChanged(inEditor: Boolean, pending: T?): T? {
        if (inEditor) {
            // The holder belongs to the destination that was actually entered.
            if (presented == null) presented = pending
            return null
        }
        val old = presented
        presented = null
        return old?.takeIf { it === pending }
    }
}
