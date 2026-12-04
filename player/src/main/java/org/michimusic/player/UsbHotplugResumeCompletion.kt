package org.michimusic.player

/**
 * R16: a successful Media3 prepare()/speaker preference is NOT permission
 * to play if the queue/owner/device changed before the final user Play.
 *
 * Used AFTER the pending speaker request is consumed, so it deliberately
 * never tests speakerRecoveryPendingDeviceId == expectedSpeaker. The actual
 * AudioTrack route must still be observed separately by Signal Truth.
 */
internal object UsbHotplugResumeCompletion {
    data class Expected(
        val queueGeneration: Long,
        val speakerId: Int,
        val track: UsbHotplugRecoveryIdentity,
        val routeGeneration: Long,
        val cancellationGeneration: Long,
    )

    data class Observed(
        val queueGeneration: Long,
        val pendingSpeakerId: Int?,
        val authorizedSpeakerId: Int?,
        val recoveryRequired: Boolean,
        val nativeSpeakerMatches: Boolean,
        val outputIsLocalPhone: Boolean,
        val playbackIntentPermitsOriginalGeneration: Boolean,
        val track: UsbHotplugRecoveryIdentity?,
        val controllerReleased: Boolean,
        val routeGeneration: Long,
        val cancellationGeneration: Long,
    )

    fun requireFreshPlayAfterFocusLoss(localOwner: Boolean, sensitiveUsbOrRecovery: Boolean,
        exclusiveRevoked: Boolean, focusLost: Boolean): Boolean =
        localOwner && focusLost && (sensitiveUsbOrRecovery || exclusiveRevoked)

    fun permits(expected: Expected, observed: Observed): Boolean =
        expected.queueGeneration >= 0L && expected.speakerId >= 0 &&
            observed.queueGeneration == expected.queueGeneration &&
            expected.routeGeneration >= 0L && expected.cancellationGeneration >= 0L &&
            observed.routeGeneration == expected.routeGeneration &&
            observed.cancellationGeneration == expected.cancellationGeneration &&
            observed.pendingSpeakerId == null &&
            observed.authorizedSpeakerId == expected.speakerId &&
            !observed.recoveryRequired && observed.nativeSpeakerMatches &&
            observed.outputIsLocalPhone &&
            observed.playbackIntentPermitsOriginalGeneration &&
            !observed.controllerReleased &&
            expected.track.remainsTheSame(observed.track)
}
