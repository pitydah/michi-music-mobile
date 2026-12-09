package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.DspPipelineStatus
import org.michimusic.core.models.SignalFormat

class SignalTruthOwnerPolicyTest {
    private val format = SignalFormat("PCM", 24, 96000, 2)

    @Test fun matchingOwnerPreservesTrackedPcm() {
        val original = AudioSignalObservation(trackIdentity = "42", trackSourceId = "root-a", decodedFormat = format,
            outputConfig = format, decodedObservedAtMs = 10L, outputObservedAtMs = 11L)
        assertEquals(original, SignalTruthOwnerPolicy.forVisibleTrack(original, "42", true, "root-a"))
    }

    @Test fun differentOwnerInvalidatesLocalDecoderAndSinkButNotRouteMetadata() {
        val previous = AudioSignalObservation(trackIdentity = "41", decodedFormat = format,
            sourceFormat = format, outputConfig = format, dspStatus = DspPipelineStatus(isEqActive = true),
            routeStatus = "RUTA CONFIRMADA", decodedObservedAtMs = 123L,
            outputObservedAtMs = 124L, routeObservedAtMs = 125L)
        val guarded = SignalTruthOwnerPolicy.forVisibleTrack(previous, "42", true, "root-a")
        assertNull(guarded.decodedFormat)
        assertNull(guarded.sourceFormat)
        assertNull(guarded.outputConfig)
        assertFalse(guarded.dspStatus.isEqActive)
        assertEquals(0L, guarded.decodedObservedAtMs)
        assertEquals(0L, guarded.outputObservedAtMs)
        assertEquals("RUTA CONFIRMADA", guarded.routeStatus)
        assertEquals(125L, guarded.routeObservedAtMs)
    }

    @Test fun missingOwnerCannotProveCurrentLocalPcm() {
        assertFalse(SignalTruthOwnerPolicy.isVisibleTrackCurrent(
            AudioSignalObservation(decodedFormat = format), "42", "root-a"))
        assertNull(SignalTruthOwnerPolicy.forVisibleTrack(
            AudioSignalObservation(decodedFormat = format), "42", true).decodedFormat)
    }

    @Test fun remoteHostIsNeverSanitizedAsLocalPlayback() {
        val remote = AudioSignalObservation(trackIdentity = "remote", decodedFormat = format)
        assertEquals(remote, SignalTruthOwnerPolicy.forVisibleTrack(remote, "phone", false))
    }

    @Test fun currentOwnerPermitsFiniteTechnicalEvidence() {
        val current = AudioSignalObservation(trackIdentity = "abc", trackSourceId = "saf-a", decodedFormat = format)
        assertTrue(SignalTruthOwnerPolicy.isVisibleTrackCurrent(current, "abc", "saf-a"))
    }

    @Test fun identicalTrackIdFromDifferentSourceCannotBorrowPcm() {
        val previous = AudioSignalObservation(trackIdentity = "42", trackSourceId = "server-A",
            decodedFormat = format, outputConfig = format, decodedObservedAtMs = 15L)
        val guarded = SignalTruthOwnerPolicy.forVisibleTrack(previous, "42", true, "server-B")
        assertNull(guarded.decodedFormat)
        assertNull(guarded.outputConfig)
        assertFalse(SignalTruthOwnerPolicy.isVisibleTrackCurrent(previous, "42", "server-B"))
    }

    @Test fun missingSourceReceiptFailsClosed() {
        val previous = AudioSignalObservation(trackIdentity = "42", decodedFormat = format)
        assertNull(SignalTruthOwnerPolicy.forVisibleTrack(previous, "42", true, "server-A").decodedFormat)
        assertFalse(SignalTruthOwnerPolicy.isVisibleTrackCurrent(previous, "42", "server-A"))
    }

    @Test fun unknownSourceIsNotLocalOwnerEvidence() {
        val unowned = AudioSignalObservation(trackIdentity = "42", trackSourceId = null,
            decodedFormat = format, outputConfig = format)
        assertFalse(SignalTruthOwnerPolicy.isVisibleTrackCurrent(unowned, "42", ""))
        assertNull(SignalTruthOwnerPolicy.forVisibleTrack(unowned, "42", true, "").decodedFormat)
    }

    @Test fun emptySourceIdIsKnownLocalLibraryNotUnknown() {
        val local = AudioSignalObservation(trackIdentity = "a", trackSourceId = "", decodedFormat = format)
        assertTrue(SignalTruthOwnerPolicy.isVisibleTrackCurrent(local, "a", ""))
        assertEquals(local, SignalTruthOwnerPolicy.forVisibleTrack(local, "a", true, ""))
        // Null is an unknown owner; matching track ID alone is insufficient.
        assertFalse(SignalTruthOwnerPolicy.isVisibleTrackCurrent(local, "a", null))
        assertFalse(SignalTruthOwnerPolicy.isVisibleTrackCurrent(
            local.copy(trackSourceId = null), "a", ""))
        assertFalse(SignalTruthOwnerPolicy.isVisibleTrackCurrent(
            local.copy(trackSourceId = "server"), "a", ""))
    }
}
