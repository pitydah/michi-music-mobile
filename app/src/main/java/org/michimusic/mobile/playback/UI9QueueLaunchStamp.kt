package org.michimusic.mobile.playback

/** A queued coroutine cannot acquire a new destination or become a newer user intent. */
internal data class UI9QueueLaunchStamp(val operationId: String, val epoch: Long, val endpointId: String,
    val feedbackTicket: UI9FeedbackTicket? = null, val remoteCommandGeneration: Long? = null) {
    fun remoteCurrent(generation: Long): Boolean = remoteCommandGeneration == generation

    fun matches(activeOperation: String?, activeEpoch: Long, activeEndpoint: String): Boolean =
        operationId == activeOperation && epoch == activeEpoch && endpointId == activeEndpoint
}
