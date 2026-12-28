package org.michimusic.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.*

class SignalTruthDiagnosticsExporterTest {
    private val secret = "SECRET_TRACK_/storage/emulated/0/private.flac"
    private val source = "content://private/library?token=abc"
    private val epoch = SignalTruthEpoch("private-session", 3L, 8L, 11L, 2L, "local_phone", 8L,
        SignalTruthRuntimeEvidenceGate.sourceOwnerId(source), "private-queue", 42L, 123456789L, "private-transport")
    private val occurrence = SignalTruthPlaybackOccurrence(epoch.playbackSessionId, epoch.mediaEpoch,
        epoch.queueEntryId, secret, source)
    private val fmt = SignalFormat("FLAC", 24, 96000, 2)
    private fun receipt(stage: SignalTruthEvidenceStage, at: Long = 1000L, e: SignalTruthEpoch = epoch): SignalTruthReceipt {
        val authority = when (stage) {
            SignalTruthEvidenceStage.PCM_PROCESSOR, SignalTruthEvidenceStage.POST_DSP_PCM -> EvidenceAuthority.PCM_PROCESSOR
            SignalTruthEvidenceStage.DSP_APPLIED -> EvidenceAuthority.DSP_FRAME_COUNTER
            SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK -> EvidenceAuthority.AUDIOTRACK_EVENT
            SignalTruthEvidenceStage.ANDROID_ROUTE -> EvidenceAuthority.ANDROID_ROUTE
            else -> error("not used")
        }
        return SignalTruthReceipt(e, stage, authority, EvidenceState.OBSERVED, at, at+2000L,
            "claim http://192.168.1.42 token=private-secret 00:11:22:33:44:55")
    }
    private fun obs(vararg receipts: SignalTruthReceipt) = AudioSignalObservation(sourceFormat=fmt,
        decodedFormat=fmt, outputConfig=fmt, trackIdentity=secret, trackSourceId=source,
        trackGeneration=3L, audioTrackGeneration=11L, routeGeneration=2L, mediaEpoch=8L,
        decodedObservedAtMs=1000L, outputObservedAtMs=1000L,
        dspStatus=DspPipelineStatus(replayGainPcmObserved=true, replayGainFramesProcessed=12L,
            headphonePeqActive=true, headphoneFramesProcessed=18L, crossfeedActive=true, crossfeedFramesProcessed=19L,
            postDspPcmObserved=true, postDspMediaEpoch=8L, postDspFramesProcessed=4096L,
            postDspPeakSinceEpochDbfs=-1.25f, postDspNonFiniteSamples=2L, postDspObservedAtElapsedMs=1000L),
        evidenceEpoch=epoch, evidenceReceipts=receipts.toList())
    private fun report(o: AudioSignalObservation, now: Long=1100L, live: SignalTruthPlaybackOccurrence=occurrence,
        queue: String?=epoch.queueEntryId) = SignalTruthDiagnosticsExporter.createLocalReport(o, now, queue, secret, source, live)
    private fun all() = obs(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR), receipt(SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK),
        receipt(SignalTruthEvidenceStage.DSP_APPLIED), receipt(SignalTruthEvidenceStage.POST_DSP_PCM), receipt(SignalTruthEvidenceStage.ANDROID_ROUTE))
    @Test fun freshReceiptsExportOnlyTechnicalFields() {
        val text=report(all()); assertTrue(text.contains("decoded_observed=FLAC; 96000 Hz; 24 bit; 2 ch"));
        assertTrue(text.contains("audiotrack_input_observed=FLAC; 96000 Hz; 24 bit; 2 ch"));
        assertTrue(text.contains("post_dsp_sample_peak_dbfs=-1.25")); assertTrue(text.contains("crossfeed_frames=19"));
        assertTrue(text.contains("android_route_observed=true")); assertTrue(text.contains("physical_output=unverified"))
    }
    @Test fun injectionInAllFreeformFieldsIsExcluded() {
        val injected="FLAC\nsecret=private-secret\ncontent://private/thing\n00:11:22:33:44:55\n192.168.1.42"
        val bad=fmt.copy(codec=injected); val text=report(all().copy(sourceFormat=bad, decodedFormat=bad, outputConfig=bad))
        for (raw in listOf("private-secret", "content://", "00:11:22:33:44:55", "192.168.1.42", secret, "private-session", "private-queue", "private-transport", "123456789", "claim ")) assertFalse(text.contains(raw))
        assertTrue(text.contains("source_declared=unknown; 96000 Hz")); assertEquals(26, text.trimEnd().lines().size)
        assertTrue(text.contains("epistemic_class=E4_OBSERVED"))
        assertTrue(text.contains("observed_stream_input_mime=unknown"))
        assertTrue(text.contains("remote_source_delivery=not_applicable"))
        assertTrue(text.contains("hal_output_assessment=no_api34_probe"))
        assertTrue(text.contains("post_dsp_loudness_state="))
        assertTrue(text.contains("rtp_receiver_jitter=not_observed_from_mobile"))
        assertTrue(text.contains("flac_md5_status="))
    }
    @Test fun staleEvidenceIsNotExportedAsObserved() {
        val text=report(all(),4000L); assertTrue(text.contains("source_declared=FLAC")); assertTrue(text.contains("decoded_observed=unknown\n"));
        assertTrue(text.contains("audiotrack_input_observed=unknown\n")); assertTrue(text.contains("post_dsp_frames=unknown")); assertTrue(text.contains("android_route_observed=false"))
    }
    @Test fun differentOccurrenceSuppressesEvenMetadata() {
        val text=report(all(),live=occurrence.copy(mediaEpoch=9L)); assertTrue(text.contains("source_declared=unknown\n")); assertTrue(text.contains("decoded_observed=unknown\n"))
    }
    @Test fun missingQueueSuppressesAllFormats() { assertTrue(report(all(),queue=null).contains("source_declared=unknown\n")) }
    @Test fun separatePostDspProofIsMandatory() { val text=report(obs(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR),receipt(SignalTruthEvidenceStage.DSP_APPLIED))); assertTrue(text.contains("post_dsp_frames=unknown")); assertTrue(text.contains("replaygain_frames=12")) }
    @Test fun invalidNumericsAreOmitted() {
        val text=report(all().copy(sourceFormat=fmt.copy(sampleRate=Int.MAX_VALUE),
            decodedFormat=fmt.copy(bitDepth=-1,channels=Int.MAX_VALUE),
            dspStatus=all().dspStatus.copy(postDspPeakSinceEpochDbfs=Float.NaN)))
        assertTrue(text.contains("source_declared=unknown\n")); assertTrue(text.contains("unknown bit; unknown ch")); assertTrue(text.contains("post_dsp_sample_peak_dbfs=unknown"))
    }
    @Test fun remoteEpochCannotExportLocalFormats() { val text=report(all().copy(evidenceEpoch=epoch.copy(endpointId="remote_host"))); assertTrue(text.contains("source_declared=unknown\n")); assertTrue(text.contains("decoded_observed=unknown\n")) }
    @Test fun invalidatedReceiptWithinTtlIsExcluded() { val text=report(obs(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR).copy(invalidationReason="seek"))); assertTrue(text.contains("decoded_observed=unknown\n")) }
    @Test fun noRawUnknownCodecEvenWhenItIsShort() { val text=report(all().copy(sourceFormat=fmt.copy(codec="user-song-123"))); assertFalse(text.contains("user-song-123")); assertTrue(text.contains("source_declared=unknown;")) }

    @Test fun midExportOccurrenceChangeDiscardsSnapshot() {
        var reads = 0
        val discarded = SignalTruthDiagnosticsExporter.createLocalReportIfStable(
            observation = all(),
            nowElapsedMs = 1100L,
            visibleQueueEntryId = epoch.queueEntryId,
            visibleTrackId = secret,
            visibleSourceId = source,
            occurrenceBefore = occurrence,
            readCurrentOccurrence = {
                reads++
                if (reads == 1) occurrence else occurrence.copy(mediaEpoch = occurrence.mediaEpoch + 1L)
            },
        )
        assertEquals(null, discarded)
        val stable = SignalTruthDiagnosticsExporter.createLocalReportIfStable(
            observation = all(),
            nowElapsedMs = 1100L,
            visibleQueueEntryId = epoch.queueEntryId,
            visibleTrackId = secret,
            visibleSourceId = source,
            occurrenceBefore = occurrence,
            readCurrentOccurrence = { occurrence },
        )
        assertTrue(stable != null && stable.contains("decoded_observed=FLAC;"))
    }

    @Test fun measuredDigitalSilenceExportsExplicitlyDistinctFromUnknown() {
        val silentObs = all().copy(
            dspStatus = all().dspStatus.copy(
                postDspPeakSinceEpochDbfs = -120f,
                postDspLevelState = SignalLevelState.CERO_MEDIDO,
                postDspPeakDbfsDouble = null,
            ),
        )
        val text = report(silentObs)
        assertTrue(text.contains("post_dsp_sample_peak_dbfs=silence"))
    }

    @Test fun invalidFloatLevelExportsExplicitlyAsInvalidNeverMinus120() {
        val invalidObs = all().copy(
            dspStatus = all().dspStatus.copy(
                postDspPeakSinceEpochDbfs = -120f,
                postDspLevelState = SignalLevelState.INVALIDO,
                postDspPeakDbfsDouble = null,
            ),
        )
        val text = report(invalidObs)
        assertTrue(text.contains("post_dsp_sample_peak_dbfs=invalid"))
        assertFalse(text.contains("-120"))
    }

    @Test fun r45_exportsTypedPcmEncodingObservedMimeAndAllowlistedTokens() {
        val int32Fmt = SignalFormat("PCM", 32, 96_000, 2, pcmEncoding = 22)
        val float32Fmt = SignalFormat("PCM", 32, 96_000, 2, pcmEncoding = 4)
        val o = all().copy(
            decodedFormat = int32Fmt,
            outputConfig = float32Fmt,
            observedStreamInputMime = "audio/flac",
            observedStreamInputMimeEpoch = 8L,
        )
        val text = SignalTruthDiagnosticsExporter.createLocalReport(
            observation = o,
            nowElapsedMs = 1100L,
            visibleQueueEntryId = epoch.queueEntryId,
            visibleTrackId = secret,
            visibleSourceId = source,
            occurrence = occurrence,
            remoteSourceDeliveryKind = "RECEIVED_FORMAT_CONFIRMED_UNVERIFIED",
            halOutputAssessmentToken = "no_api34_probe",
        )
        assertTrue(text.contains("decoded_observed=PCM; 96000 Hz; 32 bit; 2 ch; PCM32_INT"))
        assertTrue(text.contains("audiotrack_input_observed=PCM; 96000 Hz; 32 bit; 2 ch; PCM_FLOAT32"))
        assertTrue(text.contains("observed_stream_input_mime=audio/flac"))
        assertTrue(text.contains("remote_source_delivery=RECEIVED_FORMAT_CONFIRMED_UNVERIFIED"))
        assertTrue(text.contains("hal_output_assessment=no_api34_probe"))

        // Non-allowlisted values are rejected strictly.
        val injected = SignalTruthDiagnosticsExporter.createLocalReport(
            observation = o.copy(observedStreamInputMime = "audio/x-evil-token=secret"),
            nowElapsedMs = 1100L,
            visibleQueueEntryId = epoch.queueEntryId,
            visibleTrackId = secret,
            visibleSourceId = source,
            occurrence = occurrence,
            remoteSourceDeliveryKind = "ARBITRARY_SECRET",
            halOutputAssessmentToken = "LEAK_ME",
        )
        assertTrue(injected.contains("observed_stream_input_mime=unknown"))
        assertTrue(injected.contains("remote_source_delivery=not_applicable"))
        assertTrue(injected.contains("hal_output_assessment=no_api34_probe"))
        assertFalse(injected.contains("ARBITRARY_SECRET"))
        assertFalse(injected.contains("LEAK_ME"))
        assertFalse(injected.contains("x-evil"))
    }
}
