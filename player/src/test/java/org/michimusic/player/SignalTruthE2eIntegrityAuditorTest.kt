package org.michimusic.player

import android.media.AudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.player.wave2.Wave2DecodedPcmProbe
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class SignalTruthE2eIntegrityAuditorTest {

    @Test fun ambiguousContainerWithoutCodecReturnsUnknown() {
        val (ogg, _) = SignalTruthE2eIntegrityAuditor.evaluateServerTranscode("flac", "audio/ogg", true)
        assertEquals(SourceStreamIntegrity.UNKNOWN_STREAM_MIME, ogg)
        val (wav, _) = SignalTruthE2eIntegrityAuditor.evaluateServerTranscode("flac", "audio/wav", true)
        assertEquals(SourceStreamIntegrity.UNKNOWN_STREAM_MIME, wav)
        val (m4a, _) = SignalTruthE2eIntegrityAuditor.evaluateServerTranscode("alac", "audio/mp4", true)
        assertEquals(SourceStreamIntegrity.UNKNOWN_STREAM_MIME, m4a)
    }

    @Test fun containerWithExplicitLossyCodecDetectsSilentTranscode() {
        val (opus, detailOpus) = SignalTruthE2eIntegrityAuditor.evaluateServerTranscode(
            "flac", "audio/ogg; codecs=opus", true,
        )
        assertEquals(SourceStreamIntegrity.SERVER_SILENT_TRANSCODE_TO_LOSSY, opus)
        assertNotNull(detailOpus)

        val (aac, _) = SignalTruthE2eIntegrityAuditor.evaluateServerTranscode(
            "alac", "audio/x-aac", true,
        )
        assertEquals(SourceStreamIntegrity.SERVER_SILENT_TRANSCODE_TO_LOSSY, aac)

        val (mp4Aac, _) = SignalTruthE2eIntegrityAuditor.evaluateServerTranscode(
            "flac", "audio/mp4; codecs=\"mp4a.40.2\"", true,
        )
        assertEquals(SourceStreamIntegrity.SERVER_SILENT_TRANSCODE_TO_LOSSY, mp4Aac)
    }

    @Test fun containerWithExplicitLosslessCodecMatches() {
        val (oggFlac, _) = SignalTruthE2eIntegrityAuditor.evaluateServerTranscode(
            "flac", "audio/ogg; codecs=flac", true,
        )
        assertEquals(SourceStreamIntegrity.MATCHES_CATALOG_OR_LOCAL, oggFlac)
    }

    @Test
    @Config(sdk = [31])
    fun spatializerNotSupportedBelowApi32() {
        val (state, _) = SignalTruthE2eIntegrityAuditor.inspectSpatializer(null, null, null, false)
        assertEquals(SystemSpatializerState.NOT_SUPPORTED_BELOW_API_32, state)
    }

    @Test
    @Config(sdk = [32])
    fun spatializerReturnsDisabledPolicyWhenAppRequestsNeverSpatialize() {
        val (state, _) = SignalTruthE2eIntegrityAuditor.inspectSpatializer(null, null, null, true)
        assertEquals(SystemSpatializerState.DISABLED_BY_APP_TRANSPARENT_POLICY, state)
    }

    @Test fun decodedPcmProbeSupportsFloat32AndMultichannelUpTo8ViaExtendedApi() {
        val epochs = org.michimusic.player.wave2.Wave2RendererStreamEpoch()
        epochs.announced("period-1", 1L, true, true, 0, 0, 48_000, 6, 0L, null, null)
        epochs.processed()
        val epoch = epochs.processedEpoch()
        assertNotNull(epoch)

        val probe = Wave2DecodedPcmProbe()
        probe.setStreamEpoch(epoch)
        // Strict integer-PCM contract MUST still reject Float32 and >2 channels.
        assertFalse(probe.arm(Wave2DecodedPcmProbe.Ticket(), Any(), 48_000, 6, AudioFormat.ENCODING_PCM_FLOAT, 0, 0))
        // Extended diagnostic API supports Float32 and up to 8 channels.
        val ticket6 = Wave2DecodedPcmProbe.Ticket()
        val armed6 = probe.armExtendedFloatOrMultichannel(ticket6, Any(), 48_000, 6, AudioFormat.ENCODING_PCM_FLOAT, 0, 0)
        assertTrue(armed6)
        assertTrue(probe.isArmed())

        val epochs9 = org.michimusic.player.wave2.Wave2RendererStreamEpoch()
        epochs9.announced("period-2", 2L, true, true, 0, 0, 48_000, 9, 0L, null, null)
        epochs9.processed()
        probe.setStreamEpoch(epochs9.processedEpoch())
        val ticket9 = Wave2DecodedPcmProbe.Ticket()
        val armed9 = probe.armExtendedFloatOrMultichannel(ticket9, Any(), 48_000, 9, AudioFormat.ENCODING_PCM_FLOAT, 0, 0)
        assertFalse(armed9)
        assertFalse(probe.isArmed())
    }
}
