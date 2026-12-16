package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.player.PlaybackStatus
import org.michimusic.player.PlayerState

class UI9OperationalFeedbackTest {
    private val track = Track("t1", "Song", "Artist", duration = 200_000L)
    private val remoteConnected = PlaybackEndpoint("host", "Host", EndpointType.SERVER, isConnected = true)
    private val stateWithTrack = PlaybackSessionState(currentTrack = track, isPlaying = true, position = 10_000, duration = 200_000)

    @Test fun disconnectedWinsOnlyWithRealDisconnectEvidence() {
        val disconnected = PlaybackEndpoint("host", "Host", EndpointType.SERVER, isConnected = false)
        val remote = resolvePlaybackPresentation(stateWithTrack.copy(activeEndpoint = disconnected, isRemoteActive = true), null, sessionEpoch = 1)
        assertEquals(UI9OperationalKind.DISCONNECTED, remote.operationalState.kind)
        assertEquals(UI9OperationalGlyph.DISCONNECTED, remote.operationalState.glyph)

        // Preparing handoff is not disconnection even when target/canControl are unavailable.
        val preparing = resolvePlaybackPresentation(
            stateWithTrack.copy(activeEndpoint = remoteConnected, isRemoteActive = true, handoffState = HandoffState.REMOTE_PREPARING),
            null, sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.HANDOFF_PREPARING, preparing.operationalState.kind)
        assertEquals(UI9OperationalGlyph.CLOCK, preparing.operationalState.glyph)
    }

    @Test fun authorityPendingPriorityAndTypedFailureOrder() {
        val selection = resolvePlaybackPresentation(stateWithTrack, PlayerState(currentTrack = track, duration = 200_000),
            selectionPending = true, sessionEpoch = 1)
        assertEquals(UI9OperationalKind.SELECTION_PREPARING, selection.operationalState.kind)

        val buffering = resolvePlaybackPresentation(
            stateWithTrack.copy(activeEndpoint = remoteConnected, isRemoteActive = true,
                lastRemoteCommand = RemoteCommandRecord(endpointId = "host", epoch = 1, action = "ui9_transport_next", status = RemoteCommandStatus.PENDING)),
            PlayerState(currentTrack = track, playbackStatus = PlaybackStatus.Buffering),
            sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.COMMAND_PENDING, buffering.operationalState.kind)

        val rejected = resolvePlaybackPresentation(
            stateWithTrack.copy(ui9LocalTransportOutcome = UI9LocalTransportOutcome(
                1, "local_phone", UI9TransportAction.NEXT, 4, "q", "occ", UI9CommandObservation.REJECTED, "k")),
            PlayerState(currentTrack = track, duration = 200_000), sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.COMMAND_REJECTED, rejected.operationalState.kind)
        assertEquals(UI9OperationalGlyph.ALERT, rejected.operationalState.glyph)
        assertEquals(UI9TransportAction.NEXT, rejected.operationalState.action)

        // Pending dominates an older rejected outcome.
        val pendingDominates = resolvePlaybackPresentation(
            stateWithTrack.copy(ui9LocalTransportOutcome = UI9LocalTransportOutcome(
                1, "local_phone", UI9TransportAction.NEXT, 4, "q", "occ", UI9CommandObservation.REJECTED, "k")),
            PlayerState(currentTrack = track, duration = 200_000, playbackStatus = PlaybackStatus.Preparing),
            sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.BUFFERING, pendingDominates.operationalState.kind)

        // A stale epoch outcome is not presented as the current failure.
        val staleEpoch = resolvePlaybackPresentation(
            stateWithTrack.copy(ui9LocalTransportOutcome = UI9LocalTransportOutcome(
                9, "local_phone", UI9TransportAction.NEXT, 4, "q", "occ", UI9CommandObservation.REJECTED, "k")),
            PlayerState(currentTrack = track, duration = 200_000), sessionEpoch = 1,
        )
        assertTrue(staleEpoch.operationalState.kind == UI9OperationalKind.NONE)
    }

    @Test fun disconnectedDominatesPendingCommand() {
        val disconnected = PlaybackEndpoint("host", "Host", EndpointType.SERVER, isConnected = false)
        val pending = RemoteCommandRecord(endpointId = "host", epoch = 1, action = "ui9_transport_next",
            status = RemoteCommandStatus.PENDING)
        val value = resolvePlaybackPresentation(
            stateWithTrack.copy(activeEndpoint = disconnected, isRemoteActive = true, lastRemoteCommand = pending),
            null, sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.DISCONNECTED, value.operationalState.kind)
    }

    @Test fun authorityUnavailableIsNeutralAlertNotDisconnected() {
        val noLocal = resolvePlaybackPresentation(stateWithTrack.copy(activeEndpoint = PlaybackEndpoint.LocalPhone), null, sessionEpoch = 1)
        assertEquals(UI9OperationalKind.AUTHORITY_UNAVAILABLE, noLocal.operationalState.kind)
        assertTrue(noLocal.operationalState.glyph == UI9OperationalGlyph.ALERT)
    }

    @Test fun remoteStatusMapsAcceptedToUnknownAndRejectedToRejected() {
        val accepted = resolvePlaybackPresentation(
            stateWithTrack.copy(activeEndpoint = remoteConnected, isRemoteActive = true,
                lastRemoteCommand = RemoteCommandRecord(endpointId = "host", epoch = 1, action = "ui9_transport_next", status = RemoteCommandStatus.ACCEPTED)),
            null, sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.COMMAND_UNKNOWN, accepted.operationalState.kind)
        val rejected = resolvePlaybackPresentation(
            stateWithTrack.copy(activeEndpoint = remoteConnected, isRemoteActive = true,
                lastRemoteCommand = RemoteCommandRecord(endpointId = "host", epoch = 1, action = "ui9_transport_next", status = RemoteCommandStatus.REJECTED)),
            null, sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.COMMAND_REJECTED, rejected.operationalState.kind)
    }

    @Test fun visualNoticeMappingSeparatesHapticAndTokens() {
        assertEquals(UI9VisualNoticeKind.UNVERIFIED_NEXT,
            ui9VisualNoticeKind(UI9TransportOrigin.MINI_PLAYER, UI9TransportAction.NEXT, UI9CommandObservation.UNKNOWN))
        assertEquals(UI9VisualNoticeKind.REJECTED_TOGGLE,
            ui9VisualNoticeKind(UI9TransportOrigin.MINI_PLAYER, UI9TransportAction.PLAY_PAUSE, UI9CommandObservation.REJECTED))
        assertEquals(UI9VisualNoticeKind.UNVERIFIED_REMOTE,
            ui9VisualNoticeKind(UI9TransportOrigin.OTHER, UI9TransportAction.NEXT, UI9CommandObservation.UNKNOWN))
    }

    @Test fun playbackCaptureKeepsRemoteEvidenceAndRejectsIncoherentQueueVector() {
        val queue = listOf(track, track.copy(id = "t2"))
        val remote = PlaybackSessionState(
            activeEndpoint = remoteConnected, isRemoteActive = true, currentTrack = track,
            isPlaying = true, position = 42_000, duration = 200_000,
            queue = queue, queueIndex = 0, queueItemIds = listOf("item-a", "item-b"),
            remoteQueueId = "q1", remoteServerBootId = "boot", remoteQueueVersionKnown = true,
            remoteQueueVersion = 0, remotePlaybackGeneration = 3,
        )
        val presentation = resolvePlaybackPresentation(remote, null, sessionEpoch = 7)
        val capture = ui9BuildPlaybackCapture(7, remote, presentation)
        assertTrue(capture.temporalValid)
        assertTrue(capture.identityKey.contains("item-a"))
        assertTrue(capture.identityKey.contains("boot"))
        val changedBoot = remote.copy(remoteServerBootId = "boot-2")
        val capture2 = ui9BuildPlaybackCapture(7, changedBoot, resolvePlaybackPresentation(changedBoot, null, sessionEpoch = 7))
        assertTrue(capture.identityKey != capture2.identityKey)

        val incoherent = remote.copy(queueItemIds = listOf("item-a"))
        val bad = ui9BuildPlaybackCapture(7, incoherent, resolvePlaybackPresentation(incoherent, null, sessionEpoch = 7))
        assertFalse(bad.temporalValid)

        val local = PlaybackSessionState(currentTrack = track, position = 1000, duration = 200_000)
        val localCapture = ui9BuildPlaybackCapture(1, local, resolvePlaybackPresentation(local, PlayerState(currentTrack = track, position = 1000, duration = 200_000), sessionEpoch = 1))
        assertTrue(localCapture.temporalValid)
    }
}
