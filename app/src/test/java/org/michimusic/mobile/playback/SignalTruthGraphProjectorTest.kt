package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.DspPipelineStatus
import org.michimusic.core.models.EvidenceAuthority
import org.michimusic.core.models.EvidenceState
import org.michimusic.core.models.SignalEvidenceType
import org.michimusic.core.models.SignalLayer
import org.michimusic.core.models.SignalProvenanceItem
import org.michimusic.core.models.SignalTruthEpoch
import org.michimusic.core.models.SignalTruthEvidenceStage
import org.michimusic.core.models.SignalTruthReceipt

class SignalTruthGraphProjectorTest {
    private val legacy = listOf(
        SignalProvenanceItem(SignalLayer.SOURCE, "Fuente", "FLAC 24/96", SignalEvidenceType.DECLARED, "local"),
        SignalProvenanceItem(SignalLayer.DECODING, "PCM", "PCM 24/96", SignalEvidenceType.OBSERVED, "local", 100L),
        SignalProvenanceItem(SignalLayer.PROCESSING, "DSP", "Configurado", SignalEvidenceType.CONFIGURED, "local"),
        SignalProvenanceItem(SignalLayer.ANDROID_OUTPUT, "Android", "AudioTrack", SignalEvidenceType.OBSERVED, "local", 120L),
        SignalProvenanceItem(SignalLayer.PHYSICAL_DEVICE, "DAC", "No verificado", SignalEvidenceType.UNKNOWN, "device"),
    )
    private fun graph(
        destination: SignalDestination = SignalDestination.LOCAL,
        dsp: DspPipelineStatus = DspPipelineStatus(),
        routeObserved: Boolean = false,
        usb: Boolean = false,
    ) = SignalTruthGraphProjector.project(legacy, AudioSignalObservation(dspStatus = dsp),
        destination, "endpoint/track/epoch", "DAC USB", routeObserved, usb)

    @Test fun localWithoutDspOmitsInactiveTransformations() {
        val g = graph()
        assertEquals(listOf("source", "decode", "audio-track", "route", "physical"),
            g.nodes.map { it.stableId.substringAfter(':') })
        assertTrue(g.nodes.none { it.stableId.endsWith(":eq") || it.stableId.endsWith(":peq") })
        assertEquals(
            listOf(
                "settings:replaygain",
                "settings:headphones",
                "settings:crossfeed",
                "settings:src",
                "settings:tpdf",
                "settings:eq",
            ),
            g.controls.map { it.stableId },
        )
        assertTrue(g.controls.all { it.evidenceType == SignalEvidenceType.CONFIGURED &&
            it.freshnessMs == 0L && it.stableId.startsWith("settings:") })
    }
    @Test fun localDspAddsSeparateOrderedStagesWithoutPromotingEvidence() {
        val g = graph(dsp = DspPipelineStatus(
            isEqActive = true, isReplayGainActive = true, replayGainAppliedDb = -5.2f,
            headphonePeqActive = true))
        val ids = g.nodes.map { it.stableId }
        assertTrue(ids.indexOf("main:replaygain") < ids.indexOf("main:peq"))
        assertTrue(ids.indexOf("main:peq") < ids.indexOf("main:audio-track"))
        assertFalse(ids.any { it in setOf("main:eq", "main:bass", "main:virtualizer") })
        val eq = g.controls.single { it.stableId == "settings:eq" }
        assertEquals(SignalEvidenceType.CONFIGURED, eq.evidenceType)
        assertTrue(eq.summary.contains("no medido"))
    }
    @Test fun streamBranchesAndNeverAttributesSessionEqOrPeqToRtp() {
        val g = graph(SignalDestination.MICHI_STREAM,
            DspPipelineStatus(isEqActive = true, headphonePeqActive = true, isReplayGainActive = true))
        assertTrue(g.nodes.any { it.stableId == "rtp:rtp" })
        assertTrue(g.nodes.any { it.stableId == "local:local-monitor" })
        assertTrue(g.edges.any { it.branchId == "local" })
        assertTrue(g.edges.any { it.branchId == "rtp" })
        assertFalse(g.nodes.any { it.stableId.endsWith(":eq") || it.stableId.endsWith(":peq") })
        assertEquals(SignalEvidenceType.UNKNOWN,
            g.nodes.first { it.stableId == "rtp:physical" }.evidenceType)
    }
    @Test fun streamIgnoresLocalDspStageRowsEvenIfSupplied() {
        val rows = listOf(
            SignalTruthDspStageProjection.Row("crossfeed", "Crossfeed",
                SignalTruthDspStageProjection.State.OBSERVED, "20 % · 128 frames"),
            SignalTruthDspStageProjection.Row("src", "SRC",
                SignalTruthDspStageProjection.State.OBSERVED, "96000 → 48000 Hz · PCM24"),
        )
        val g = SignalTruthGraphProjector.project(
            provenance = legacy,
            observation = AudioSignalObservation(),
            destination = SignalDestination.MICHI_STREAM,
            ownerKey = "owner/stream",
            dspStageRows = rows,
        )
        assertTrue(g.nodes.none { it.stableId in setOf("main:crossfeed", "main:src", "main:quantization") })
    }
    @Test fun remoteDoesNotBorrowLocalPcmOrDsp() {
        val g = graph(SignalDestination.REMOTE_HOST,
            DspPipelineStatus(isEqActive = true, isReplayGainActive = true, headphonePeqActive = true))
        assertEquals(listOf("main:source", "main:remote-processing", "main:remote-device"),
            g.nodes.map { it.stableId })
        assertTrue(g.nodes.drop(1).all { it.evidenceType == SignalEvidenceType.UNKNOWN })
    }
    @Test fun observedRouteIsIndependentFromSinkFormatEvidence() {
        val g = SignalTruthGraphProjector.project(
            provenance = legacy,
            observation = AudioSignalObservation(),
            destination = SignalDestination.LOCAL,
            ownerKey = "owner/route",
            routeDescription = "Altavoz del teléfono",
            routeObserved = true,
        )
        val route = g.nodes.single { it.stableId == "main:route" }
        assertEquals(SignalEvidenceType.OBSERVED, route.evidenceType)
        assertEquals("Altavoz del teléfono", route.summary)
        assertTrue(route.note.orEmpty().contains("DAC"))
        // Physical output remains unverified even when the route is current.
        assertEquals(SignalEvidenceType.UNKNOWN,
            g.nodes.single { it.stableId == "main:physical" }.evidenceType)
        assertFalse(g.nodes.any { it.stableId == "main:post-dsp-pcm" })
    }

    @Test fun usbfsExclusiveReplacesAudioTrackAndNeverClaimsPhysicalDac() {
        val prepared = SignalTruthGraphProjector.project(
            legacy, AudioSignalObservation(), SignalDestination.LOCAL, "owner/usb",
            usbBackend = SignalTruthUsbBackend(
                active = true, status = "PREPARED", sampleRateHz = 48_000,
                validBits = 24, wireBits = 32,
            ),
        )
        assertTrue(prepared.nodes.any { it.stableId == "main:usb-native-contract" })
        assertFalse(prepared.nodes.any { it.stableId == "main:audio-track" })
        assertEquals(SignalEvidenceType.CONFIGURED,
            prepared.nodes.single { it.stableId == "main:usbfs-transport" }.evidenceType)
        assertEquals(SignalEvidenceType.UNKNOWN,
            prepared.nodes.single { it.stableId == "main:usbfs-host" }.evidenceType)

        val active = SignalTruthGraphProjector.project(
            legacy, AudioSignalObservation(), SignalDestination.LOCAL, "owner/usb",
            usbBackend = SignalTruthUsbBackend(
                active = true, status = "PREPARED", sampleRateHz = 48_000,
                validBits = 24, wireBits = 32, completedFrames = 2400L,
            ),
        )
        val transport = active.nodes.single { it.stableId == "main:usbfs-transport" }
        assertEquals(SignalEvidenceType.OBSERVED, transport.evidenceType)
        assertTrue(transport.summary.contains("2400"))
        assertTrue(transport.note.orEmpty().contains("no es formato físico"))
        assertEquals(SignalEvidenceType.UNKNOWN,
            active.nodes.single { it.stableId == "main:usbfs-host" }.evidenceType)
        assertTrue(active.edges.any { it.fromId == "main:usb-native-contract" && it.toId == "main:usbfs-transport" })
    }

    @Test fun usbControlRequiresObservedRoute() {
        val unconfirmed = graph(usb = true)
        assertEquals(SignalStageAction.NONE, unconfirmed.nodes.first { it.stableId == "main:route" }.action)
        assertTrue(unconfirmed.controls.none { it.action == SignalStageAction.USB_MIXER })
        val confirmed = graph(routeObserved = true, usb = true)
        assertEquals(SignalStageAction.NONE, confirmed.nodes.first { it.stableId == "main:route" }.action)
        assertEquals(SignalStageAction.USB_MIXER,
            confirmed.controls.single { it.stableId == "settings:usb-mixer" }.action)
    }
    @Test fun localBypassStagesRemainEditableWithoutFakeProcessing() {
        val local = graph()
        assertEquals(SignalStageAction.REPLAY_GAIN,
            local.controls.single { it.stableId == "settings:replaygain" }.action)
        assertEquals(SignalStageAction.OPEN_EQ,
            local.controls.single { it.stableId == "settings:eq" }.action)
        assertTrue(local.nodes.none { it.stableId.startsWith("settings:") })
        val stream = graph(destination = SignalDestination.MICHI_STREAM)
        assertTrue(stream.controls.isEmpty())
        val remote = graph(destination = SignalDestination.REMOTE_HOST)
        assertTrue(remote.controls.isEmpty())
    }
    @Test fun nonFiniteGainIsNotPrintedAsNaN() {
        val g = graph(dsp = DspPipelineStatus(isReplayGainActive = true, replayGainAppliedDb = Float.NaN,
            preampAppliedDb = Float.POSITIVE_INFINITY))
        assertFalse(g.nodes.any { it.summary.contains("NaN") || it.summary.contains("Infinity") })
        assertFalse(g.nodes.any { it.stableId.endsWith(":preamp") })
    }
    @Test fun stableIdsSurviveValueChangesButOwnerKeyCanInvalidateExpansion() {
        val a = graph(dsp = DspPipelineStatus(isEqActive = true))
        val b = SignalTruthGraphProjector.project(legacy, AudioSignalObservation(dspStatus =
            DspPipelineStatus(isEqActive = true)), SignalDestination.LOCAL, "different-track")
        assertEquals(a.nodes.map { it.stableId }, b.nodes.map { it.stableId })
        assertTrue(a.ownerKey != b.ownerKey)
    }
    @Test fun replayGainControlOnlyLocalAndNeverPromotesRtp() {
        val dsp = DspPipelineStatus(isReplayGainActive = true, replayGainAppliedDb = -4f)
        val local = graph(dsp = dsp).nodes.first { it.stableId == "main:replaygain" }
        assertEquals(SignalStageAction.REPLAY_GAIN, local.action)
        assertEquals(SignalEvidenceType.CONFIGURED, local.evidenceType)
        val rtp = graph(destination = SignalDestination.MICHI_STREAM, dsp = dsp)
        assertEquals(SignalStageAction.NONE,
            rtp.nodes.first { it.stableId == "main:replaygain" }.action)
    }

    @Test fun peqControlLivesInItsOwnLocalStageOnly() {
        val peq = graph(dsp = DspPipelineStatus(headphonePeqActive = true))
        assertEquals(SignalStageAction.HEADPHONE_PROFILE,
            peq.nodes.first { it.stableId == "main:peq" }.action)
        assertEquals(SignalEvidenceType.CONFIGURED,
            peq.nodes.first { it.stableId == "main:peq" }.evidenceType)
        assertEquals(SignalStageAction.HEADPHONE_PROFILE,
            peq.controls.single { it.stableId == "settings:headphones" }.action)
        assertEquals(SignalStageAction.HEADPHONE_PROFILE,
            graph().controls.single { it.stableId == "settings:headphones" }.action)
        // AUD06: eligible controls remain visible in Ajustes even when stages are active.
        val allActive = SignalTruthGraphProjector.project(
            provenance = legacy,
            observation = AudioSignalObservation(
                dspStatus = DspPipelineStatus(
                    isReplayGainActive = true,
                    headphonePeqActive = true,
                    isEqActive = true,
                ),
            ),
            destination = SignalDestination.LOCAL,
            ownerKey = "owner/all-active",
            dspStageRows = listOf(
                SignalTruthDspStageProjection.Row("crossfeed", "Crossfeed",
                    SignalTruthDspStageProjection.State.OBSERVED, "20 % · 128 frames"),
                SignalTruthDspStageProjection.Row("src", "SRC",
                    SignalTruthDspStageProjection.State.CONFIGURED, "96000 Hz solicitado"),
                SignalTruthDspStageProjection.Row("quantization", "TPDF",
                    SignalTruthDspStageProjection.State.CONFIGURED, "TPDF solicitado"),
            ),
        )
        assertEquals(
            listOf(
                "settings:replaygain",
                "settings:headphones",
                "settings:crossfeed",
                "settings:src",
                "settings:tpdf",
                "settings:eq",
            ),
            allActive.controls.map { it.stableId },
        )
        assertFalse(graph(destination = SignalDestination.MICHI_STREAM,
            dsp = DspPipelineStatus(headphonePeqActive = true)).nodes.any {
                it.action == SignalStageAction.HEADPHONE_PROFILE
            })
    }

    private fun senderReceipt(session: String = "session-1", observed: Long = 1000L): SignalTruthReceipt {
        val epoch = SignalTruthEpoch(
            playbackSessionId = session, trackGeneration = 4L, decoderGeneration = 0L,
            audioTrackGeneration = 0L, routeGeneration = 0L, endpointId = "receiver-1",
            mediaEpoch = 4L, sourceId = "transport:rtp_sender",
            queueEntryId = "sender-lease:4", rtpSenderGeneration = 4L, rtpSsrc = 99L,
            transportSessionId = session,
        )
        return SignalTruthReceipt(
            epoch, SignalTruthEvidenceStage.RTP_SENDER, EvidenceAuthority.RTP_SENDER,
            EvidenceState.OBSERVED, observed, observed + 3_000L, "UDP send confirmed",
        )
    }

    @Test fun rtpSenderReceiptIsLocalOnlyAndDoesNotConfirmReceiver() {
        val receipt = senderReceipt()
        val g = SignalTruthGraphProjector.project(
            legacy, AudioSignalObservation(), SignalDestination.MICHI_STREAM,
            "receiver/track/epoch", rtpSenderSessionId = "session-1", rtpPacketsSent = 42,
            rtpSenderActive = true, rtpSenderReceipt = receipt,
            nowElapsedMs = 1500L, liveRtpEpoch = receipt.epoch)
        val sender = g.nodes.single { it.stableId == "rtp:rtp" }
        val receiver = g.nodes.single { it.stableId == "rtp:remote-receiver" }
        assertEquals(SignalEvidenceType.OBSERVED, sender.evidenceType)
        assertTrue(sender.summary.contains("42"))
        assertEquals(0L, sender.freshnessMs)
        assertEquals(SignalEvidenceType.UNKNOWN, receiver.evidenceType)
        assertEquals(SignalEvidenceType.UNKNOWN,
            g.nodes.single { it.stableId == "rtp:physical" }.evidenceType)
    }

    @Test fun countersWithoutAValidSenderReceiptOrExpiredReceiptStayConfigured() {
        val bare = SignalTruthGraphProjector.project(
            legacy, AudioSignalObservation(), SignalDestination.MICHI_STREAM,
            "receiver/track/epoch", rtpSenderSessionId = "session-1", rtpPacketsSent = 42,
            rtpSenderActive = true, nowElapsedMs = 1500L)
        assertEquals(SignalEvidenceType.CONFIGURED,
            bare.nodes.single { it.stableId == "rtp:rtp" }.evidenceType)
        val expiredReceipt = senderReceipt()
        val expired = SignalTruthGraphProjector.project(
            legacy, AudioSignalObservation(), SignalDestination.MICHI_STREAM,
            "receiver/track/epoch", rtpSenderSessionId = "session-1", rtpPacketsSent = 42,
            rtpSenderActive = true, rtpSenderReceipt = expiredReceipt,
            nowElapsedMs = 4_001L, liveRtpEpoch = expiredReceipt.epoch)
        assertEquals(SignalEvidenceType.CONFIGURED,
            expired.nodes.single { it.stableId == "rtp:rtp" }.evidenceType)
    }

    @Test fun mismatchedRtpGenerationWithSameSessionIsRejected() {
        val receipt = senderReceipt("session-1")
        val differentEpoch = receipt.epoch.copy(
            trackGeneration = 5L,
            queueEntryId = "sender-lease:5",
            rtpSenderGeneration = 5L,
        )
        val g = SignalTruthGraphProjector.project(
            legacy, AudioSignalObservation(), SignalDestination.MICHI_STREAM,
            "receiver/track/epoch", rtpSenderSessionId = "session-1", rtpPacketsSent = 42,
            rtpSenderActive = true, rtpSenderReceipt = receipt,
            nowElapsedMs = 1500L, liveRtpEpoch = differentEpoch)
        assertEquals(SignalEvidenceType.CONFIGURED,
            g.nodes.single { it.stableId == "rtp:rtp" }.evidenceType)
        val noLiveEpoch = SignalTruthGraphProjector.project(
            legacy, AudioSignalObservation(), SignalDestination.MICHI_STREAM,
            "receiver/track/epoch", rtpSenderSessionId = "session-1", rtpPacketsSent = 42,
            rtpSenderActive = true, rtpSenderReceipt = receipt,
            nowElapsedMs = 1500L, liveRtpEpoch = null)
        assertEquals(SignalEvidenceType.CONFIGURED,
            noLiveEpoch.nodes.single { it.stableId == "rtp:rtp" }.evidenceType)
    }

    @Test fun newerSenderPacketCountChangesProjectedSummary() {
        fun project(packets: Long): String {
            val receipt = senderReceipt("session-live")
            return SignalTruthGraphProjector.project(
                legacy, AudioSignalObservation(), SignalDestination.MICHI_STREAM,
                "receiver/epoch", rtpSenderSessionId = "session-live", rtpPacketsSent = packets,
                rtpSenderActive = true, rtpSenderReceipt = receipt,
                nowElapsedMs = 1500L, liveRtpEpoch = receipt.epoch,
            ).nodes.single { it.stableId == "rtp:rtp" }.summary
        }
        assertTrue(project(12L) != project(18L))
    }

    @Test fun rtpPacketsWithoutSessionCannotBeAttributed() {
        val g = SignalTruthGraphProjector.project(
            legacy, AudioSignalObservation(), SignalDestination.MICHI_STREAM,
            "unknown", rtpSenderSessionId = null, rtpPacketsSent = 400)
        assertEquals(SignalEvidenceType.CONFIGURED,
            g.nodes.single { it.stableId == "rtp:rtp" }.evidenceType)
    }

}
