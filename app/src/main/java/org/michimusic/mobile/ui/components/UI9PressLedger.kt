package org.michimusic.mobile.ui.components

internal enum class UI9PressPhase {
    IDLE, PRESSED, RELEASED, CANCELLED;
    val pressed: Boolean get() = this == PRESSED
    val immediate: Boolean get() = this != RELEASED
}

/** Only matching press tokens can end an interaction. Revocation drains the ledger
 * so a delayed release cannot animate or revive a cancelled visual. */
internal class UI9PressLedger<T : Any> {
    private val active = mutableSetOf<T>()
    var phase = UI9PressPhase.IDLE
        private set

    fun press(token: T, allowed: Boolean): UI9PressPhase {
        if (!allowed) return revoke()
        active.add(token)
        phase = UI9PressPhase.PRESSED
        return phase
    }

    fun end(token: T, cancelled: Boolean): UI9PressPhase {
        if (!active.remove(token)) return phase
        phase = when {
            active.isNotEmpty() -> UI9PressPhase.PRESSED
            cancelled -> UI9PressPhase.CANCELLED
            else -> UI9PressPhase.RELEASED
        }
        return phase
    }

    fun revoke(): UI9PressPhase {
        active.clear()
        phase = UI9PressPhase.CANCELLED
        return phase
    }
}
