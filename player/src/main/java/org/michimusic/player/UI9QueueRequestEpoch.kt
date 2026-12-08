package org.michimusic.player

/**
 * Scope: one MediaLibrarySession. A replacement intent invalidates older resolutions.
 * A check and future publication are ordered against a newer intent on any dispatcher.
 * This is not an acknowledgement that Media3 has installed the returned timeline.
 */
internal class UI9QueueRequestEpoch {
    private var generation = 0L
    private var blocked = false
    private var localReservation: Long? = null

    @Synchronized fun beginReplacement(): Long {
        blocked = true
        localReservation = null
        return ++generation
    }

    /** Admit the local intent before connection/catalog IO, not after it. */
    @Synchronized fun reserveLocalReplacement(): Long = beginReplacement().also { localReservation = it }

    /** Exactly one submit may use this reserved generation. */
    @Synchronized fun consumeLocalReplacement(candidate: Long): Boolean {
        if (generation != candidate || localReservation != candidate || !blocked) return false
        localReservation = null
        return true
    }

    @Synchronized fun completeReplacement(candidate: Long): Boolean {
        if (generation != candidate || localReservation != null) return false
        blocked = false
        return true
    }

    /** A positive verification callback is not enough if it reenters the
     * player/session and advances the generation. Never open a newer fence. */
    @Synchronized fun confirmReplacement(candidate: Long, verify: () -> Boolean): Boolean {
        if (generation != candidate || localReservation != null || !blocked || !verify() ||
            generation != candidate || localReservation != null || !blocked) return false
        blocked = false
        return true
    }

    @Synchronized fun canResume(): Boolean = !blocked

    /** A control on the current queue supersedes older permits, but cannot open
     * a pending/rejected replacement. The verifier may reenter the player. */
    @Synchronized fun admitControl(verify: () -> Boolean): Long? {
        val before = generation
        if (blocked || !verify() || blocked || generation != before) return null
        return advance()
    }

    @Synchronized fun advance(): Long {
        localReservation = null
        return ++generation
    }
    @Synchronized fun current(): Long = generation
    @Synchronized fun isCurrent(candidate: Long): Boolean = generation == candidate

    @Synchronized
    fun publishIfCurrent(candidate: Long, publish: () -> Unit): Boolean {
        if (generation != candidate) return false
        publish()
        return generation == candidate
    }
}
