package org.michimusic.mobile.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal enum class UI9HostAction {
    PLAY, PAUSE, STOP, TOGGLE_PLAY, NEXT, PREVIOUS,
    SET_SHUFFLE, TOGGLE_SHUFFLE, SET_REPEAT, CYCLE_REPEAT,
}

internal enum class UI9HostField { PLAYING, SHUFFLE, REPEAT }
internal data class UI9HostStamp(val epoch: Long, val endpointId: String, val clientIdentity: Any? = null) {
    override fun toString(): String = "UI9HostStamp(redacted)"
}

/** A lease is valid only for the exact connection object, not another client with the same URL. */
internal fun ui9ConnectionCurrent(expected: Any?, current: Any?): Boolean = expected != null && expected === current

/** A queued command cannot borrow a new queue intent or a replacement client. */
internal fun ui9TransportLeaseCurrent(stamp: UI9HostStamp, currentEpoch: Long, currentEndpoint: String,
    currentClient: Any?, expectedIntent: String?, currentIntent: String?): Boolean =
    stamp.epoch == currentEpoch && stamp.endpointId == currentEndpoint &&
        ui9ConnectionCurrent(stamp.clientIdentity, currentClient) && expectedIntent == currentIntent

internal data class UI9HostSnapshot(val playing: Boolean?, val shuffle: Boolean?, val repeat: Int?) {
    fun value(field: UI9HostField): Int? = when (field) {
        UI9HostField.PLAYING -> playing?.let { if (it) 1 else 0 }
        UI9HostField.SHUFFLE -> shuffle?.let { if (it) 1 else 0 }
        UI9HostField.REPEAT -> repeat
    }
}

internal data class UI9HostCommand(val wire: String, val field: UI9HostField? = null, val value: Int? = null) {
    fun observed(snapshot: UI9HostSnapshot?): Boolean =
        field != null && value != null && snapshot?.value(field) == value
}

internal fun ui9RepeatValue(wire: String): Int? = when (wire) {
    "off" -> 0
    "one" -> 1
    "all" -> 2
    else -> null
}

internal fun ui9RepeatWire(mode: Int): String = when (mode) {
    0 -> "off"
    1 -> "one"
    2 -> "all"
    else -> error("Invalid repeat mode")
}

internal fun UI9HostAction.relativeField(): UI9HostField? = when (this) {
    UI9HostAction.TOGGLE_PLAY -> UI9HostField.PLAYING
    UI9HostAction.TOGGLE_SHUFFLE -> UI9HostField.SHUFFLE
    UI9HostAction.CYCLE_REPEAT -> UI9HostField.REPEAT
    else -> null
}

/** A queued relative operation must not silently repeat an unobserved earlier target. */
internal class UI9HostBatch {
    private var stamp: UI9HostStamp? = null
    private val unobserved = mutableMapOf<UI9HostField, UI9HostCommand>()

    private fun select(current: UI9HostStamp) {
        if (stamp?.let { it.epoch == current.epoch && it.endpointId == current.endpointId && it.clientIdentity === current.clientIdentity } != true) {
            stamp = current
            unobserved.clear()
        }
    }

    fun resolve(current: UI9HostStamp, action: UI9HostAction, value: Int?,
                snapshot: UI9HostSnapshot?): UI9HostCommand? {
        select(current)
        val field = action.relativeField()
        val previous = field?.let(unobserved::get)
        if (previous != null) {
            if (!previous.observed(snapshot)) return null
            unobserved.remove(field)
        }
        return when (action) {
            UI9HostAction.PLAY -> UI9HostCommand("play", UI9HostField.PLAYING, 1)
            UI9HostAction.PAUSE -> UI9HostCommand("pause", UI9HostField.PLAYING, 0)
            UI9HostAction.STOP -> UI9HostCommand("stop")
            UI9HostAction.NEXT -> UI9HostCommand("next")
            UI9HostAction.PREVIOUS -> UI9HostCommand("previous")
            UI9HostAction.TOGGLE_PLAY -> when (snapshot?.playing) {
                true -> UI9HostCommand("pause", UI9HostField.PLAYING, 0)
                false -> UI9HostCommand("play", UI9HostField.PLAYING, 1)
                null -> null
            }
            UI9HostAction.SET_SHUFFLE -> value?.takeIf { it in 0..1 }
                ?.let { UI9HostCommand("set_shuffle_mode", UI9HostField.SHUFFLE, it) }
            UI9HostAction.TOGGLE_SHUFFLE -> snapshot?.shuffle?.let {
                UI9HostCommand("set_shuffle_mode", UI9HostField.SHUFFLE, if (it) 0 else 1)
            }
            UI9HostAction.SET_REPEAT -> value?.takeIf { it in 0..2 }
                ?.let { UI9HostCommand("set_repeat_mode", UI9HostField.REPEAT, it) }
            UI9HostAction.CYCLE_REPEAT -> snapshot?.repeat?.takeIf { it in 0..2 }?.let {
                UI9HostCommand("set_repeat_mode", UI9HostField.REPEAT, (it + 1) % 3)
            }
        }
    }

    /** Even a failed transport may have reached the host. Do not retry or invert it blindly. */
    fun finished(current: UI9HostStamp, command: UI9HostCommand, snapshot: UI9HostSnapshot?,
                 responseValue: Int? = null) {
        select(current)
        command.field?.let { field ->
            if (responseValue == command.value || command.observed(snapshot)) unobserved.remove(field)
            else unobserved[field] = command
        }
        if (command.wire == "stop") {
            unobserved[UI9HostField.PLAYING] = UI9HostCommand("pause", UI9HostField.PLAYING, 0)
        }
    }
}

/** Bounded FIFO; one demand-driven worker, no conflation or retries of relative skips. */
internal class UI9HostTransportLane(private val scope: CoroutineScope, private val capacity: Int = 32) {
    init { require(capacity > 0) }
    private val lock = Any()
    private val pending = java.util.ArrayDeque<suspend (UI9HostBatch) -> Unit>()
    private var worker: Job? = null
    // Only the active worker touches this state; retain uncertainty across idle gaps.
    private val batch = UI9HostBatch()

    fun submit(onAdmitted: () -> Unit = {}, work: suspend (UI9HostBatch) -> Unit): Boolean {
        var start: Job? = null
        synchronized(lock) {
            if (!scope.isActive || pending.size >= capacity) return false
            onAdmitted() // Capture intent before a queued worker can dispatch.
            pending.addLast(work)
            if (worker == null) {
                val job = scope.launch(start = CoroutineStart.LAZY) {
                    while (true) {
                        val task = synchronized(lock) {
                            pending.pollFirst().also { if (it == null) worker = null }
                        } ?: break
                        task(batch)
                    }
                }
                worker = job
                job.invokeOnCompletion {
                    synchronized(lock) {
                        if (worker === job) {
                            worker = null
                            pending.clear()
                        }
                    }
                }
                start = job
            }
        }
        start?.start()
        return true
    }
}
