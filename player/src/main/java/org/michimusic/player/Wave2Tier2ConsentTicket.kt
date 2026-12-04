package org.michimusic.player

import java.util.concurrent.atomic.AtomicBoolean

/** A displayed offer is not a renderer permit. It expires and cannot be replayed. */
internal class Wave2Tier2ConsentTicket(private val issuedAt: Long) {
    private val consumed = AtomicBoolean(false)
    fun isFresh(now: Long): Boolean = issuedAt >= 0 && now >= issuedAt && now - issuedAt <= 30_000L
    fun consume(now: Long): Boolean = isFresh(now) && consumed.compareAndSet(false, true)
}
