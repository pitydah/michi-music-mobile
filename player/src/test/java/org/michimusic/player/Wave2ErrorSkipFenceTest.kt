package org.michimusic.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R17: a decoder error is not a Play gesture.
 *
 * These are the direct assertions for [Wave2ErrorSkipFence] that criterion
 * PLAY06 was missing: the automatic skip is only permitted when the captured
 * source/destination occurrences, the timeline epoch, the intent generation,
 * the local-phone owner and the service state still agree.  A USB output
 * failure must never become an automatic skip.
 */
class Wave2ErrorSkipFenceTest {

    private fun identity(
        index: Int,
        count: Int = 2,
        mediaId: String = "media-$index",
        uri: String? = "content://track/$index",
        queueEntryId: String? = "entry-$index",
        ownerRevision: Long = 7L,
        intentGeneration: Long = 11L,
    ) = UsbHotplugRecoveryIdentity(
        queueIndex = index,
        itemCount = count,
        mediaId = mediaId,
        queueEntryId = queueEntryId,
        uri = uri,
        clippingStartMs = 0L,
        clippingEndMs = 0L,
        ownerRevision = ownerRevision,
        intentGeneration = intentGeneration,
    )

    private val source = identity(0)
    private val destination = identity(1)

    private fun ticket(
        from: UsbHotplugRecoveryIdentity = source,
        to: UsbHotplugRecoveryIdentity = destination,
        epoch: Long = 3L,
        generation: Long = 11L,
    ) = Wave2ErrorSkipFence.Ticket(epoch, from, to, generation)

    private fun observed(
        current: UsbHotplugRecoveryIdentity? = source,
        next: UsbHotplugRecoveryIdentity? = destination,
        epoch: Long = 3L,
        playWhenReady: Boolean = true,
        ownerLocalPhone: Boolean = true,
        intentPermits: Boolean = true,
        usbRecoveryRequired: Boolean = false,
        speakerRecoveryPending: Boolean = false,
        serviceAlive: Boolean = true,
        currentIsCue: Boolean = false,
    ) = Wave2ErrorSkipFence.Observed(
        timelineEpoch = epoch,
        current = current,
        next = next,
        playWhenReady = playWhenReady,
        ownerLocalPhone = ownerLocalPhone,
        intentPermitsOriginalGeneration = intentPermits,
        usbRecoveryRequired = usbRecoveryRequired,
        speakerRecoveryPending = speakerRecoveryPending,
        serviceAlive = serviceAlive,
        currentIsCue = currentIsCue,
    )

    @Test
    fun aCoherentOccurrenceAndOwnerPermitsTheSkip() {
        assertTrue(Wave2ErrorSkipFence.permitsBefore(ticket(), observed()))
        assertTrue(Wave2ErrorSkipFence.permitsAfterSeek(ticket(), observed(current = destination)))
    }

    @Test
    fun aStaleTimelineEpochCannotAuthorizeASkip() {
        assertFalse(Wave2ErrorSkipFence.permitsBefore(ticket(), observed(epoch = 4L)))
        assertFalse(Wave2ErrorSkipFence.permitsAfterSeek(ticket(), observed(epoch = 4L)))
    }

    @Test
    fun aChangedIntentGenerationCannotAuthorizeASkip() {
        assertFalse(Wave2ErrorSkipFence.permitsBefore(ticket(generation = 12L), observed()))
        assertFalse(Wave2ErrorSkipFence.permitsBefore(ticket(), observed(intentPermits = false)))
    }

    @Test
    fun anOwnerThatIsNotTheLocalPhoneCannotAuthorizeASkip() {
        assertFalse(Wave2ErrorSkipFence.permitsBefore(ticket(), observed(ownerLocalPhone = false)))
    }

    @Test
    fun aPausedOrDeadServiceCannotAuthorizeASkip() {
        assertFalse(Wave2ErrorSkipFence.permitsBefore(ticket(), observed(playWhenReady = false)))
        assertFalse(Wave2ErrorSkipFence.permitsBefore(ticket(), observed(serviceAlive = false)))
    }

    @Test
    fun usbOrSpeakerRecoveryNeverTurnsAnErrorIntoASkip() {
        assertFalse(Wave2ErrorSkipFence.permitsBefore(ticket(), observed(usbRecoveryRequired = true)))
        assertFalse(Wave2ErrorSkipFence.permitsBefore(
            ticket(), observed(speakerRecoveryPending = true)))
        assertFalse(Wave2ErrorSkipFence.permitsAfterSeek(
            ticket(), observed(current = destination, usbRecoveryRequired = true)))
    }

    @Test
    fun aCueOccurrenceNeverSkipsIntoTheNextItem() {
        val cue = identity(0, mediaId = "cue-v1-abc")
        assertFalse(Wave2ErrorSkipFence.permitsBefore(ticket(from = cue), observed(current = cue)))
        assertFalse(Wave2ErrorSkipFence.permitsBefore(ticket(), observed(currentIsCue = true)))
    }

    @Test
    fun aChangedQueueOccurrenceCannotAuthorizeASkip() {
        assertFalse(Wave2ErrorSkipFence.permitsBefore(
            ticket(), observed(current = identity(1), next = destination)))
        assertFalse(Wave2ErrorSkipFence.permitsBefore(
            ticket(), observed(current = source, next = identity(0))))
        assertFalse(Wave2ErrorSkipFence.permitsBefore(
            ticket(to = identity(1, count = 3)), observed(next = identity(1, count = 3))))
    }

    @Test
    fun aMissingUriCannotAuthorizeASkip() {
        assertFalse(Wave2ErrorSkipFence.permitsBefore(
            ticket(from = identity(0, uri = null)), observed()))
        assertFalse(Wave2ErrorSkipFence.permitsBefore(
            ticket(to = identity(1, uri = null)), observed()))
    }

    @Test
    fun afterTheSeekOnlyTheCapturedDestinationIsAccepted() {
        assertFalse(Wave2ErrorSkipFence.permitsAfterSeek(ticket(), observed(current = source)))
        assertFalse(Wave2ErrorSkipFence.permitsAfterSeek(ticket(), observed(current = null)))
        assertTrue(Wave2ErrorSkipFence.permitsAfterSeek(ticket(), observed(current = destination)))
    }
}
