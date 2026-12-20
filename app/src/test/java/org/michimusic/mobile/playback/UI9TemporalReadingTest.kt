package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.QueueEntry
import org.michimusic.core.models.Track
import org.michimusic.player.PlayerState

class UI9TemporalReadingTest {
    private val track = Track(id = "a", title = "A", filepath = "/music/a.flac", duration = 200_000L)
    private val session = PlaybackSessionState()
    private fun local(
        position: Long,
        duration: Long,
        playing: Boolean = false,
    ) = PlayerState(
        currentTrack = track,
        queue = listOf(track),
        queueIndex = 0,
        queueEntries = listOf(QueueEntry(entryId = "entry-a", track = track)),
        isPlaying = playing,
        position = position,
        duration = duration,
    )

    private fun capture(
        position: Long,
        duration: Long,
        playing: Boolean = false,
        stale: Boolean = false,
    ): UI9PlaybackCapture {
        val local = local(position, duration, playing)
        val presentation = resolvePlaybackPresentation(session, local, sessionEpoch = 7)
            .let { p -> if (stale) p.copy(operationalState = UI9OperationalState(UI9OperationalKind.DISCONNECTED)) else p }
        return ui9BuildPlaybackCapture(7, session, presentation,
            seekTarget = ui9SeekTarget(7, session, local))
    }

    @Test fun sentinelNegativeMaxAndInvalidDurationAreUnknownNotZeroOrEnd() {
        assertFalse(ui9MpxTemporalFractionValid(-1L, 200_000L))
        assertFalse(ui9MpxTemporalFractionValid(-9223372036854775807L, 200_000L))
        assertFalse(ui9MpxTemporalFractionValid(Long.MAX_VALUE, 200_000L))
        assertFalse(ui9MpxTemporalFractionValid(100L, 0L))
        assertFalse(ui9MpxTemporalFractionValid(100L, -5L))
        assertNull(ui9TemporalFraction(-1L, 200_000L))
        assertNull(ui9TemporalFraction(Long.MAX_VALUE, 200_000L))
        assertNull(ui9TemporalFraction(0L, 0L))
        assertEquals(0f, ui9TemporalFraction(0L, 200_000L)!!, 0f)
        assertEquals(1f, ui9TemporalFraction(250_000L, 200_000L)!!, 0f)

        val invalidChoice = capture(-1L, 200_000L)
        assertFalse(invalidChoice.temporalValid)
        val reading = ui9TemporalReading(invalidChoice)
        assertFalse(reading.positionKnown)
        assertTrue(reading.durationKnown)
        assertNull(reading.positionMs)
        assertEquals(200_000L, reading.durationMs)
        assertNull(reading.fraction)

        val validZero = capture(0L, 200_000L)
        assertTrue(validZero.temporalValid)
        val zero = ui9TemporalReading(validZero)
        assertTrue(zero.positionKnown)
        assertEquals(0f, zero.fraction!!, 0f)

        val beyond = ui9TemporalReading(capture(250_000L, 200_000L))
        assertEquals(200_000L, beyond.positionMs)
        assertEquals(1f, beyond.fraction!!, 0f)
    }

    @Test fun staleFreezesOnlyAccreditedSameIdentitySample() {
        val live = capture(40_000L, 200_000L, playing = true)
        val previous = live.identityKey to (40_000L to 200_000L)
        val disconnected = capture(90_000L, 200_000L, stale = true)
        val frozen = ui9TemporalReading(disconnected, previous)
        assertTrue(frozen.stale)
        assertTrue(frozen.positionKnown)
        assertEquals(40_000L, frozen.positionMs)
        assertEquals(0.2f, frozen.fraction!!, 0.0001f)

        val otherIdentity = disconnected.copy(identityKey = "other")
        val unknown = ui9TemporalReading(otherIdentity, previous)
        assertFalse(unknown.positionKnown)
        assertNull(unknown.positionMs)
        assertNull(unknown.fraction)
        assertTrue(unknown.stale)
    }

    @Test fun seekTargetIsBuiltFromSameCoherentCapture() {
        val local = local(10_000L, 200_000L)
        val presentation = resolvePlaybackPresentation(session, local, sessionEpoch = 7)
        val target = ui9SeekTarget(7, session, local)!!
        val built = ui9BuildPlaybackCapture(7, session, presentation, seekTarget = target,
            signalQueueEntryId = "entry-a")
        assertEquals(target, built.seekTarget)
        assertEquals("entry-a", built.signalQueueEntryId)
        assertNull(ui9BuildPlaybackCapture(7, session, presentation).seekTarget)
        assertNull(ui9BuildPlaybackCapture(7, session, presentation).signalQueueEntryId)
    }

    @Test fun incoherentStaleSnapshotNeverFreezesPreviousSample() {
        val live = capture(40_000L, 200_000L, playing = true)
        val previous = live.identityKey to (40_000L to 200_000L)
        val incoherentStale = live.copy(coherent = false, stale = true, temporalValid = false)
        val reading = ui9TemporalReading(incoherentStale, previous)
        assertFalse(reading.positionKnown)
        assertFalse(reading.durationKnown)
        assertNull(reading.positionMs)
        assertNull(reading.durationMs)
        assertNull(reading.fraction)
        assertTrue(reading.stale)
    }

    @Test fun headerSummaryAndReturnLeaseRespectDomainPurityAndIdentity() {
        val mp3Summary = signalTruthHeaderSummary(
            sourceSummary = "MP3 · 44,1 kHz · 320 kb/s",
            observation = org.michimusic.core.models.AudioSignalObservation(
                dspStatus = org.michimusic.core.models.DspPipelineStatus(
                    postDspPcmObserved = true,
                    postDspPeakSinceEpochDbfs = -1.2f,
                    postDspFramesProcessed = 48_000L,
                ),
            ),
            localDspRows = emptyList(),
            destination = SignalDestination.LOCAL,
        )
        assertEquals("MP3 · 44,1 kHz · 320 kb/s", mp3Summary)
        assertFalse(mp3Summary.contains("→"))

        val srcSummary = signalTruthHeaderSummary(
            sourceSummary = "FLAC · 24 bit · 96 kHz",
            observation = org.michimusic.core.models.AudioSignalObservation(),
            localDspRows = listOf(
                SignalTruthDspStageProjection.Row(
                    "src", "SRC", SignalTruthDspStageProjection.State.OBSERVED,
                    "96000 → 48000 Hz · PCM24 · 480 frames", transforms = true,
                ),
            ),
            destination = SignalDestination.LOCAL,
        )
        assertEquals("96 kHz → 48 kHz", srcSummary)

        val lease = SignalTruthReturnLease(
            epoch = 7L,
            endpointId = "local_phone",
            trackId = "track-a",
            occurrenceId = "entry-a",
            snapshot = SignalTruthUiSnapshot("main:replaygain", true, false, 120),
        )
        assertTrue(lease.isCompatibleWith(true, 7L, "local_phone", "track-a", "entry-a"))
        assertFalse(lease.isCompatibleWith(false, 7L, "local_phone", "track-a", "entry-a"))
        assertFalse(lease.isCompatibleWith(true, 8L, "local_phone", "track-a", "entry-a"))
        assertFalse(lease.isCompatibleWith(true, 7L, "remote-1", "track-a", "entry-a"))
        assertFalse(lease.isCompatibleWith(true, 7L, "local_phone", "track-b", "entry-a"))
        assertFalse(lease.isCompatibleWith(true, 7L, "local_phone", "track-a", "entry-b"))
    }
}
