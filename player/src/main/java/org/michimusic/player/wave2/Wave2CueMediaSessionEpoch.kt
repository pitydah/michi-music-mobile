package org.michimusic.player.wave2

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Reject delayed MediaSession resolver results from a superseded queue change.
 * A pending CUE replacement also fences physical append requests while its
 * asynchronous LibraryProvider resolution is in flight. No worker or timer.
 * Successful acceptance remains MediaSession's responsibility.
 */
class Wave2CueMediaSessionEpoch {
    data class Ticket(val serial: Long, val cue: Boolean)
    private val serial = AtomicLong(0L)
    private val pendingCue = AtomicInteger(0)
    /** Remains true after the resolver finishes until a non-CUE full replacement. */
    private val cueProgramIntent = AtomicBoolean(false)

    fun beginSet(cue: Boolean): Ticket {
        if (cue) pendingCue.incrementAndGet()
        cueProgramIntent.set(cue)
        return Ticket(serial.incrementAndGet(), cue)
    }

    fun snapshot(): Long = serial.get()
    fun isCurrent(ticket: Ticket): Boolean = ticket.serial == serial.get()
    fun mayAppend(snapshot: Long): Boolean = snapshot == serial.get() && pendingCue.get() == 0 && !cueProgramIntent.get()
    fun finish(ticket: Ticket) {
        if (ticket.cue) pendingCue.decrementAndGet()
    }
}
