package org.michimusic.player

/**
 * R17: A Media3 decoder-error callback is NOT a user Play gesture.
 * Before automatic skip, and after each reentrant seek/prepare/play, revalidate
 * the exact physical queue occurrences, endpoint, MI handoff and USB latch.
 * A USB output failure may never be transformed into an automatic skip.
 */
internal object Wave2ErrorSkipFence {
    data class Ticket(
        val timelineEpoch: Long,
        val source: UsbHotplugRecoveryIdentity,
        val destination: UsbHotplugRecoveryIdentity,
        val originalIntentGeneration: Long,
    )
    data class Observed(
        val timelineEpoch: Long,
        val current: UsbHotplugRecoveryIdentity?,
        val next: UsbHotplugRecoveryIdentity?,
        val playWhenReady: Boolean,
        val ownerLocalPhone: Boolean,
        val intentPermitsOriginalGeneration: Boolean,
        val usbRecoveryRequired: Boolean,
        val speakerRecoveryPending: Boolean,
        val serviceAlive: Boolean,
        val currentIsCue: Boolean,
    )
    private fun common(ticket: Ticket, observed: Observed): Boolean =
        ticket.timelineEpoch >= 0L && ticket.originalIntentGeneration >= 0L &&
            ticket.timelineEpoch == observed.timelineEpoch &&
            ticket.originalIntentGeneration == ticket.source.intentGeneration &&
            ticket.source.uri?.isNotBlank() == true &&
            ticket.destination.uri?.isNotBlank() == true &&
            observed.playWhenReady &&
            observed.ownerLocalPhone && observed.intentPermitsOriginalGeneration &&
            !observed.usbRecoveryRequired && !observed.speakerRecoveryPending &&
            observed.serviceAlive && !observed.currentIsCue

    fun permitsBefore(ticket: Ticket, observed: Observed): Boolean =
        common(ticket, observed) && ticket.source.remainsTheSame(observed.current) &&
            ticket.destination.remainsTheSame(observed.next) &&
            ticket.destination.queueIndex != ticket.source.queueIndex &&
            ticket.source.itemCount == ticket.destination.itemCount &&
            !ticket.source.mediaId.contains("cue-v1-") &&
            !ticket.destination.mediaId.contains("cue-v1-")

    fun permitsAfterSeek(ticket: Ticket, observed: Observed): Boolean =
        common(ticket, observed) && ticket.destination.remainsTheSame(observed.current)
}
