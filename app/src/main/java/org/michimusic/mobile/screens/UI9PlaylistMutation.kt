package org.michimusic.mobile.screens

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Reserve before IO scheduling. The scope owns publication; cancelled work never
 * publishes success. A confirmation may opt in to an uncertain terminal callback
 * on cancellation or exception, after releasing the slot. Call from Main for UI callbacks. */
internal fun <T> ui9LaunchPlaylistMutation(scope: CoroutineScope, busy: MutableStateFlow<Boolean>,
                                         dispatcher: CoroutineDispatcher,
                                         publish: (T) -> Unit = {},
                                         onUncertain: (() -> Unit)? = null,
                                         work: suspend () -> T): Boolean {
    if (!scope.isActive || !busy.compareAndSet(false, true)) return false
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        var completed = false
        val result = try {
            withContext(dispatcher) { work() }.also {
                currentCoroutineContext().ensureActive()
                completed = true
            }
        } finally {
            busy.value = false
            // No suspension or extra job: cancellation still has a terminal outcome.
            // Do not turn a failure thrown by publish() into a second callback.
            if (!completed) onUncertain?.invoke()
        }
        publish(result)
    }
    return true
}
