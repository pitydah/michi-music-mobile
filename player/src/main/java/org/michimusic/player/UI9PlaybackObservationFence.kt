package org.michimusic.player

/** Main-thread observation generation. A→B→A invalidates an earlier receipt
 * even when its consumer was suspended during both transitions. */
internal class UI9PlaybackObservationFence<T> {
    private var observed: T? = null
    private var generation = 0L

    fun observe(value: T?, restart: Boolean = false): Long {
        if (restart || observed != value) {
            observed = value
            generation++
        }
        return generation
    }

    fun current(stamp: Long, value: T): Boolean = generation == stamp && observed == value
}

/** A single predicate shared by history, confirmation and presentation. The
 * engine can be preparing or have an error even if a stale playing flag is true. */
internal fun ui9PlaybackObserved(playing: Boolean, ready: Boolean, hasError: Boolean): Boolean =
    playing && ready && !hasError
