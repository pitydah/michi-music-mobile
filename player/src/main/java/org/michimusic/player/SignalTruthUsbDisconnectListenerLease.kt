package org.michimusic.player

/** Atomically scopes the USB unplug pause callback to its owning controller.
 * The manager may outlive a PlayerController during service recreation.
 */
internal class SignalTruthUsbDisconnectListenerLease {
    private val lock = Any()
    private var currentCallback: (() -> Unit)? = null

    fun current(): (() -> Unit)? = synchronized(lock) { currentCallback }

    fun install(callback: (() -> Unit)?) {
        synchronized(lock) { currentCallback = callback }
    }

    /** Compare-and-clear, never a check followed by a separate property write. */
    fun clearIfOwned(owned: (() -> Unit)?): Boolean = synchronized(lock) {
        if (owned == null || currentCallback !== owned) return@synchronized false
        currentCallback = null
        true
    }
}
