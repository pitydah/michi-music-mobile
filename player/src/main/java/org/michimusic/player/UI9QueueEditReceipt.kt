package org.michimusic.player

/** Evidence of a queue edit, not proof of audible playback. Main-thread only. */
class UI9QueueEditReceipt internal constructor(
    val result: UI9LocalControlResult,
    internal val verified: Boolean = result == UI9LocalControlResult.CONFIRMED,
    private val proof: () -> Boolean,
) {
    fun isCurrent(): Boolean = try { proof() } catch (_: RuntimeException) { false }
    internal fun guarded(current: () -> Boolean) = UI9QueueEditReceipt(result, verified) {
        current() && isCurrent() && current()
    }
}

internal fun ui9QueueEditResult(dispatched: Boolean, exact: Boolean, changed: Boolean): UI9LocalControlResult = when {
    !dispatched -> UI9LocalControlResult.REJECTED
    exact && changed -> UI9LocalControlResult.CONFIRMED
    else -> UI9LocalControlResult.ACCEPTED
}
