package org.michimusic.player

/** Main-looper-only speculative lookup cache; not a renderer grant. A ticket
 * is unique even when the same queue occurrence is requested again. */
internal class Wave2PreparedGainCache<K : Any, V : Any>(private val maxAgeMs: Long = 30_000L) {
    class Ticket<K : Any> internal constructor(val key: K)
    private var active: Ticket<K>? = null
    private var value: V? = null
    private var completedAt = -1L
    fun begin(key: K): Ticket<K> = Ticket(key).also { active = it; value = null; completedAt = -1L }
    fun clear() { active = null; value = null; completedAt = -1L }
    fun publish(ticket: Ticket<K>, result: V?, now: Long): Boolean {
        if (active !== ticket || completedAt >= 0L || now < 0L) return false
        value = result; completedAt = now
        return true
    }
    fun isPending(key: K): Boolean = active?.key == key && completedAt < 0L
    fun isFresh(key: K, now: Long): Boolean = active?.key == key && completedAt >= 0L &&
        now >= completedAt && now - completedAt <= maxAgeMs
    fun consume(key: K?, now: Long): V? {
        val result = if (key != null && isFresh(key, now)) value else null
        clear()
        return result
    }
}
