package org.michimusic.mobile.playback

/** Ephemeral UI effect with a live postcondition; no retained history or wire claim. */
internal data class UI9SpecializedFeedbackEvent(val ticket: UI9FeedbackTicket,
    val feedback: UI9ResultFeedback, val proof: () -> Boolean) {
    fun current(authority: UI9FeedbackAuthority): Boolean = authority.current(ticket) &&
        (try { proof() } catch (_: RuntimeException) { false }) && authority.current(ticket)
}

/** Legacy hosts may repeat IDs or omit queue identity. In those cases the outcome
 * remains accepted/unverified; equality of a status or a transport ACK is not evidence. */
internal fun <T> ui9ObservedQueueEdit(before: List<T>, expected: List<T>?, observed: List<T>?,
    beforeQueueId: String?, afterQueueId: String?): Boolean =
    expected != null && observed != null && before != expected &&
        !beforeQueueId.isNullOrBlank() && beforeQueueId == afterQueueId &&
        before.distinct().size == before.size && expected.distinct().size == expected.size && expected == observed

internal fun ui9QueueEditNotice(result: org.michimusic.player.UI9LocalControlResult): String = when (result) {
    org.michimusic.player.UI9LocalControlResult.CONFIRMED -> "Cambio de cola verificado"
    org.michimusic.player.UI9LocalControlResult.REJECTED -> "Cambio de cola no autorizado"
    org.michimusic.player.UI9LocalControlResult.ACCEPTED -> "Orden enviada; cambio de cola no confirmado"
}
