package org.michimusic.mobile.playback

/** An outcome is a transient UI effect, not a command or a playback receipt.
 * Nothing is replayed across screen/window/lifecycle retirement. */
internal class UI9FeedbackTicket internal constructor()

internal class UI9FeedbackAuthority {
    private var owner: Any? = null
    private var latest: UI9FeedbackTicket? = null

    @Synchronized fun open(candidate: Any) {
        if (owner !== candidate) { owner = candidate; latest = null }
    }
    @Synchronized fun close(candidate: Any) {
        if (owner === candidate) { owner = null; latest = null }
    }
    @Synchronized fun reserve(): UI9FeedbackTicket? {
        latest = if (owner != null) UI9FeedbackTicket() else null
        return latest
    }
    @Synchronized fun reserveFor(candidate: Any): UI9FeedbackTicket? {
        if (owner !== candidate) return null
        return reserve()
    }
    @Synchronized fun retire() { latest = null }
    @Synchronized fun current(ticket: UI9FeedbackTicket?): Boolean =
        owner != null && ticket != null && latest === ticket
    @Synchronized fun consume(ticket: UI9FeedbackTicket?, candidate: Any): Boolean {
        if (owner !== candidate || !current(ticket)) return false
        latest = null
        return true
    }
}

/** Only live command records for the current queue can produce effects. */
internal fun ui9RemoteFeedbackCurrent(event: UI9RemoteFeedbackEvent, currentId: String?,
    epoch: Long, endpoint: String, status: RemoteCommandStatus?, queueIntent: String?): Boolean =
    event.matches(currentId, epoch, endpoint) && event.queueIntent == queueIntent &&
        status == when (event.feedback) {
            UI9ResultFeedback.CONFIRMED -> RemoteCommandStatus.CONFIRMED
            UI9ResultFeedback.REJECTED -> RemoteCommandStatus.REJECTED
        } && event.proof()

/** Pending status is independent from an old success/error notice. */
internal fun ui9TransportNotice(selectionPending: Boolean, handoffPending: Boolean,
    buffering: Boolean, commandPending: Boolean, status: String?): String? = when {
    selectionPending -> "Preparando la canción seleccionada…"
    handoffPending -> "Preparando el destino de reproducción…"
    commandPending -> "Orden en curso; resultado pendiente de verificar"
    buffering -> "Preparando reproducción…"
    else -> status
}

/** Without a current track there is no MiniPlayer to carry the live notice.
 * Show preparation/error only; never manufacture a transport or a song title. */
internal fun ui9EmptyPlaybackNotice(hasTrack: Boolean, remote: Boolean,
    selectionPending: Boolean, error: String?): String? = when {
    hasTrack || remote -> null
    selectionPending -> ui9TransportNotice(true, false, false, false, null)
    else -> error?.takeIf { it.isNotBlank() }
}
