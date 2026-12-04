package org.michimusic.mobile.playback

import org.michimusic.player.wave2.*

import android.media.AudioFormat
import androidx.media3.common.C
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.diagnostics.SignalTruthDiagnosticsRedactor
import org.michimusic.core.models.AudioProcessingMode
import org.michimusic.core.models.MichiStreamRemoteAckV1
import org.michimusic.mobile.playback.EndpointType
import org.michimusic.mobile.playback.OwnerHandoffResult
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.playback.PlaybackOwnerControlPort
import org.michimusic.mobile.playback.Wave2PlaybackOwnerCoordinator
import org.michimusic.player.PipelineBitDepthIntegrity
import org.michimusic.player.PlayCommandOrigin
import org.michimusic.player.RemotePlayDeliveryKind
import org.michimusic.player.RemoteServerProtocol
import org.michimusic.player.RemoteSourceTriangulationInput
import org.michimusic.player.SignalTruthE2eIntegrityAuditor
import org.michimusic.player.SignalTruthPeakWindowMeter
import org.michimusic.player.SignalTruthRemoteSourceTriangulator
import org.michimusic.player.SourceStreamIntegrity
import org.michimusic.player.UsbHotplugMediaSessionPlayPolicy

class SignalTruthR23ConsolidatedRegressionTest {

    @Test
    fun rbjHighShelfAndLowShelfMatchExactDcAndNyquistGains() {
        val hs = Wave2DspHeadroomOracle.designRbj(
            Wave2FilterBand("hs", Wave2FilterKind.HIGH_SHELF, 4000.0, 6.0, 0.707), 48_000,
        )
        assertEquals(0.0, hs.magnitudeDb(20.0, 48_000), 0.15)
        assertEquals(6.0, hs.magnitudeDb(22_000.0, 48_000), 0.15)

        val ls = Wave2DspHeadroomOracle.designRbj(
            Wave2FilterBand("ls", Wave2FilterKind.LOW_SHELF, 100.0, 6.0, 0.707), 48_000,
        )
        assertEquals(6.0, ls.magnitudeDb(20.0, 48_000), 0.3)
        assertEquals(0.0, ls.magnitudeDb(20_000.0, 48_000), 0.1)
    }

    @Test
    fun cancelledHandoffCompensatesOrphanRemoteReceiverSession() = runBlocking {
        var deletedToken: String? = null
        lateinit var coordinator: Wave2PlaybackOwnerCoordinator
        val port = object : PlaybackOwnerControlPort {
            override suspend fun pauseLocalAndStopRtpTap() = Unit
            override suspend fun pauseRemoteReceiver(endpointId: String, sessionToken: String?) = Result.success(Unit)
            override suspend fun deleteRemoteReceiverSession(endpointId: String, sessionToken: String?): Result<Unit> {
                deletedToken = sessionToken
                return Result.success(Unit)
            }
            override suspend fun pauseRemoteHost(endpointId: String) = Result.success(Unit)
            override suspend fun startLocalPlaybackIfIntended(resumePlaying: Boolean) = Result.success(Unit)
            override suspend fun startRtpStreamSession(endpointId: String, ownerEpoch: Long): Result<Triple<String, Long, String?>> {
                // Simula revocación de época concurrente mientras el receptor ya creó la sesión
                coordinator.cancelInFlightAndAdvanceEpoch()
                return Result.success(Triple("sess-orphan", 4L, "tok-orphan"))
            }
            override suspend fun startRemoteHostPlayback(endpointId: String, ownerEpoch: Long) = Result.success(Unit)
        }
        coordinator = Wave2PlaybackOwnerCoordinator(port)
        val target = PlaybackEndpoint("rtp-1", "Sala", EndpointType.STREAM_RECEIVER, isLocal = false, isConnected = true)
        val result = coordinator.handoffTo(target, null, resumePlaying = true)
        assertTrue(result is OwnerHandoffResult.CancelledByNewerEpoch)
        assertEquals("tok-orphan", deletedToken)
    }

    @Test
    fun mediaSessionPlayPolicyBlocksAutomaticCallbacksAfterUsbDetach() {
        assertTrue(UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
            PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON, isLocalPhoneOwner = true, hasPendingHandoff = false,
        ))
        assertFalse(UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
            PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK, isLocalPhoneOwner = true, hasPendingHandoff = false,
        ))
        assertFalse(UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
            PlayCommandOrigin.IN_APP_UI_BUTTON, isLocalPhoneOwner = true, hasPendingHandoff = true,
        ))
    }

    @Test
    fun peakWindowMeterCapturesTransientOversAcrossUiTicks() {
        val meter = SignalTruthPeakWindowMeter()
        meter.recordBufferMetrics(0.5f, 0L, 1024L)
        meter.recordBufferMetrics(1.0f, 2L, 1024L)
        val s1 = meter.consumeWindowSnapshot()
        assertEquals(0.0f, s1.peakSinceLastReadDbfs, 0.05f)
        assertEquals(2L, s1.clippedSamplesInEpoch)
        val s2 = meter.consumeWindowSnapshot()
        assertEquals(-120f, s2.peakSinceLastReadDbfs, 0.01f)
        assertEquals(0.0f, s2.peakSinceEpochDbfs, 0.05f)
    }

    @Test
    fun integrityAuditorAndRemoteTriangulatorDetectSilentDegradations() {
        val (bd, msg) = SignalTruthE2eIntegrityAuditor.evaluateBitDepthIntegrity(24, 16, 16, false)
        assertEquals(PipelineBitDepthIntegrity.TRUNCATED_BY_PLAYER_PIPELINE, bd)
        assertTrue(msg!!.contains("24 bits -> 16 bits"))

        val (src, _) = SignalTruthE2eIntegrityAuditor.evaluateServerTranscode("flac", "audio/opus", true)
        assertEquals(SourceStreamIntegrity.SERVER_SILENT_TRANSCODE_TO_LOSSY, src)

        val jf = SignalTruthRemoteSourceTriangulator.evaluate(
            RemoteSourceTriangulationInput(
                RemoteServerProtocol.JELLYFIN, "flac", 96_000, 24,
                serverDeclaredDirectPlay = false, jellyfinPlayMethod = "DirectStream",
                serverTranscodeReasons = listOf("AudioCodecNotSupported"),
                httpResponseContentType = "audio/aac", media3ObservedMime = "audio/mp4a-latm",
                media3ObservedSampleRateHz = 48_000,
            ),
        )
        assertEquals(RemotePlayDeliveryKind.SERVER_TRANSCODED_DECLARED, jf.deliveryKind)
        assertEquals(false, jf.isLosslessPreservedFromServer)
    }

    @Test
    fun uacVolumeQuirksTier2AndRtpAckEnforceBoundaries() {
        val range = UacVolumeRange(-16_384, 1_536, 128)
        assertEquals(Double.NEGATIVE_INFINITY, Wave2UacVolumeCodec.rawToDb(Wave2UacVolumeCodec.SILENCE_RAW_Q88), 0.0)
        assertEquals(0, Wave2UacVolumeCodec.quantizeDbToRaw(5.0, range, safeCeilingDb = 0.0))
        assertEquals(-4_736, Wave2UacVolumeCodec.quantizeDbToRaw(-18.3, range))

        assertTrue(UsbDacQuirkFlag.SKIP_CLOCK_VALID_CHECK in Wave2UsbDacQuirksCatalog.resolve(0x2FC6, 1, "Fosi Audio DS2"))
        assertFalse(UsbDacQuirkFlag.PREFER_ANDROID_ROUTING_OVER_USBFS in Wave2UsbDacQuirksCatalog.resolve(0x05AC, 0x110B, "JKY Generic"))

        val profiles = listOf(
            HalBitPerfectProfileCandidate(96_000, AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.CHANNEL_OUT_STEREO, true),
            HalBitPerfectProfileCandidate(96_000, AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.CHANNEL_OUT_STEREO, true),
        )
        val ok = Wave2Android14BitPerfectPolicy.selectProfile(
            35, true, false, AudioProcessingMode.TRANSPARENT, false, 96_000, 24, AudioFormat.CHANNEL_OUT_STEREO, profiles,
        )
        assertEquals(AudioFormat.ENCODING_PCM_24BIT_PACKED, ok.selectedProfile?.encoding)
        assertFalse(Wave2GaplessOwnershipPolicy.decide("audio/mpeg", 576, 1152, true, false).allowWave2Stitcher)
        assertTrue(Wave2SrcAndTpdfPolicy.evaluateTpdf(true, C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_16BIT, true, AudioProcessingMode.DSP, false).active)

        val ack = MichiStreamRemoteAckV1(
            sessionId = "s1", occurrenceId = 7L, ssrc = 99L,
            clientSentElapsedUs = 1_000L, receiverRecvElapsedUs = 2_500L, receiverSentElapsedUs = 2_600L,
            packetsReceivedTotal = 100L, droppedFramesLast30s = 0L, jitterBufferFillMs = 60,
            receiverSampleRateHz = 48_000, receiverBitDepth = 16, receiverOutputBackend = "alsa_exclusive", hmacSignatureHex = "abc",
        )
        assertEquals(2_000L, ack.computeSyncMetrics(3_100L).first)
        assertFalse(SignalTruthDiagnosticsRedactor.redactLine("uri=content://x/1 ip=192.168.1.5:8080 token=secret").contains("secret"))
    }
}
