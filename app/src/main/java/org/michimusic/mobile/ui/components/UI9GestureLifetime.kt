package org.michimusic.mobile.ui.components

/** Main-thread lifetime for a composed destination/control. A pause/resume is
 * a new lifetime even if the same entry and identity become current again. */
internal class UI9GestureLifetime {
    private var retired = false
    private var foreground = true
    private var epoch = Any()
    fun foreground(value: Boolean) {
        if (foreground != value) { foreground = value; epoch = Any() }
    }
    fun retire() { retired = true; epoch = Any() }
    fun capture(): Any? = epoch.takeIf { foreground && !retired }
    fun current(expected: Any): Boolean = foreground && !retired && epoch === expected
}

/** A lease can also protect a post-release animation from a retired destination. */
internal class UI9GesturePermit(
    private val live: () -> Boolean,
    private val contact: UI9ContactPermit?,
) {
    private var finished = false
    private var abandoned = false
    fun lifetimeCurrent(): Boolean = !abandoned && live()
    fun current(): Boolean = !finished && lifetimeCurrent() && contact?.current() != false
    fun reserve(): Boolean = current() && contact?.reserve() != false
    fun finish(): Boolean {
        if (!current() || contact?.finish() == false) return false
        finished = true
        return true
    }
    fun abandon() {
        if (!finished) { abandoned = true; contact?.abandon() }
    }
}
