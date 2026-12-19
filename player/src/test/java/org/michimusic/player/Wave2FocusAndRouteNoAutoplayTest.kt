package org.michimusic.player

import android.media.AudioDeviceInfo
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PLAY08: focus recovery and the full output route never autoplay on any change.
 *
 * Direct assertions over the production predicates used by the reachable
 * consumer chain:
 *  - PlayerController.onPlaybackSuppressionReasonChanged / onPlayWhenReadyChanged
 *    -> onSensitiveOutputFocusLoss -> UsbHotplugResumeCompletion
 *       .requireFreshPlayAfterFocusLoss, which arms the gesture latch and pauses.
 *  - PlayerController.onAuthorizedSensitivePlayResult -> UsbHotplugResumeCompletion
 *    .permits, the last gate before the authorized Play is dispatched.
 *  - UsbDacManager.tryRecoverToSpeaker -> UsbHotplugResumePolicy.safePhoneSpeaker /
 *    nativeSpeakerMatches, so a route change cannot pick a second DAC or start
 *    playback without a fresh Play.
 *
 * A focus gain, an automatic route callback or any identity/epoch change between
 * the user gesture and the commit must revoke the pending Play instead of
 * manufacturing one.
 */
class Wave2FocusAndRouteNoAutoplayTest {
    private val occurrence = UsbHotplugRecoveryIdentity(
        queueIndex = 2,
        itemCount = 4,
        mediaId = "song/c",
        queueEntryId = "row-c",
        uri = "content://music/c",
        clippingStartMs = 0L,
        clippingEndMs = 70_000L,
        ownerRevision = 8L,
        intentGeneration = 22L,
    )

    private fun expected() = UsbHotplugResumeCompletion.Expected(
        queueGeneration = 31L,
        speakerId = 42,
        track = occurrence,
        routeGeneration = 17L,
        cancellationGeneration = 9L,
    )

    private fun observed() = UsbHotplugResumeCompletion.Observed(
        queueGeneration = 31L,
        pendingSpeakerId = null,
        authorizedSpeakerId = 42,
        recoveryRequired = false,
        nativeSpeakerMatches = true,
        outputIsLocalPhone = true,
        playbackIntentPermitsOriginalGeneration = true,
        track = occurrence,
        controllerReleased = false,
        routeGeneration = 17L,
        cancellationGeneration = 9L,
    )

    @Test
    fun focusLossOnlyTransfersToAFreshPlayForTheLocalSensitiveOwner() {
        for (local in BOOLEANS) for (usb in BOOLEANS) for (exclusive in BOOLEANS) for (loss in BOOLEANS) {
            assertEquals(
                "local=$local usb=$usb exclusive=$exclusive loss=$loss",
                local && loss && (usb || exclusive),
                UsbHotplugResumeCompletion.requireFreshPlayAfterFocusLoss(local, usb, exclusive, loss),
            )
        }
    }

    @Test
    fun focusGainNeverManufacturesAPlayGesture() {
        for (local in BOOLEANS) for (usb in BOOLEANS) for (exclusive in BOOLEANS) {
            assertFalse(
                "focus gain local=$local usb=$usb exclusive=$exclusive",
                UsbHotplugResumeCompletion.requireFreshPlayAfterFocusLoss(local, usb, exclusive, false),
            )
        }
    }

    @Test
    fun everyRouteOrOccurrenceChangeRevokesThePendingPlay() {
        val before = observed()
        assertTrue(UsbHotplugResumeCompletion.permits(expected(), before))

        val changes = listOf(
            "queue replaced" to before.copy(queueGeneration = 32L),
            "speaker request still pending" to before.copy(pendingSpeakerId = 42),
            "speaker authority absent" to before.copy(authorizedSpeakerId = null),
            "different speaker" to before.copy(authorizedSpeakerId = 43),
            "detach recovery latch" to before.copy(recoveryRequired = true),
            "native route mismatch" to before.copy(nativeSpeakerMatches = false),
            "remote handoff" to before.copy(outputIsLocalPhone = false),
            "playback intent fence closed" to before.copy(playbackIntentPermitsOriginalGeneration = false),
            "controller released" to before.copy(controllerReleased = true),
            "route topology changed" to before.copy(routeGeneration = 18L),
            "focus loss or pause cancelled the gesture" to before.copy(cancellationGeneration = 10L),
            "media missing" to before.copy(track = null),
            "track replaced" to before.copy(track = occurrence.copy(mediaId = "song/d")),
            "same id other occurrence" to before.copy(track = occurrence.copy(queueEntryId = "row-d")),
            "physical source replaced" to before.copy(track = occurrence.copy(uri = "content://music/d")),
            "owner revision changed" to before.copy(track = occurrence.copy(ownerRevision = 9L)),
            "intent generation changed" to before.copy(track = occurrence.copy(intentGeneration = 23L)),
            "clip changed" to before.copy(track = occurrence.copy(clippingEndMs = 69_000L)),
        )
        for ((label, observation) in changes) {
            assertFalse(label, UsbHotplugResumeCompletion.permits(expected(), observation))
        }

        assertFalse(
            "negative queue generation",
            UsbHotplugResumeCompletion.permits(expected().copy(queueGeneration = -1L), before),
        )
        assertFalse(
            "negative speaker id",
            UsbHotplugResumeCompletion.permits(expected().copy(speakerId = -1), before),
        )
        assertFalse(
            "negative route epoch",
            UsbHotplugResumeCompletion.permits(
                expected().copy(routeGeneration = -1L),
                before.copy(routeGeneration = -1L),
            ),
        )
        assertFalse(
            "negative cancellation epoch",
            UsbHotplugResumeCompletion.permits(
                expected().copy(cancellationGeneration = -1L),
                before.copy(cancellationGeneration = -1L),
            ),
        )
    }

    @Test
    fun aReentrantRevocationAfterThePlayCancelsTheCommit() {
        assertTrue(UsbHotplugResumeCompletion.permits(expected(), observed()))
        val revoked = observed().copy(authorizedSpeakerId = null, recoveryRequired = true)
        assertFalse(UsbHotplugResumeCompletion.permits(expected(), revoked))
    }

    @Test
    fun onlyExplicitHumanPlayOriginsAuthorizeSpeakerRecoveryAfterUsbDetach() {
        val allowed = setOf(
            PlayCommandOrigin.IN_APP_UI_BUTTON,
            PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON,
            PlayCommandOrigin.WIRED_OR_BT_HEADSET_KEY,
        )
        for (origin in PlayCommandOrigin.entries) {
            assertEquals(origin in allowed,
                UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
                    origin, isLocalPhoneOwner = true, hasPendingHandoff = false))
            assertFalse(UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
                origin, isLocalPhoneOwner = false, hasPendingHandoff = false))
            assertFalse(UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
                origin, isLocalPhoneOwner = true, hasPendingHandoff = true))
        }
    }

    @Test
    fun routeRecoveryRequiresTheNativeSpeakerAndAFreshPlay() {
        val speakerId = 7
        assertTrue(UsbHotplugResumePolicy.blockUnapprovedPlay(recoveryRequired = true, playWhenReady = true))
        assertFalse(UsbHotplugResumePolicy.blockUnapprovedPlay(recoveryRequired = true, playWhenReady = false))
        assertFalse(UsbHotplugResumePolicy.blockUnapprovedPlay(recoveryRequired = false, playWhenReady = true))

        assertFalse(UsbHotplugResumePolicy.nativeSpeakerMatches(speakerId, speakerId, AudioDeviceInfo.TYPE_USB_DEVICE))
        assertFalse(UsbHotplugResumePolicy.nativeSpeakerMatches(speakerId, speakerId + 1, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        assertFalse(UsbHotplugResumePolicy.nativeSpeakerMatches(null, speakerId, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        assertTrue(UsbHotplugResumePolicy.nativeSpeakerMatches(speakerId, speakerId, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))

        val dac = OutputDescriptor(100, "DAC", AudioDeviceInfo.TYPE_USB_DEVICE)
        val speaker = OutputDescriptor(speakerId, "Phone speaker", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        assertEquals(speaker, UsbHotplugResumePolicy.safePhoneSpeaker(listOf(dac, speaker)))
        assertNull(UsbHotplugResumePolicy.safePhoneSpeaker(listOf(dac)))

        assertTrue(UsbHotplugResumePolicy.needsPrepare(Player.STATE_IDLE, 1))
        assertFalse(UsbHotplugResumePolicy.needsPrepare(Player.STATE_IDLE, 0))
        assertFalse(UsbHotplugResumePolicy.needsPrepare(Player.STATE_READY, 1))
    }

    private companion object {
        val BOOLEANS = listOf(false, true)
    }
}
