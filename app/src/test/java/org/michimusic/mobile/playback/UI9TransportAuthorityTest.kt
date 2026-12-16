package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.QueueEntry
import org.michimusic.player.PlayerState
import org.michimusic.player.PlaybackStatus

class UI9TransportAuthorityTest {
    private val a = Track(id = "a", title = "A", filepath = "/music/a.flac", duration = 1000L)
    private val b = Track(id = "b", title = "B", filepath = "/music/b.flac", duration = 2000L)
    private val remote = PlaybackEndpoint("server", "Server", EndpointType.SERVER, isConnected = true)
    private val receiver = PlaybackEndpoint("receiver", "Receiver", EndpointType.STREAM_RECEIVER, isConnected = true)
    private fun local(track: Track = a, entry: String = "entry-a", playing: Boolean = false) = PlayerState(
        currentTrack = track, queue = listOf(track), queueIndex = 0,
        queueEntries = listOf(QueueEntry(entryId = entry, canonicalTrackId = track.id, track = track, position = 0)),
        isPlaying = playing, position = 0L, duration = track.duration,
    )

    @Test fun clearedEngineNeverResurrectsStaleMirror() {
        val stale = PlaybackSessionState(currentTrack = a, queue = listOf(a), queueIndex = 0,
            isPlaying = true, position = 800L, duration = 1000L)
        val value = resolvePlaybackPresentation(stale, PlayerState())
        assertNull(value.currentTrack)
        assertTrue(value.queue.isEmpty())
        assertEquals(-1, value.queueIndex)
        assertEquals(0L, value.duration)
        assertEquals(0L, value.position)
        assertFalse(value.canControlTransport)
    }

    @Test fun localEngineWinsWholeSnapshotIncludingZeroPositionAndDuration() {
        val stale = PlaybackSessionState(currentTrack = a, duration = 1000L, position = 500L, isPlaying = true)
        val value = resolvePlaybackPresentation(stale, local(b.copy(duration = 0L)).copy(duration = 0L))
        assertEquals("b", value.currentTrack?.id)
        assertEquals(0L, value.position)
        assertEquals(0L, value.duration)
        assertFalse(value.isPlaying)
        assertEquals(listOf(b.id), value.queue.map { it.id })
    }

    @Test fun receiverUsesDecoderSnapshotNotOldMirror() {
        val stale = PlaybackSessionState(activeEndpoint = receiver, isRemoteActive = true,
            currentTrack = a, isPlaying = true, position = 700L, duration = 1000L, queue = listOf(a), queueIndex = 0)
        val value = resolvePlaybackPresentation(stale, local(b))
        assertEquals(b, value.currentTrack)
        assertEquals(0L, value.position)
        assertEquals(2000L, value.duration)
        assertFalse(value.isPlaying)
        assertEquals(receiver, value.endpoint)
        assertTrue(value.canControlTransport)
        assertNull(resolvePlaybackPresentation(stale, PlayerState()).currentTrack)
    }

    @Test fun unavailableOrPreparingAuthorityDisablesBothSurfaces() {
        val s = PlaybackSessionState()
        assertFalse(resolvePlaybackPresentation(s.copy(currentTrack = a), null).canControlTransport)
        assertFalse(resolvePlaybackPresentation(s, local(), selectionPending = true).canControlTransport)
        assertFalse(resolvePlaybackPresentation(s, local().copy(playbackStatus = PlaybackStatus.Buffering)).canControlTransport)
        assertFalse(resolvePlaybackPresentation(s.copy(handoffState = HandoffState.REMOTE_PREPARING), local()).canControlTransport)
        val disconnected = s.copy(activeEndpoint = remote.copy(isConnected = false), isRemoteActive = true, currentTrack = a)
        assertFalse(resolvePlaybackPresentation(disconnected, local()).canControlTransport)
        assertTrue(resolvePlaybackPresentation(disconnected.copy(activeEndpoint = remote), local()).canControlTransport)
    }

    @Test fun remoteHostCannotBorrowLocalTrackOrPendingSelection() {
        val s = PlaybackSessionState(activeEndpoint = remote, isRemoteActive = true, currentTrack = b)
        val value = resolvePlaybackPresentation(s, local(), selectionPending = true)
        assertEquals(b, value.currentTrack)
        assertTrue(value.canControlTransport)
        assertNull(resolvePlaybackPresentation(s.copy(currentTrack = null), local()).currentTrack)
    }

    @Test fun dispatchRejectsEpochEndpointIdentityOccurrenceAndUnavailability() {
        val s = PlaybackSessionState()
        val shown = resolvePlaybackPresentation(s, local())
        val target = ui9TransportTarget(7, shown)
        assertNotNull(target)
        assertTrue(ui9TransportAllowed(target, 7, shown.copy(position = 400L)))
        assertFalse(ui9TransportAllowed(target, 8, shown))
        assertFalse(ui9TransportAllowed(target, 7, shown.copy(endpoint = remote)))
        assertFalse(ui9TransportAllowed(target, 7, shown.copy(currentTrack = a.copy(filepath = "/other/a.flac"))))
        assertFalse(ui9TransportAllowed(target, 7, shown.copy(occurrenceId = "new-entry")))
        assertFalse(ui9TransportAllowed(target, 7, shown.copy(transportLoading = true)))
        assertFalse(ui9TransportAllowed(target, 7, shown.copy(queueIndex = 1)))
        assertFalse(ui9TransportAllowed(null, 7, shown))
    }

    @Test fun hostLanePendingKeepsControlsReadyButOtherOperationsBlock() {
        val state = PlaybackSessionState(activeEndpoint = remote, isRemoteActive = true, currentTrack = a)
        val pending = RemoteCommandRecord(endpointId = remote.id, action = "ui9_transport_next")
        assertTrue(resolvePlaybackPresentation(state.copy(lastRemoteCommand = pending), local()).canControlTransport)
        assertFalse(resolvePlaybackPresentation(state.copy(lastRemoteCommand = pending.copy(action = "jump_queue_index")), local()).canControlTransport)
        assertFalse(resolvePlaybackPresentation(state.copy(lastRemoteCommand = pending,
            handoffState = HandoffState.REMOTE_PREPARING), local()).canControlTransport)
    }

    @Test fun toggleDirectionMustStillMatchDisplayedState() {
        val shown = resolvePlaybackPresentation(PlaybackSessionState(), local())
        val target = ui9TransportTarget(7, shown)
        assertTrue(ui9TransportAllowed(target, 7, shown, displayedPlaying = false))
        assertFalse(ui9TransportAllowed(target, 7, shown.copy(isPlaying = true), displayedPlaying = false))
        assertTrue(ui9TransportAllowed(target, 7, shown.copy(isPlaying = true)))
    }

    @Test fun interactiveCapabilitiesFollowAccreditedTargetAndRealRoutes() {
        val localShown = resolvePlaybackPresentation(PlaybackSessionState(), local())
        val localTarget = ui9TransportTarget(7, localShown)
        assertTrue(ui9TransportCapabilities(localShown, localTarget).let { it.canPlayPause && it.canNext })
        assertFalse(ui9TransportCapabilities(localShown, null).let { it.canPlayPause || it.canNext })

        // Invalid ID produces no target, even if canControlTransport remains true.
        val blank = Track("", "Blank", filepath = "/m/blank.flac", duration = 1000L)
        val blankShown = resolvePlaybackPresentation(PlaybackSessionState(), local(blank))
        assertNull(ui9TransportTarget(7, blankShown))
        assertFalse(ui9TransportCapabilities(blankShown, null).let { it.canPlayPause || it.canNext })

        // Buffering, preparing, handoff and disconnect have no target/capability.
        val pending = resolvePlaybackPresentation(PlaybackSessionState(), local().copy(playbackStatus = PlaybackStatus.Buffering))
        assertNull(ui9TransportTarget(7, pending))
        assertFalse(ui9TransportCapabilities(pending, null).canPlayPause)
        val handoff = resolvePlaybackPresentation(PlaybackSessionState(handoffState = HandoffState.REMOTE_PREPARING), local())
        assertNull(ui9TransportTarget(7, handoff))

        val disconnected = PlaybackSessionState(activeEndpoint = remote.copy(isConnected = false),
            isRemoteActive = true, currentTrack = a)
        val disconnectedShown = resolvePlaybackPresentation(disconnected, local())
        assertNull(ui9TransportTarget(7, disconnectedShown))

        // Stream receiver: phone-owned toggle available, relative skip route
        // rejects non-local output, so Next is disabled rather than faked.
        val streamState = PlaybackSessionState(activeEndpoint = receiver, isRemoteActive = true, currentTrack = b)
        val streamShown = resolvePlaybackPresentation(streamState, local(b))
        assertTrue(streamShown.isStreamReceiver)
        val streamTarget = ui9TransportTarget(7, streamShown)
        assertNotNull(streamTarget)
        val streamCaps = ui9TransportCapabilities(streamShown, streamTarget)
        assertTrue(streamCaps.canPlayPause)
        assertFalse(streamCaps.canNext)

        // Remote host supports both host commands; queue length is irrelevant
        // (repeat/shuffle/duplicate occurrences stay engine decisions).
        val remoteState = PlaybackSessionState(activeEndpoint = remote, isRemoteActive = true, currentTrack = b,
            queue = listOf(b), queueIndex = 0)
        val remoteShown = resolvePlaybackPresentation(remoteState, null)
        val remoteCaps = ui9TransportCapabilities(remoteShown, ui9TransportTarget(7, remoteShown))
        assertTrue(remoteCaps.canPlayPause && remoteCaps.canNext)
    }

}
