package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.player.ManualStallPlaybackIdentity
import org.michimusic.player.ManualStallRetryDecision
import org.michimusic.player.PlayCommandOrigin
import org.michimusic.player.Wave2ManualStallRetryPolicy

class Wave2R275PlayerPoliciesTest {

    private fun localIdentity(queueGen: Long = 1L, ownerRev: Long = 2L, routeGen: Long = 3L, usbRecovery: Boolean = false) =
        ManualStallPlaybackIdentity(
            mediaId = "song/42", queueEntryId = "entry-42", uri = "content://doc/42",
            queueIndex = 0, queueGeneration = queueGen, ownerEndpointId = "local_phone",
            ownerIsLocal = true, ownerRevision = ownerRev, intentGeneration = 7L,
            intentPermitted = true, hasPendingHandoff = false, routeGeneration = routeGen,
            routeDeviceId = 10, isUsbRecoveryRequired = usbRecovery,
        )

    @Test fun manualStallRetryAllowsOneShotHumanPlayAndRejectsAutomaticOrSecondAttempt() {
        val id = localIdentity()
        val ticket = Wave2ManualStallRetryPolicy.issueTicket(id, 10_000L)
        assertNotNull(ticket)

        val (autoDecision, stillTicket) = Wave2ManualStallRetryPolicy.evaluateManualPlay(
            ticket, PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK, id, 12_000L,
        )
        assertEquals(ManualStallRetryDecision.REJECT_NON_HUMAN_OR_UNAUTHORIZED_ORIGIN, autoDecision)

        val (okDecision, consumed) = Wave2ManualStallRetryPolicy.evaluateManualPlay(
            stillTicket, PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON, id, 12_500L,
        )
        assertEquals(ManualStallRetryDecision.ALLOW_ONE_SHOT_RETRY, okDecision)
        assertTrue(consumed?.consumed == true)

        val (secondDecision, _) = Wave2ManualStallRetryPolicy.evaluateManualPlay(
            consumed, PlayCommandOrigin.IN_APP_UI_BUTTON, id, 13_000L,
        )
        assertEquals(ManualStallRetryDecision.REJECT_ALREADY_CONSUMED, secondDecision)
    }

    @Test fun manualStallRetryRevokesOnQueueSwapOwnerChangeExpiryOrUsbRecovery() {
        val id = localIdentity()
        val ticket = Wave2ManualStallRetryPolicy.issueTicket(id, 10_000L)
        assertEquals(
            ManualStallRetryDecision.REJECT_IDENTITY_OR_ROUTE_CHANGED,
            Wave2ManualStallRetryPolicy.evaluateManualPlay(ticket, PlayCommandOrigin.IN_APP_UI_BUTTON, localIdentity(queueGen = 2L), 11_000L).first,
        )
        assertEquals(
            ManualStallRetryDecision.REJECT_TICKET_EXPIRED_OR_CLOCK_REGRESSED,
            Wave2ManualStallRetryPolicy.evaluateManualPlay(ticket, PlayCommandOrigin.IN_APP_UI_BUTTON, id, 45_000L).first,
        )
        assertEquals(
            ManualStallRetryDecision.REJECT_USB_RECOVERY_OR_NON_LOCAL_OWNER,
            Wave2ManualStallRetryPolicy.evaluateManualPlay(ticket, PlayCommandOrigin.IN_APP_UI_BUTTON, localIdentity(usbRecovery = true), 11_000L).first,
        )
        assertFalse(Wave2ManualStallRetryPolicy.stepStillAuthorized(id, localIdentity(routeGen = 4L)))
    }

    @Test fun tier2LifecycleClearsHalExcludesRateAndPausesSafelyWithoutAutoplay() {
        val fail = Wave2Tier2MixerLifecyclePolicy.onLifecycleEvent(
            Tier2LifecycleEvent.AUDIOTRACK_STATE_UNINITIALIZED, tier2WasConfirmedActive = true, isUsbDetaching = false,
        )
        assertEquals(Tier2PostAction.SAFE_PAUSED_CLEAR_HAL_AND_EXCLUDE_RATE, fail.action)
        assertTrue(fail.mustClearPreferredMixerAttributes && fail.mustPauseWithoutAutoplay && fail.excludeRateInTier2Only)

        val listenerRevoked = Wave2Tier2MixerLifecyclePolicy.onLifecycleEvent(
            Tier2LifecycleEvent.PREFERRED_MIXER_LISTENER_REVOKED, tier2WasConfirmedActive = true, isUsbDetaching = false,
        )
        assertEquals(Tier2PostAction.REVOKE_EVIDENCE_ONLY_NO_AUTO_RESTART, listenerRevoked.action)
        assertFalse(listenerRevoked.mustPauseWithoutAutoplay)
        assertTrue(Wave2Tier2MixerLifecyclePolicy.evaluateAudioSafety(false).requiresFullScaleVolumeWarning)
    }

    @Test fun bluetoothTruthPolicyHandlesNonStickyLdac1003AndNeverClaimsLossless() {
        val noEvent = Wave2BluetoothCodecTruthPolicy.evaluate(35, true, 5L, true, null)
        assertEquals(BtCodecTruthState.UNAVAILABLE_NO_EVENT_NON_STICKY, noEvent.state)
        assertEquals("DESCONOCIDO", noEvent.codecLabel)

        val ldac1003 = Wave2BluetoothCodecTruthPolicy.evaluate(
            35, true, 5L, true,
            BtPublicBroadcastSample(5L, Wave2BluetoothCodecTruthPolicy.SOURCE_CODEC_TYPE_LDAC, null, 96_000, 24, 1003L),
        )
        assertEquals(BtCodecTruthState.NEGOTIATION_EVENT_RECEIVED, ldac1003.state)
        assertTrue(ldac1003.ldacQualityNote.orEmpty().contains("ambiguo"))
        assertFalse(ldac1003.canClaimLosslessBadge)
        assertFalse(ldac1003.timestampIsPhysicalNegotiationTime)

        val aptxLossless = Wave2BluetoothCodecTruthPolicy.evaluate(
            35, true, 5L, true,
            BtPublicBroadcastSample(5L, 99, "aptX Lossless", 44_100, 16, 0L),
        )
        assertFalse(aptxLossless.canClaimLosslessBadge)
    }

    @Test fun codecErrorPolicySeparatesUnsupportedAiffVariantFromCorruptedFile() {
        val variant = Wave2CodecFormatErrorPolicy.classify("Unsupported AIFF-C compression: fl32")
        assertEquals(CodecPlaybackErrorCategory.UNSUPPORTED_FORMAT_VARIANT, variant.category)
        assertFalse(variant.allowAutoSkipWithoutUserAction)

        val truncated = Wave2CodecFormatErrorPolicy.classify("Truncated FORM header before EOF")
        assertEquals(CodecPlaybackErrorCategory.MALFORMED_OR_TRUNCATED_CONTAINER, truncated.category)
    }

    @Test fun alacCookieValidatorValidatesRaw24AndFullbox36AndRejectsBlindTruncation() {
        val raw24 = ByteArray(24)
        raw24[2] = 0x10; raw24[3] = 0x00 // frameLength = 4096
        raw24[4] = 0 // compatibleVersion = 0
        raw24[5] = 24 // bitDepth = 24
        raw24[9] = 2 // channels = 2
        raw24[21] = 0x01; raw24[22] = 0x77; raw24[23] = 0x00 // sampleRate = 96000

        val okRaw = Wave2AlacMagicCookieValidator.extractAndValidate(raw24)
        assertNotNull(okRaw)
        assertEquals(96_000, okRaw?.sampleRateHz)
        assertFalse(okRaw?.wasWrappedInFullbox == true)

        val fullbox36 = ByteArray(36)
        fullbox36[3] = 36
        fullbox36[4] = 'a'.code.toByte(); fullbox36[5] = 'l'.code.toByte()
        fullbox36[6] = 'a'.code.toByte(); fullbox36[7] = 'c'.code.toByte()
        System.arraycopy(raw24, 0, fullbox36, 12, 24)
        val okBox = Wave2AlacMagicCookieValidator.extractAndValidate(fullbox36)
        assertNotNull(okBox)
        assertTrue(okBox?.wasWrappedInFullbox == true)

        assertNull(Wave2AlacMagicCookieValidator.extractAndValidate(ByteArray(30))) // Rechaza truncamiento ciego
    }

    @Test fun opraAttributionRequiresProfileAuthorAndLicenseAssets() {
        val attr = Wave2OpraAttributionPolicy.buildForProfile("HD 650", "oratory1990", "Harman Target", "https://example.org/eq")
        assertNotNull(attr)
        assertTrue(attr!!.primaryAuthorCredit.contains("oratory1990"))
        assertFalse(Wave2OpraAttributionPolicy.hasRequiredLicenseAssets(setOf("licenses/OPRA-ATTRIBUTION.txt")))
        assertTrue(Wave2OpraAttributionPolicy.hasRequiredLicenseAssets(Wave2OpraAttributionPolicy.REQUIRED_LICENSE_ASSETS.toSet()))
    }
}
