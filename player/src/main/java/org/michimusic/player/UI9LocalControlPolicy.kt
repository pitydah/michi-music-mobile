package org.michimusic.player

/** Confirmed means an observed engine field, not physical audio. */
enum class UI9LocalControlResult { REJECTED, ACCEPTED, CONFIRMED }

internal enum class UI9LocalMode { REPEAT_ONE_FIRST, REPEAT_ALL_FIRST, SHUFFLE }

internal fun ui9LocalModeTarget(action: UI9LocalMode, current: Int, requested: Int?): Int? {
    val range = if (action == UI9LocalMode.SHUFFLE) 0..1 else 0..2
    if (requested != null) return requested.takeIf { it in range }
    if (current !in range) return null
    return when (action) {
        UI9LocalMode.SHUFFLE -> 1 - current
        UI9LocalMode.REPEAT_ONE_FIRST -> (current + 1) % 3
        UI9LocalMode.REPEAT_ALL_FIRST -> (current + 2) % 3
    }
}

internal fun ui9LocalControlResult(dispatched: Boolean, current: Boolean, observed: Int?, expected: Int): UI9LocalControlResult =
    if (!dispatched) UI9LocalControlResult.REJECTED
    else if (current && observed == expected) UI9LocalControlResult.CONFIRMED
    else UI9LocalControlResult.ACCEPTED

internal fun ui9ValidSeek(duration: Long, position: Long): Boolean = duration > 0L && position in 0L..duration

/** If a setter may have committed but readback was absent, do not invert a stale
 * value on the next tap. Explicit commands can supersede an uncertain target. */
internal class UI9LocalModeObservationFence {
    private val pending = mutableMapOf<Boolean, Int>() // shuffle vs repeat
    fun target(action: UI9LocalMode, observed: Int, requested: Int?): Int? {
        val shuffle = action == UI9LocalMode.SHUFFLE
        if (requested == null) {
            val previous = pending[shuffle]
            if (previous != null && previous != observed) return null
            if (previous != null) pending.remove(shuffle)
        }
        return ui9LocalModeTarget(action, observed, requested)
    }
    fun dispatched(action: UI9LocalMode, target: Int) { pending[action == UI9LocalMode.SHUFFLE] = target }
    fun observed(action: UI9LocalMode, target: Int, actual: Int?) {
        val key = action == UI9LocalMode.SHUFFLE
        if (actual == target && pending[key] == target) pending.remove(key)
    }
}

/** One unresolved play intent for the current player occurrence; no optimistic UI state. */
internal class UI9PlayIntentFence {
    private var owner: Any? = null
    private var occurrence: String? = null
    private var pending: Boolean? = null
    fun next(owner: Any, occurrence: String, observed: Boolean): Boolean? {
        if (this.owner !== owner || this.occurrence != occurrence) {
            this.owner = owner; this.occurrence = occurrence; pending = null
        }
        val prior = pending
        if (prior != null && prior != observed) return null
        pending = null
        return !observed
    }
    fun dispatched(target: Boolean) { pending = target }
    fun observed(target: Boolean, actual: Boolean?) { if (pending == target && actual == target) pending = null }
    fun explicit() { pending = null }
}

/** Observed destination of a relative skip; ACCEPTED is not a successful seek. */
data class UI9RelativeControlReceipt(val result: UI9LocalControlResult, val occurrence: String? = null)
/** Readback must prove a change; equality with the old position is not a receipt. */
internal fun ui9PositionReceipt(dispatched: Boolean, current: Boolean, before: Long?, after: Long?, target: Long): UI9LocalControlResult = when {
    !dispatched -> UI9LocalControlResult.REJECTED
    current && before != null && before != target && after == target -> UI9LocalControlResult.CONFIRMED
    else -> UI9LocalControlResult.ACCEPTED
}

internal fun ui9JumpReceipt(dispatched: Boolean, current: Boolean, before: Int, after: Int?, target: Int): UI9LocalControlResult = when {
    !dispatched -> UI9LocalControlResult.REJECTED
    current && before != target && after == target -> UI9LocalControlResult.CONFIRMED
    else -> UI9LocalControlResult.ACCEPTED
}
