package org.michimusic.core.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalTruthEvidenceTest {
    private val epoch = SignalTruthEpoch(
        playbackSessionId = "session-X", trackGeneration = 7L,
        decoderGeneration = 5L, audioTrackGeneration = 9L,
        routeGeneration = 11L, endpointId = "local_phone", mediaEpoch = 21L,
        sourceId = "library-one", queueEntryId = "entry-123",
        rtpSenderGeneration = 3L, rtpSsrc = 33033L, transportSessionId = "rtp-session-A",
    )
    private fun receipt(
        stage: SignalTruthEvidenceStage = SignalTruthEvidenceStage.PCM_PROCESSOR,
        authority: EvidenceAuthority = EvidenceAuthority.PCM_PROCESSOR,
        state: EvidenceState = EvidenceState.OBSERVED,
        e: SignalTruthEpoch = epoch,
        observed: Long? = 100L,
        expires: Long? = 200L,
    ) = SignalTruthReceipt(e, stage, authority, state, observed, expires, "PCM 48 kHz")
    private fun verdict(r: SignalTruthReceipt, current: SignalTruthEpoch = epoch, now: Long = 150L): SignalTruthEvidenceVerdict =
        SignalTruthEvidencePolicy.evaluate(r, current, now)

    @Test fun validPcmReceiptIsObservedUntilExpiration() {
        assertEquals(SignalTruthEvidenceVerdict.ACCEPTED, verdict(receipt()))
        assertTrue(SignalTruthEvidencePolicy.isObserved(receipt(), epoch, 150L))
        assertEquals(SignalTruthEvidenceVerdict.STALE, verdict(receipt(), now = 200L))
        assertFalse(SignalTruthEvidencePolicy.isObserved(receipt(), epoch, 200L))
    }

    @Test fun sameCatalogTrackAcrossAtoBtoARequiresQueueAndMediaEpoch() {
        assertEquals(SignalTruthEvidenceVerdict.WRONG_OWNER,
            verdict(receipt(), epoch.copy(queueEntryId = "second-instance")))
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH,
            verdict(receipt(), epoch.copy(mediaEpoch = 23L)))
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH,
            verdict(receipt(), epoch.copy(trackGeneration = 9L)))
    }

    @Test fun differentLibrarySourceAndEndpointCannotBorrowLocalPcm() {
        assertEquals(SignalTruthEvidenceVerdict.WRONG_OWNER, verdict(receipt(), epoch.copy(sourceId = "library-two")))
        assertEquals(SignalTruthEvidenceVerdict.WRONG_OWNER, verdict(receipt(), epoch.copy(endpointId = "remote-host")))
        assertEquals(SignalTruthEvidenceVerdict.WRONG_OWNER, verdict(receipt(), epoch.copy(playbackSessionId = "session-Y")))
    }

    @Test fun decoderRecreationInvalidatesPcmButNotCurrentSourceDeclaration() {
        val other = epoch.copy(decoderGeneration = 6L)
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH, verdict(receipt(), other))
        assertEquals(SignalTruthEvidenceVerdict.ACCEPTED,
            verdict(receipt(SignalTruthEvidenceStage.SOURCE, EvidenceAuthority.FILE_METADATA, EvidenceState.DECLARED), other))
    }

    @Test fun routeChangeInvalidatesAudioTrackButNotSourceMetadata() {
        val output = receipt(SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK, EvidenceAuthority.AUDIOTRACK_EVENT)
        val changed = epoch.copy(routeGeneration = 12L)
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH, verdict(output, changed))
        assertEquals(SignalTruthEvidenceVerdict.ACCEPTED,
            verdict(receipt(SignalTruthEvidenceStage.SOURCE, EvidenceAuthority.FILE_METADATA, EvidenceState.DECLARED), changed))
    }

    @Test fun staleAudioTrackGenerationIsRejected() {
        val output = receipt(SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK, EvidenceAuthority.AUDIOTRACK_EVENT)
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH,
            verdict(output, epoch.copy(audioTrackGeneration = 10L)))
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH,
            verdict(output.copy(epoch = epoch.copy(audioTrackGeneration = 0L))))
    }

    @Test fun senderRestartOrSsrcChangeRevokesOldTransportEvidence() {
        val sent = receipt(SignalTruthEvidenceStage.RTP_SENDER, EvidenceAuthority.RTP_SENDER)
        assertEquals(SignalTruthEvidenceVerdict.ACCEPTED, verdict(sent))
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH,
            verdict(sent, epoch.copy(rtpSenderGeneration = 4L)))
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH,
            verdict(sent, epoch.copy(rtpSsrc = 5588L)))
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH,
            verdict(sent, epoch.copy(transportSessionId = "rtp-session-B")))
    }

    @Test fun transportWithoutLeaseCannotClaimPacketDelivery() {
        val sent = receipt(SignalTruthEvidenceStage.RTP_SENDER, EvidenceAuthority.RTP_SENDER)
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH,
            verdict(sent.copy(epoch = epoch.copy(rtpSenderGeneration = 0L))))
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH,
            verdict(sent.copy(epoch = epoch.copy(rtpSsrc = null))))
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH,
            verdict(sent.copy(epoch = epoch.copy(transportSessionId = null))))
    }

    @Test fun senderCannotImpersonateReceiverReceipt() {
        val disguised = receipt(SignalTruthEvidenceStage.RTP_RECEIVER, EvidenceAuthority.RTP_SENDER)
        assertEquals(SignalTruthEvidenceVerdict.WRONG_AUTHORITY, verdict(disguised))
        val receiver = receipt(SignalTruthEvidenceStage.RTP_RECEIVER, EvidenceAuthority.RTP_RECEIVER)
        assertEquals(SignalTruthEvidenceVerdict.UNTRUSTED_RECEIVER, verdict(receiver))
        // No caller-supplied Boolean can transform UDP sending into authenticated delivery.
        assertEquals(SignalTruthEvidenceVerdict.UNTRUSTED_RECEIVER,
            SignalTruthEvidencePolicy.evaluate(receiver, epoch, 150L))
    }

    @Test fun senderObservationDoesNotEstablishReceiverDelivery() {
        val sent = receipt(SignalTruthEvidenceStage.RTP_SENDER, EvidenceAuthority.RTP_SENDER)
        assertTrue(SignalTruthEvidencePolicy.isObserved(sent, epoch, 150L))
        assertFalse(SignalTruthEvidencePolicy.isObserved(
            receipt(SignalTruthEvidenceStage.RTP_RECEIVER, EvidenceAuthority.RTP_RECEIVER), epoch, 150L))
    }

    @Test fun remoteSelfReportCannotMasqueradeAsPhysicalObservation() {
        val selfReport = receipt(SignalTruthEvidenceStage.REMOTE_SELF_REPORT,
            EvidenceAuthority.REMOTE_SELF_REPORT, EvidenceState.OBSERVED)
        assertEquals(SignalTruthEvidenceVerdict.INVALID_CONTRACT, verdict(selfReport))
        assertEquals(SignalTruthEvidenceVerdict.ACCEPTED,
            verdict(selfReport.copy(state = EvidenceState.DECLARED)))
    }

    @Test fun noObservedClaimWithoutOwnMonotonicReceiptAndTtl() {
        assertEquals(SignalTruthEvidenceVerdict.INVALID_TIME, verdict(receipt(observed = null)))
        assertEquals(SignalTruthEvidenceVerdict.INVALID_TIME, verdict(receipt(expires = null)))
        assertEquals(SignalTruthEvidenceVerdict.INVALID_TIME, verdict(receipt(observed = 151L)))
        assertEquals(SignalTruthEvidenceVerdict.INVALID_TIME, verdict(receipt(observed = 170L, expires = 169L), now = 180L))
    }

    @Test fun configuredAndDeclaredDoNotBecomeObserved() {
        val config = receipt(SignalTruthEvidenceStage.EFFECT_CONFIGURATION,
            EvidenceAuthority.EFFECT_CONFIG, EvidenceState.CONFIGURED, observed = null, expires = null)
        assertEquals(SignalTruthEvidenceVerdict.ACCEPTED, verdict(config))
        assertFalse(SignalTruthEvidencePolicy.isObserved(config, epoch, 150L))
        assertEquals(SignalTruthEvidenceVerdict.ACCEPTED,
            verdict(receipt(SignalTruthEvidenceStage.SOURCE, EvidenceAuthority.FILE_METADATA,
                EvidenceState.DECLARED, observed = null, expires = null)))
    }

    @Test fun unknownAndExplicitStaleAreNotCurrentEvidence() {
        assertEquals(SignalTruthEvidenceVerdict.UNKNOWN, verdict(receipt(state = EvidenceState.UNKNOWN)))
        assertEquals(SignalTruthEvidenceVerdict.STALE, verdict(receipt(state = EvidenceState.STALE)))
    }

    @Test fun missingSourceOrQueueOwnerCannotBeObserved() {
        assertEquals(SignalTruthEvidenceVerdict.INVALID_CONTRACT,
            verdict(receipt(e = epoch.copy(sourceId = null)), epoch.copy(sourceId = null)))
        assertEquals(SignalTruthEvidenceVerdict.INVALID_CONTRACT,
            verdict(receipt(e = epoch.copy(queueEntryId = null)), epoch.copy(queueEntryId = null)))
    }

    @Test fun unknownSchemaAndMissingOwnershipFailClosed() {
        assertEquals(SignalTruthEvidenceVerdict.INVALID_CONTRACT,
            verdict(receipt().copy(schemaVersion = 99)))
        assertEquals(SignalTruthEvidenceVerdict.INVALID_CONTRACT,
            verdict(receipt(e = epoch.copy(schemaVersion = 99))))
        assertEquals(SignalTruthEvidenceVerdict.INVALID_CONTRACT,
            verdict(receipt(), epoch.copy(mediaEpoch = 0L)))
        assertEquals(SignalTruthEvidenceVerdict.INVALID_CONTRACT,
            verdict(receipt(e = epoch.copy(playbackSessionId = " "))))
    }

    @Test fun invalidProducerAuthorityIsNeverPromoted() {
        assertEquals(SignalTruthEvidenceVerdict.WRONG_AUTHORITY,
            verdict(receipt(SignalTruthEvidenceStage.DECODER_INPUT, EvidenceAuthority.FILE_METADATA)))
        assertEquals(SignalTruthEvidenceVerdict.WRONG_AUTHORITY,
            verdict(receipt(SignalTruthEvidenceStage.ANDROID_ROUTE, EvidenceAuthority.RTP_RECEIVER)))
    }

    @Test fun routeChangeDoesNotInheritObservedAndroidRoute() {
        val r = receipt(SignalTruthEvidenceStage.ANDROID_ROUTE, EvidenceAuthority.ANDROID_ROUTE)
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH,
            verdict(r, epoch.copy(routeGeneration = 12L)))
    }

    // R46 KILLCRITIC adversarial regressions: MUST fail under the old policy.
    @Test fun k01EffectConfigurationCannotClaimObservedAudio() {
        val r = receipt(SignalTruthEvidenceStage.EFFECT_CONFIGURATION,
            EvidenceAuthority.EFFECT_CONFIG, EvidenceState.OBSERVED)
        assertEquals(SignalTruthEvidenceVerdict.INVALID_CONTRACT, verdict(r))
        assertFalse(SignalTruthEvidencePolicy.isObserved(r, epoch, 150L))
    }

    @Test fun k02InvalidatedObservedPcmIsImmediatelyStale() {
        for (reason in listOf("ROUTE_DISCONNECTED", "DECODER_RECREATED", "SERVICE_RESTARTED")) {
            val r = receipt().copy(invalidationReason = reason)
            assertEquals(SignalTruthEvidenceVerdict.STALE, verdict(r))
            assertFalse(SignalTruthEvidencePolicy.isObserved(r, epoch, 150L))
        }
    }

    @Test fun k02EmptyInvalidationReasonIsInvalidContract() {
        val r = receipt().copy(invalidationReason = "  ")
        assertEquals(SignalTruthEvidenceVerdict.INVALID_CONTRACT, verdict(r))
        assertFalse(SignalTruthEvidencePolicy.isObserved(r, epoch, 150L))
    }

    @Test fun k03OldAudioTrackNeverConfirmsNewAndroidRoute() {
        val route = receipt(SignalTruthEvidenceStage.ANDROID_ROUTE, EvidenceAuthority.ANDROID_ROUTE)
        val replaced = epoch.copy(audioTrackGeneration = epoch.audioTrackGeneration + 1)
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH, verdict(route, replaced))
        assertFalse(SignalTruthEvidencePolicy.isObserved(route, replaced, 150L))
    }

    @Test fun k03NoAudioTrackGenerationNoObservedAndroidRoute() {
        val old = epoch.copy(audioTrackGeneration = 0L)
        val route = receipt(SignalTruthEvidenceStage.ANDROID_ROUTE,
            EvidenceAuthority.ANDROID_ROUTE, e = old)
        assertEquals(SignalTruthEvidenceVerdict.WRONG_EPOCH, verdict(route, old))
    }

    @Test fun k04SourceMetadataIsDeclaredNotObserved() {
        val r = receipt(SignalTruthEvidenceStage.SOURCE,
            EvidenceAuthority.FILE_METADATA, EvidenceState.OBSERVED)
        assertEquals(SignalTruthEvidenceVerdict.INVALID_CONTRACT, verdict(r))
        assertFalse(SignalTruthEvidencePolicy.isObserved(r, epoch, 150L))
    }

    @Test fun k05UnboundedPcmTtlCannotSurviveIndefinitely() {
        val r = receipt(expires = Long.MAX_VALUE)
        assertEquals(SignalTruthEvidenceVerdict.INVALID_TIME, verdict(r))
        assertFalse(SignalTruthEvidencePolicy.isObserved(r, epoch, 150L))
    }

    @Test fun k05PcmTtlBoundaryIsEnforced() {
        val valid = receipt(observed = 100L, expires = 15100L)
        val invalid = valid.copy(expiresAtElapsedMs = 15101L)
        assertEquals(SignalTruthEvidenceVerdict.ACCEPTED, verdict(valid))
        assertEquals(SignalTruthEvidenceVerdict.INVALID_TIME, verdict(invalid))
    }

    @Test fun k05RouteAndSenderGetShorterTtl() {
        val route = receipt(SignalTruthEvidenceStage.ANDROID_ROUTE,
            EvidenceAuthority.ANDROID_ROUTE, observed = 100L, expires = 5101L)
        val sender = receipt(SignalTruthEvidenceStage.RTP_SENDER,
            EvidenceAuthority.RTP_SENDER, observed = 100L, expires = 3101L)
        assertEquals(SignalTruthEvidenceVerdict.INVALID_TIME, verdict(route))
        assertEquals(SignalTruthEvidenceVerdict.INVALID_TIME, verdict(sender))
    }

    @Test fun k08RemoteArrivalStillRequiresCryptographicallyBoundProof() {
        val remote = receipt(SignalTruthEvidenceStage.RTP_RECEIVER, EvidenceAuthority.RTP_RECEIVER)
        assertEquals(SignalTruthEvidenceVerdict.UNTRUSTED_RECEIVER, verdict(remote))
        assertFalse(SignalTruthEvidencePolicy.isObserved(remote, epoch, 150L))
    }

    @Test fun invalidObservedStateMatrixDoesNotPromoteSelfReport() {
        val report = receipt(SignalTruthEvidenceStage.REMOTE_SELF_REPORT,
            EvidenceAuthority.REMOTE_SELF_REPORT, EvidenceState.OBSERVED)
        assertEquals(SignalTruthEvidenceVerdict.INVALID_CONTRACT, verdict(report))
        assertFalse(SignalTruthEvidencePolicy.isObserved(report, epoch, 150L))
    }

    @Test fun validDeclaredAndConfiguredRemainNonObserved() {
        val declared = receipt(SignalTruthEvidenceStage.SOURCE, EvidenceAuthority.FILE_METADATA,
            EvidenceState.DECLARED, observed = null, expires = null)
        val configured = receipt(SignalTruthEvidenceStage.EFFECT_CONFIGURATION, EvidenceAuthority.EFFECT_CONFIG,
            EvidenceState.CONFIGURED, observed = null, expires = null)
        assertEquals(SignalTruthEvidenceVerdict.ACCEPTED, verdict(declared))
        assertEquals(SignalTruthEvidenceVerdict.ACCEPTED, verdict(configured))
        assertFalse(SignalTruthEvidencePolicy.isObserved(declared, epoch, 150L))
        assertFalse(SignalTruthEvidencePolicy.isObserved(configured, epoch, 150L))
    }
}
