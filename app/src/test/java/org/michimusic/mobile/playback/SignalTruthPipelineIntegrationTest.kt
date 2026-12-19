package org.michimusic.mobile.playback

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.PcmFormat
import org.michimusic.core.models.SignalEvidenceType
import org.michimusic.core.models.SignalTruthPlaybackOccurrence
import org.michimusic.core.models.Track
import org.michimusic.player.SignalTruthTracker

/** PH-12: real tracker producer -> shared surface/gate -> resolver -> graph/UI model. */
class SignalTruthPipelineIntegrationTest {
    private var tick = 1_000L
    private val track = Track(id = "42", title = "Known Song", artist = "Artist",
        album = "Album", format = "flac", bitrate = 1411, sampleRate = 96_000,
        channels = 2, filepath = "/music/42.flac", sourceId = "saf")
    private val pcm = PcmFormat(48_000, 2, 16, "pcm_s16le")

    private fun trackerWithPcm(): SignalTruthTracker {
        val tracker = SignalTruthTracker(elapsedClockMs = { tick })
        tracker.onMediaItemTransitionPending("42", 10L, "service-1", "row-1")
        tracker.onTrackFileMetadata(track, null, 10L)
        tracker.setPlaybackActive(true)
        tracker.onPcmFormatDecoded(pcm, 10L, 1L)
        tracker.onAudioTrackInitialized(48_000, 2, C.ENCODING_PCM_16BIT, 4L)
        tracker.onAudioTrackPlaybackSample(4L)
        return tracker
    }

    private val occurrence = SignalTruthPlaybackOccurrence(
        sessionId = "service-1", mediaEpoch = 10L, queueEntryId = "row-1",
        trackId = "42", sourceId = "saf",
    )

    @Test fun realTrackerObservationReachesSharedSurfaceAndGraphWithoutLosingSource() {
        val raw = trackerWithPcm().observation.value
        val read = SignalTruthSurfaceReader.read(
            observation = raw, visibleTrackId = "42", visibleSourceId = "saf",
            usesLocalDecoder = true, queueEntryId = "row-1",
            liveOccurrence = occurrence, nowElapsedMs = tick,
        )
        assertNotNull(read.decodedFormat)
        assertNotNull(read.sourceFormat)
        assertNotNull(read.outputConfig)
        val provenance = SignalTruthResolver.resolveProvenance(
            read, PlaybackEndpoint.LocalPhone, track, isRemote = false,
        )
        val graph = SignalTruthGraphProjector.project(
            provenance = provenance, observation = read,
            destination = SignalDestination.LOCAL, ownerKey = "service-1/row-1/10",
            routeDescription = "Altavoz del teléfono", routeObserved = true,
            nowElapsedMs = tick,
        )
        val decode = graph.nodes.single { it.stableId == "main:decode" }
        val audioTrack = graph.nodes.single { it.stableId == "main:audio-track" }
        val route = graph.nodes.single { it.stableId == "main:route" }
        assertEquals(SignalEvidenceType.OBSERVED, decode.evidenceType)
        assertEquals(SignalEvidenceType.OBSERVED, audioTrack.evidenceType)
        assertEquals(SignalEvidenceType.OBSERVED, route.evidenceType)
        assertEquals(SignalEvidenceType.UNKNOWN,
            graph.nodes.single { it.stableId == "main:physical" }.evidenceType)
        assertFalse(graph.nodes.any { it.stableId == "main:post-dsp-pcm" })
    }

    @Test fun queueMismatchLosesPcmButKeepsRealTrackerSourceMetadata() {
        val raw = trackerWithPcm().observation.value
        val read = SignalTruthSurfaceReader.read(
            observation = raw, visibleTrackId = "42", visibleSourceId = "saf",
            usesLocalDecoder = true, queueEntryId = "row-old",
            liveOccurrence = occurrence, nowElapsedMs = tick,
        )
        assertEquals(null, read.decodedFormat)
        assertEquals(null, read.outputConfig)
        assertNotNull(read.sourceFormat)
        val provenance = SignalTruthResolver.resolveProvenance(
            read, PlaybackEndpoint.LocalPhone, track, isRemote = false,
        )
        assertEquals(SignalEvidenceType.DECLARED,
            provenance.first { it.layer == org.michimusic.core.models.SignalLayer.SOURCE }.evidenceType)
        assertFalse(provenance.first { it.layer == org.michimusic.core.models.SignalLayer.SOURCE }
            .value.isNullOrBlank())
    }

    @Test fun expiredReceiptsAreRejectedByBothSurfaceAndGraph() {
        val raw = trackerWithPcm().observation.value
        val later = tick + 20_000L
        val read = SignalTruthSurfaceReader.read(
            observation = raw, visibleTrackId = "42", visibleSourceId = "saf",
            usesLocalDecoder = true, queueEntryId = "row-1",
            liveOccurrence = occurrence, nowElapsedMs = later,
        )
        assertEquals(null, read.decodedFormat)
        assertEquals(null, read.outputConfig)
        assertNotNull(read.sourceFormat)
        val provenance = SignalTruthResolver.resolveProvenance(
            read, PlaybackEndpoint.LocalPhone, track, isRemote = false,
        )
        val graph = SignalTruthGraphProjector.project(
            provenance = provenance, observation = read,
            destination = SignalDestination.LOCAL, ownerKey = "owner",
            nowElapsedMs = later,
        )
        assertFalse(graph.nodes.any { it.evidenceType == SignalEvidenceType.OBSERVED })
    }
}
