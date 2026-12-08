package org.michimusic.mobile.playback

internal enum class UI9ResultFeedback { CONFIRMED, REJECTED }

/** Accepted, pending and ambiguous transport failures are not success/failure evidence. */
internal fun ui9RemoteResultFeedback(status: RemoteCommandStatus, definiteRejection: Boolean): UI9ResultFeedback? =
    when {
        status == RemoteCommandStatus.CONFIRMED -> UI9ResultFeedback.CONFIRMED
        status == RemoteCommandStatus.REJECTED && definiteRejection -> UI9ResultFeedback.REJECTED
        else -> null
    }

internal data class UI9RemoteFeedbackEvent(val commandId: String, val epoch: Long, val endpointId: String,
                                          val feedback: UI9ResultFeedback,
                                          val ticket: UI9FeedbackTicket? = null, val queueIntent: String? = null,
                                          val proof: () -> Boolean = { true }) {
    fun matches(currentId: String?, currentEpoch: Long, currentEndpoint: String): Boolean =
        commandId == currentId && epoch == currentEpoch && endpointId == currentEndpoint
}

internal data class UI9LocalModeFeedbackEvent(val sequence: Long, val target: UI9TransportTarget,
    val queueIntent: String?, val repeat: Boolean, val observedValue: Int?, val feedback: UI9ResultFeedback,
    val playIntent: Boolean = false, val ticket: UI9FeedbackTicket? = null, val relative: Boolean = false)

internal data class UI9SelectionFeedbackEvent(val intent: UI9QueueLaunchStamp, val ticket: UI9FeedbackTicket,
    val feedback: UI9ResultFeedback, val proof: () -> Boolean)

internal fun ui9SelectionFeedbackCurrent(event: UI9SelectionFeedbackEvent, operation: String?,
    epoch: Long, endpoint: String): Boolean = event.intent.matches(operation, epoch, endpoint) && event.proof()
