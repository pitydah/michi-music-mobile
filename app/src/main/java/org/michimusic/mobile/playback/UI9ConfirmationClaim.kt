package org.michimusic.mobile.playback

import kotlinx.coroutines.flow.MutableStateFlow

/** Consume exactly the displayed confirmation; a replacement must remain pending. */
internal fun <T : Any> ui9ClaimConfirmation(
    pending: MutableStateFlow<T?>,
    expectedTicketId: String,
    ticketId: (T) -> String,
): T? {
    val shown = pending.value ?: return null
    if (ticketId(shown) != expectedTicketId) return null
    return shown.takeIf { pending.compareAndSet(shown, null) }
}

/** UI callbacks capture the actual displayed proposal, not just a reusable string. */
internal fun <T : Any> ui9ClaimDisplayedConfirmation(pending: MutableStateFlow<T?>, expected: T): T? {
    if (pending.value !== expected) return null
    return expected.takeIf { pending.compareAndSet(expected, null) }
}

/** Cleanup and cancellation must consume the actual issued ticket, not a string. */
internal fun <T : Any, K : Any> ui9ClaimTicketConfirmation(pending: MutableStateFlow<T?>,
    expected: K, ticket: (T) -> K): T? {
    val shown = pending.value ?: return null
    if (ticket(shown) !== expected) return null
    return ui9ClaimDisplayedConfirmation(pending, shown)
}

/** Single in-memory binding for the currently issued host confirmation. Main-owned. */
internal class UI9ConfirmationBinding<T : Any> {
    private var ticket: T? = null
    private var connection: Any? = null

    fun issue(ticket: T, connection: Any) {
        this.ticket = ticket
        this.connection = connection
    }

    fun matches(expected: T, liveConnection: Any?): Boolean =
        ticket === expected && connection != null && connection === liveConnection

    fun retainOnly(expected: T?) { if (ticket !== expected) clear() }
    fun retire(expected: T) { if (ticket === expected) clear() }
    fun clear() { ticket = null; connection = null }
}
